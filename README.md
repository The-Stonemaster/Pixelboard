# Pixelboard

Eigene Apps für 16x16-Pixelpanels, die sonst mit der iDotMatrix-App laufen. Die Firmware bleibt original.

- [`android/`](android/README.md): App ab Android 9
- [`windows/`](windows/README.md): Programm für Windows 10

**Herunterladen:** Unter [Releases](https://github.com/The-Stonemaster/Pixelboard/releases/latest) liegen `Pixelboard.apk` für Android
und `Pixelboard-Setup.exe` für Windows. `Pixelboard.exe` ist dasselbe Programm ohne Installation und die Datei, die sich
installierte Versionen als Update holen. Die Namen deshalb nicht ändern.
Ab Version 0.7 sucht jede App beim Start dort nach einer neueren Version und bietet sie an.

## Neue Version veröffentlichen

Beide Apps tragen dieselbe Versionsnummer und kommen immer zusammen in ein Release.

1. In einem Pull Request `versionName` und `versionCode` in `android/app/build.gradle.kts`, `Version` in
   `windows/src/Pixelboard.csproj` und `release-notes.md` anpassen. Die Apps zeigen die Notizen als reinen Text im
   Update-Fenster, also kurz und ohne Formatierung schreiben.
2. Den Rest macht GitHub: Sind die Tests grün, wird der Pull Request übernommen, beide Apps werden gebaut und
   als Release veröffentlicht. Ohne neue Versionsnummer wird nur übernommen.

Das gilt nur für Branches des Besitzers in diesem Repository. Offen bleiben Entwürfe (Draft) und Änderungen an
`.github/` oder `release.sh`, die übernimmt der Besitzer von Hand.

## Signierschlüssel

Android nimmt ein Update nur an, wenn es mit demselben Schlüssel signiert ist wie die installierte App. Der Schlüssel
gehört nie in dieses Repository. GitHub bekommt ihn als Secret `SIGNING` (Settings, Secrets and variables, Actions):

    tar -cz keystore.properties pixelboard.jks | base64 -w0
