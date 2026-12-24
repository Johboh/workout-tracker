#!/bin/sh
# Runs a Gradle command for the app inside the build image, e.g.
#   tools/android-build/build.sh :domain:test :app:testDebugUnitTest :app:assembleRelease
# The SDK and Gradle caches live in ~/.android-build (made on first use).
set -e
REPO=$(cd "$(dirname "$0")/../.." && pwd)
CACHE=${ANDROID_BUILD_CACHE:-$HOME/.android-build}
mkdir -p "$CACHE/sdk" "$CACHE/gradle" "$CACHE/android-user"
# The image is tagged by its Dockerfile, so a change to it builds a new one.
IMAGE=local/android-build:$(sha256sum "$REPO/tools/android-build/Dockerfile" | cut -c1-12)
docker image inspect "$IMAGE" >/dev/null 2>&1 || docker build -q -t "$IMAGE" "$REPO/tools/android-build" >/dev/null
# Release signing: the properties (repo root, else ~/.android/workouttracker-release.properties) and
# the key they name are mounted at the same paths; -Pkeystore tells Gradle which properties to read.
KEY=""
PROPS=""
for p in "$REPO/keystore.properties" "$HOME/.android/workouttracker-release.properties"; do
  [ -f "$p" ] && { PROPS=$p; break; }
done
if [ -n "$PROPS" ]; then
  STORE=$(sed -n 's/^storeFile=//p' "$PROPS")
  KEY="-v $PROPS:$PROPS:ro"
  [ -f "$STORE" ] && KEY="$KEY -v $STORE:$STORE:ro"
  set -- "-Pkeystore=$PROPS" "$@"
fi
# The SDK parts the build needs, once (installing them also accepts their licences, which lets
# Gradle download anything else it needs).
[ -d "$CACHE/sdk/licenses" ] || docker run --rm -u "$(id -u):$(id -g)" -v "$CACHE/sdk:/sdk" "$IMAGE" \
  sh -c 'yes | sdkmanager --sdk_root=/sdk "platforms;android-37.2" "build-tools;36.0.0" "platform-tools" >/dev/null'
# ANDROID_USER_HOME keeps the debug keystore between runs, so a debug build can update the last.
exec docker run --rm --network host -u "$(id -u):$(id -g)" \
  -v "$CACHE/sdk:/sdk" -v "$CACHE/gradle:/gradle" -v "$CACHE/android-user:/android-user" \
  -e ANDROID_USER_HOME=/android-user -v "$REPO:$REPO" $KEY -w "$REPO" \
  "$IMAGE" sh ./gradlew --no-daemon "$@"
