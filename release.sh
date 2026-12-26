#!/bin/bash
# Builds both apps and publishes them as a release on GitHub, see README.md.
# Usage: PIXELBOARD_SIGNING=/path/keystore.properties ./release.sh VERSION NOTES_FILE
set -euo pipefail
cd "$(dirname "$0")"

version=$1
notes=$(cat "$2")
signing=$(realpath "${PIXELBOARD_SIGNING:?path of keystore.properties}")
repo=The-Stonemaster/Pixelboard
# Android refuses updates that are signed with another key
certificate=da307dc09d1fe14cb98995a506e0886195185089a66bfc97edc3c235ef6a8f41

fail() { echo "$1" >&2; exit 1; }
grep -q "versionName = \"$version\"" android/app/build.gradle.kts || fail "versionName is not $version"
grep -q "<Version>$version.0</Version>" windows/src/Pixelboard.csproj || fail "Version is not $version.0"
[ -z "$(git status --porcelain)" ] || fail "There are uncommitted changes"
commit=$(git rev-parse HEAD)
git fetch -q origin main
git merge-base --is-ancestor "$commit" FETCH_HEAD || fail "This commit is not on main yet"

(cd android && gradle -q clean testDebugUnitTest assembleRelease -Ppixelboard.signing="$signing")
dotnet test windows/tests
dotnet build windows/src -c Release --no-incremental

out=$(mktemp -d)
cp android/app/build/outputs/apk/release/app-release.apk "$out/Pixelboard.apk"
cp windows/src/bin/Release/net472/Pixelboard.exe "$out/Pixelboard.exe"
"${ANDROID_HOME:?folder of the Android SDK}"/build-tools/35.0.0/apksigner verify --print-certs "$out/Pixelboard.apk" | grep -q "SHA-256 digest: $certificate" ||
    fail "The APK is not signed with the key of the earlier versions"

# a draft stays invisible for the apps until both files are there
id=$(gh api "repos/$repo/releases" -f tag_name="v$version" -f target_commitish="$commit" -f name="Pixelboard $version" \
    -f body="$notes" -F draft=true --jq .id)
for file in Pixelboard.apk Pixelboard.exe; do
    gh api "https://uploads.github.com/repos/$repo/releases/$id/assets?name=$file" \
        -H "Content-Type: application/octet-stream" --input "$out/$file" --jq '.name + " " + .digest'
done
gh api -X PATCH "repos/$repo/releases/$id" -F draft=false -f make_latest=true --jq .html_url
