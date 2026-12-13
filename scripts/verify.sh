#!/usr/bin/env bash
# Run from any directory. Requires JDK 17, Android SDK 36, Build Tools 35.0.0, Python 3 and FFmpeg.
set -euo pipefail
cd "$(dirname "$0")/.."
sdk="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}"
: "${sdk:?Set ANDROID_HOME to the Android SDK path}"
tools="$sdk/build-tools/35.0.0"
ffmpeg -version >/dev/null
# Verify the Gradle 8.13 wrapper against the published checksum before executing it.
echo '81a82aaea5abcc8ff68b3dfcb58b3c3c429378efd98e7433460610fecd7ae45f  gradle/wrapper/gradle-wrapper.jar' | sha256sum -c -
ffmpeg -nostdin -loglevel error -xerror -i app/src/main/res/raw/colour_bars.ts -map 0:v:0 -map 0:a:0 -f null -
./gradlew "$@" :app:assembleDebug :app:assembleRelease :app:lintRelease :app:testDebugUnitTest
"$tools/apksigner" verify app/build/outputs/apk/debug/app-debug.apk
python3 - <<'PY'
from pathlib import Path
import xml.etree.ElementTree as ET
import zipfile
suites = [ET.parse(p).getroot() for p in Path("app/build/test-results/testDebugUnitTest").glob("TEST-*.xml")]
tests = sum(int(s.get("tests")) for s in suites)
media = sum(int(s.get("tests")) for s in suites if s.get("name") == "cn.roomcast.mirror.MediaTest")
privacy = sum(int(s.get("tests")) for s in suites if s.get("name") == "cn.roomcast.mirror.PrivacyTest")
if tests < 16 or media < 5 or privacy < 3 or any(int(s.get(key, 0)) for s in suites for key in ("errors", "failures", "skipped")):
    raise SystemExit("Missing, skipped, or failed tests. Check JUnit reports and the FFmpeg installation.")
for path in ("app/build/outputs/apk/debug/app-debug.apk",
             "app/build/outputs/apk/release/app-release-unsigned.apk"):
    with zipfile.ZipFile(path) as apk:
        notice = apk.read("assets/licenses/NOTICE.txt")
        if notice != Path("app/src/main/assets/licenses/NOTICE.txt").read_bytes() or b"ddagunts/ScreenCast" not in notice:
            raise SystemExit("Missing ScreenCast notice in " + path)
        if apk.read("assets/licenses/ScreenCast-Apache-2.0.txt") != Path("docs/licenses/ScreenCast-Apache-2.0.txt").read_bytes():
            raise SystemExit("Mismatched license in " + path)
print(f"{tests} tests passed including {media} media and {privacy} privacy tests. All APK notices checked.")
PY
