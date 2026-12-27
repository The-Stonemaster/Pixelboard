# Pixelboard für Windows

Windows-10-Programm für 16x16-Pixelpanels, die sonst mit der iDotMatrix-App laufen. Byteformat und
Ablauf sind von der Android-App übernommen (`../android`). Zusätzlich zeigt es die Claude-Nutzung auf dem Panel. Die Firmware bleibt original.

`Pixelboard-Setup.exe` installiert für das eigene Windows-Konto nach `%LOCALAPPDATA%\Programs\Pixelboard`, ohne
Administratorrechte. So kann das Programm sich dort selbst aktualisieren. `Pixelboard.exe` läuft auch ohne Installation.

Das Programm braucht das .NET Framework 4.7.2, das seit Windows 10 Version 1803 dabei ist, und Bluetooth LE. Zeichnung, eigene Farbe und zuletzt benutztes Panel liegen in `%APPDATA%\Pixelboard\settings.txt`.

- `src/Protocol.cs`: Byteformate
- `src/PanelClient.cs`: Ablauf (Zeichenmodus, Upload mit Bestätigung, Ersatzweg Pixel für Pixel)
- `src/Panel.cs`: Hintergrundarbeit, Protokoll, Verbindungsversuche
- `src/BleLink.cs`, `src/ScanDialog.xaml.cs`: Bluetooth LE über die Windows-Schnittstellen
- `src/Pictures.cs`, `src/GifEncoder.cs`: Bilder laden, Animationen als GIF senden
- `src/UsageReport.cs`: fragt die Claude-Limits über das installierte Claude Code ab (`/usage`, ab Version 2.1.273)
- `src/Usage.cs`: Wochenverlauf in `%APPDATA%\Pixelboard\nutzung.txt` und das Bild daraus. Pfad und Format beibehalten,
  sonst geht der gesammelte Verlauf verloren
- `src/Updater.cs`, `src/UpdateDialog.xaml(.cs)`: sucht beim Start nach einem neueren Release auf GitHub, tauscht die eigene
  Programmdatei aus und startet neu
- `src/KeyDialog.xaml(.cs)`, `src/KeyStore.cs`: Schlüssel für Updates aus einem privaten Repository eingeben, erneuern und
  verschlüsselt in den Einstellungen aufbewahren
- `installer.nsi`: Setup mit Startmenü-Eintrag, Desktop-Verknüpfung und Deinstallation (NSIS). `%APPDATA%\Pixelboard` bleibt
  beim Entfernen erhalten
- `src/Installation.cs`: hält nach Updates die Version in der Windows-Liste der installierten Apps aktuell
- `src/MainWindow.xaml(.cs)`, `src/Theme.xaml`: Oberfläche (WPF)

## Claude-Nutzung

Knopf „Nutzung“. Abruf beim Start und dann alle 5 Minuten, ohne Tokens zu verbrauchen. Eine Spalte
ist eine Stunde, ganz rechts die laufende. Graue Linie: gleichmäßiger Verbrauch über die Woche. Rot nach oben: zu viel, grün nach unten: Reserve, ein Pixel sind 3 Prozentpunkte.
Unterste Reihe in Orange: das 5-Stunden-Limit.

## Bauen

.NET SDK 8 oder neuer, geht unter Windows und Linux:

    dotnet test tests
    dotnet build src -c Release
    makensis -DVERSION=0.10 installer.nsi

Das Programm liegt danach in `src/bin/Release/net472/Pixelboard.exe`. Die `.config` daneben wird nicht gebraucht.
Das Setup braucht NSIS 3 und landet in `src/bin/Release/Pixelboard-Setup.exe`.
Neue Versionen: siehe [README des Repositorys](../README.md).

Die Tests decken Protokoll, Ablauf, Zeichnung, Claude-Nutzung und Updates ab. Suche und Verbindung über Windows lassen sich nur am echten
Panel prüfen.
