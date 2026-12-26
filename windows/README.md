# Pixelboard für Windows

Windows-10-Programm für 16x16-Pixelpanels, die sonst mit der iDotMatrix-App laufen. Gleicher Umfang wie die
Android-App 0.2, das Byteformat und der Ablauf sind von dort übernommen (`../android`). Die Firmware bleibt original.

Eine einzelne Datei ohne Installation. Sie braucht das .NET Framework 4.7.2, das seit Windows 10 Version 1803 dabei ist,
und Bluetooth LE. Zeichnung, eigene Farbe und zuletzt benutztes Panel liegen in `%APPDATA%\Pixelboard\settings.txt`.

- `src/Protocol.cs`: Byteformate
- `src/PanelClient.cs`: Ablauf (Zeichenmodus, Upload mit Bestätigung, Ersatzweg Pixel für Pixel)
- `src/Panel.cs`: Hintergrundarbeit, Protokoll, Verbindungsversuche
- `src/BleLink.cs`, `src/ScanDialog.xaml.cs`: Bluetooth LE über die Windows-Schnittstellen
- `src/Pictures.cs`, `src/GifEncoder.cs`: Bilder laden, Animationen als GIF senden
- `src/Updater.cs`, `src/UpdateDialog.xaml(.cs)`: sucht beim Start nach einem neueren Release auf GitHub, tauscht die eigene
  Programmdatei aus und startet neu
- `src/MainWindow.xaml(.cs)`, `src/Theme.xaml`: Oberfläche (WPF)

## Bauen

.NET SDK 8 oder neuer, geht unter Windows und Linux:

    dotnet test tests
    dotnet build src -c Release

Das Programm liegt danach in `src/bin/Release/net472/Pixelboard.exe`. Die `.config` daneben wird nicht gebraucht.
Neue Versionen: siehe [README des Repositorys](../README.md).

Die Tests decken Protokoll, Ablauf, Zeichnung und Updates ab. Suche und Verbindung über Windows lassen sich nur am echten
Panel prüfen.
