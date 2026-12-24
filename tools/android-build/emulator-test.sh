#!/bin/sh
# Runs the instrumented tests on an emulator, e.g.
#   tools/android-build/emulator-test.sh                      # build, install, run app/src/androidTest
#   tools/android-build/emulator-test.sh --e2e                # the e2e module (kills and relaunches the app)
#   tools/android-build/emulator-test.sh --all                # both
#   tools/android-build/emulator-test.sh --no-build -e class dev.johboh.workouttracker.BenchNotchTest
# Anything after the options goes to `am instrument` (-e class ..., -e package ...). The e2e tests
# sync the exercise library from a real server (GET only), at the address saved in the debug app: the
# app's tests leave it at WORKOUT_SERVER (http://... or https://...), so give that with --all.
#
# The emulator can run on another computer, reached through an SSH tunnel to its adb server
# (ssh -N -R 5038:127.0.0.1:5037 <this computer>, on the one with the emulator). A phone may be attached
# to that adb server too, which is why this does not use Gradle's connectedDebugAndroidTest (it runs on every device attached): it
# installs the debug build and the tests on one emulator, named by its serial, and checks that it
# is one.
set -e
REPO=$(cd "$(dirname "$0")/../.." && pwd)
HOST=${ADB_HOST:-127.0.0.1}
PORT=${ADB_PORT:-5038}
SERIAL=${SERIAL:-emulator-5554}
ADB=${ADB:-adb}
APP_RUNNER=dev.johboh.workouttracker.debug.test/androidx.test.runner.AndroidJUnitRunner
E2E_RUNNER=dev.johboh.workouttracker.e2e/androidx.test.runner.AndroidJUnitRunner

BUILD=1
SUITES=app
while :; do
  case "$1" in
    --no-build) BUILD=0; shift ;;
    --e2e) SUITES=e2e; shift ;;
    --all) SUITES="app e2e"; shift ;;
    *) break ;;
  esac
done

a() { "$ADB" -H "$HOST" -P "$PORT" -s "$SERIAL" "$@"; }

# Never another device: an emulator's serial, and it says it is one.
case "$SERIAL" in emulator-*) ;; *) echo "$SERIAL is not an emulator serial" >&2; exit 2 ;; esac
# The tunnel must be there (else adb starts its own server on the port), and the server must speak
# this client's protocol (else the client restarts the other computer's adb server).
ss -ltn | grep -q "127.0.0.1:$PORT " || { echo "nothing listens on $HOST:$PORT: is the tunnel open?" >&2; exit 2; }
WANT=$(printf '%04x' "$("$ADB" version | sed -n 's/^Android Debug Bridge version 1\.0\.\([0-9]*\).*/\1/p')")
GOT=$(python3 -c "
import socket
s = socket.create_connection(('$HOST', $PORT), timeout=3); s.sendall(b'000chost:version'); d = b''
while len(d) < 12:
    c = s.recv(64)
    if not c: break
    d += c
print(d.decode()[8:12] if d.startswith(b'OKAY') else '')")
[ "$GOT" = "$WANT" ] || { echo "adb server protocol '$GOT', this client '$WANT': not touching it" >&2; exit 2; }
[ "$(a shell getprop ro.kernel.qemu | tr -d '\r')" = 1 ] || { echo "$SERIAL is not an emulator" >&2; exit 2; }
[ "$(a shell getprop sys.boot_completed | tr -d '\r')" = 1 ] || { echo "$SERIAL has not finished booting" >&2; exit 2; }

if [ $BUILD = 1 ]; then
  "$REPO/tools/android-build/build.sh" :app:assembleDebug :app:assembleDebugAndroidTest :e2e:assembleDebug
fi
# The debug key is kept in ~/.android-build (build.sh), so these update the last install. A debug
# app signed elsewhere (by Android Studio) has another key: uninstall it from the emulator.
a install -r -t "$REPO/app/build/outputs/apk/debug/app-debug.apk" >/dev/null
case "$SUITES" in *app*) a install -r -t "$REPO/app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk" >/dev/null ;; esac
case "$SUITES" in *e2e*) a install -r -t "$REPO/e2e/build/outputs/apk/debug/e2e-debug.apk" >/dev/null ;; esac

OUT=$(mktemp)
FAILED=0
for s in $SUITES; do
  if [ "$s" = app ]; then RUNNER=$APP_RUNNER; else RUNNER=$E2E_RUNNER; fi
  echo "== $s"
  a shell am instrument -w ${WORKOUT_SERVER:+-e server "$WORKOUT_SERVER"} "$@" "$RUNNER" | tr -d '\r' | tee "$OUT"
  # am instrument exits 0 even when tests fail: its last lines say.
  grep -q '^OK (' "$OUT" || FAILED=1
done
rm -f "$OUT"
exit $FAILED
