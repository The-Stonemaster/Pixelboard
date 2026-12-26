#!/bin/bash
# Builds both apps and publishes them as a release. Runs in .github/workflows/release.yml, see README.md.
# Needs PIXELBOARD_SIGNING with the path of keystore.properties, and gh with write access.
set -euo pipefail
cd "$(dirname "$0")"

signing=$(realpath "${PIXELBOARD_SIGNING:?path of keystore.properties}")
version=$(sed -n 's/.*versionName = "\(.*\)".*/\1/p' android/app/build.gradle.kts)
# Android refuses updates that are signed with another key
certificate=da307dc09d1fe14cb98995a506e0886195185089a66bfc97edc3c235ef6a8f41

./test.sh
(cd android && ./gradlew --console=plain assembleRelease -Ppixelboard.signing="$signing")

out=$(mktemp -d)
cp android/app/build/outputs/apk/release/app-release.apk "$out/Pixelboard.apk"
cp windows/src/bin/Release/net472/Pixelboard.exe "$out/Pixelboard.exe"
cp windows/src/bin/Release/Pixelboard-Setup.exe "$out/Pixelboard-Setup.exe"
certificates=$("${ANDROID_HOME:?folder of the Android SDK}"/build-tools/35.0.0/apksigner verify --print-certs "$out/Pixelboard.apk")
grep -q "SHA-256 digest: $certificate" <<<"$certificates" || {
    echo "The APK is not signed with the key of the earlier versions" >&2
    exit 1
}

# gh keeps the release hidden until all files are uploaded, so the apps never see half of it
tail -n +2 release-notes.md | sed '/./,$!d' > "$out/notes.md"
gh release create "v$version" "$out/Pixelboard.apk" "$out/Pixelboard.exe" "$out/Pixelboard-Setup.exe" \
    --target "$(git rev-parse HEAD)" --title "Pixelboard $version" --notes-file "$out/notes.md" --latest
