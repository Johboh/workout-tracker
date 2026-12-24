#!/bin/sh
# Builds the release APK and publishes it on your own server, for apps whose updates come from "My
# server" (GET /app/latest). The releases on GitHub are made by .github/workflows/release.yml instead.
#   tools/publish-release.sh [--no-build]
# WORKOUT_DATA is the server's data folder, from the environment or from publish.env in the repo root.
# Refuses uncommitted changes: the version comes from the commit, so a published build must be one.
# Writes from a container, as the server may have made files there as root. Keeps the last 3 APKs.
set -e
REPO=$(cd "$(dirname "$0")/.." && pwd)
[ -n "$WORKOUT_DATA" ] || { [ -f "$REPO/publish.env" ] && . "$REPO/publish.env"; }
[ -n "$WORKOUT_DATA" ] || { echo "Set WORKOUT_DATA to the server's data folder (or put WORKOUT_DATA=... in publish.env)" >&2; exit 1; }
[ -d "$WORKOUT_DATA" ] || { echo "No data folder at $WORKOUT_DATA" >&2; exit 1; }
cd "$REPO"
if [ -n "$(git status --porcelain --untracked-files=no)" ]; then
  echo "Uncommitted changes: commit first, so the published version is a commit." >&2
  exit 1
fi
[ "$1" = "--no-build" ] || "$REPO/tools/android-build/build.sh" -q :app:assembleRelease
IMAGE=$(docker images --format '{{.Repository}}:{{.Tag}}' local/android-build | head -1)
[ -n "$IMAGE" ] || { echo "The Android build image is gone: run without --no-build, which makes it again" >&2; exit 1; }
OUT="$REPO/app/build/publish"
rm -rf "$OUT"
VERSION=$(python3 "$REPO/tools/release-files.py" "$OUT")
APK=$(basename "$OUT"/*.apk)
docker run --rm -v "$OUT:/in:ro" -v "$HOME/.android-build/sdk:/sdk:ro" "$IMAGE" \
  sh -c 'B=$(ls -d /sdk/build-tools/* | sort -V | tail -1); "$B/apksigner" verify /in/*.apk'
# The APK first and latest.json last, each moved into place, so the server never lists half a file.
docker run --rm -v "$WORKOUT_DATA:/data" -v "$OUT:/in:ro" "$IMAGE" sh -ec "
  mkdir -p /data/app
  for f in '$APK' notes.json latest.json; do cp \"/in/\$f\" \"/data/app/\$f.tmp\"; mv \"/data/app/\$f.tmp\" \"/data/app/\$f\"; done
  ls -t /data/app/*.apk | tail -n +4 | xargs -r rm -f"
echo "Published $VERSION as /app/$APK"
