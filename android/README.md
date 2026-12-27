# Pixelboard

Android-App (ab Android 9) für 16x16-Pixelpanels, die sonst mit der iDotMatrix-App laufen. Die Firmware bleibt original.

- `Protocol.kt`: Byteformate, ohne Android-Abhängigkeit
- `PanelClient.kt`: Ablauf (Zeichenmodus, Upload mit Bestätigung, Ersatzweg Pixel für Pixel)
- `GattTransport.kt`, `Panel.kt`: Bluetooth LE und Hintergrundarbeit
- `Animation.kt`, `GifEncoder.kt`: eingebaute Animationen (Einzelbilder untereinander in `res/drawable-nodpi`), als GIF gesendet
- `MotifBrowser.kt`, `AnimationPicker.kt`, `MotifList.kt`: Auswahl nach Kategorien, Favoriten
- `StoragePicker.kt`: Auswahl der bis zu 12 Designs, die das Panel selbst behält und ohne App im Wechsel zeigt. Auslesen lässt sich der Speicher nicht, die App merkt sich nur ihre eigene Auswahl
- `Textures.kt`, `TexturePicker.kt`: Import von Blocktexturen aus eigenen Dateien. Die App enthält selbst keine Spieltexturen
- `Updater.kt`, `UpdatePrompt.kt`, `UpdateProvider.kt`: sucht beim Start nach einem neueren Release auf GitHub, lädt die APK
  und übergibt sie dem Installationsprogramm von Android
- `KeyPrompt.kt`, `KeyStore.kt`: Schlüssel für Updates aus einem privaten Repository eingeben, erneuern und aufbewahren
- `Drawing.kt`: Zeichnung, Rückgängig, Bildskalierung

## Bauen

Android SDK 35 und JDK 17 oder neuer. `local.properties` mit `sdk.dir=…` anlegen, dann:

    ./gradlew testDebugUnitTest lintDebug
    ./gradlew assembleRelease

Signiert wird mit `pixelboard.jks` und `keystore.properties`. Beide liegen außerhalb des Repositorys und dürfen nie hinein.
Der Ort kommt mit `-Ppixelboard.signing=/pfad/keystore.properties`, sonst bleibt die Release-APK unsigniert.
Ohne denselben Schlüssel lässt sich eine neue Version nicht über die alte installieren. Vor jeder
Veröffentlichung `versionCode` erhöhen. Der ganze Ablauf steht in der [README des Repositorys](../README.md).

## Protokoll

Eigener Code nach den Beschreibungen von
[idotmatrix-api-client](https://github.com/markusressel/idotmatrix-api-client/blob/main/docs/DEVICE-PROTOCOL.md),
[python3-idotmatrix-library](https://github.com/derkalle4/python3-idotmatrix-library) und
[8none1/idotmatrix](https://github.com/8none1/idotmatrix). Version 0.1 lief an einem echten 16x16-Panel.
