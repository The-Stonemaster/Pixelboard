#!/bin/bash
# Runs the tests of both apps, checks that they carry the same version and builds the Windows program with its installer.
set -euo pipefail
cd "$(dirname "$0")"

version=$(sed -n 's/.*versionName = "\(.*\)".*/\1/p' android/app/build.gradle.kts)
grep -q "<Version>$version.0</Version>" windows/src/Pixelboard.csproj || { echo "Windows is not at version $version.0" >&2; exit 1; }
grep -qxF "# $version" release-notes.md || { echo "release-notes.md is not about version $version" >&2; exit 1; }

(cd android && ./gradlew --console=plain testDebugUnitTest lintDebug)
dotnet test windows/tests
dotnet build windows/src -c Release
makensis -V2 -WX "-DVERSION=$version" windows/installer.nsi
