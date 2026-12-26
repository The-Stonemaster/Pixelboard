# Pixelboard

Eigene Apps für 16x16-Pixelpanels, die sonst mit der iDotMatrix-App laufen. Die Firmware bleibt original.

- [`android/`](android/README.md): App ab Android 9
- [`windows/`](windows/README.md): Programm für Windows 10

**Herunterladen:** Unter [Releases](https://github.com/The-Stonemaster/Pixelboard/releases/latest) liegen `Pixelboard.apk` und
`Pixelboard.exe`. Ab Version 0.7 sucht jede App beim Start dort nach einer neueren Version und bietet sie an.

## Neue Version veröffentlichen

Beide Apps tragen dieselbe Versionsnummer und kommen immer zusammen in ein Release.

1. `versionName` und `versionCode` in `android/app/build.gradle.kts` und `Version` in `windows/src/Pixelboard.csproj` erhöhen.
2. Änderungen auf `main` bringen.
3. `./release.sh 0.8 notizen.md` baut beide Apps und legt das Release an. Die Notizen zeigen die Apps als reinen Text
   im Update-Fenster, also kurz und ohne Formatierung schreiben.

Android nimmt ein Update nur an, wenn es mit demselben Schlüssel signiert ist wie die installierte App. Der Schlüssel
gehört nie in dieses Repository. `release.sh` bekommt seinen Ort über `PIXELBOARD_SIGNING` und prüft die Signatur.
