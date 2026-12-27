# Pixelboard

Eigene Apps für 16x16-Pixelpanels, die sonst mit der iDotMatrix-App laufen. Die Firmware bleibt original.

- [`android/`](android/README.md): App ab Android 9
- [`windows/`](windows/README.md): Programm für Windows 10

**Herunterladen:** Unter [Releases](https://github.com/The-Stonemaster/Pixelboard/releases/latest) liegen `Pixelboard.apk` für Android
und `Pixelboard-Setup.exe` für Windows. `Pixelboard.exe` ist dasselbe Programm ohne Installation und die Datei, die sich
installierte Versionen als Update holen. Die Namen deshalb nicht ändern.
Ab Version 0.7 sucht jede App beim Start dort nach einer neueren Version und bietet sie an.

## Update-Schlüssel

Solange das Repository privat ist, brauchen die Apps für Updates einen Lese-Schlüssel von GitHub. Sie fragen beim Start
danach und erinnern 14 Tage vor dem Ablauf. Jederzeit ändern: Protokoll, dann „Update-Schlüssel“.

1. „GitHub öffnen“. Name, Laufzeit (ein Jahr) und Leserecht sind ausgefüllt.
2. Bei „Only select repositories“ `Pixelboard` wählen. Mit `stonehub` dazu gilt derselbe Schlüssel auch auf dem Steam Deck.
3. „Generate token“, kopieren, zurück zur App, „Speichern“.

Der Schlüssel bleibt auf dem Gerät und geht nur an `api.github.com`: unter Android im privaten Ordner der App und ohne Backup,
unter Windows verschlüsselt für das eigene Konto. Ohne gültigen Schlüssel läuft alles weiter, nur Updates fehlen.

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
