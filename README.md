# Shield — Diagnose für Philips Google TV

Eigenständige, deutschsprachige Android-TV-Diagnose (Paket `com.shield.diagnostic`) für den Philips 55OLED708/12. Sie modifiziert weder GeForce NOW noch die TV-Firmware. Ziel ist die Hardware- und Plattformprüfung als Voraussetzung für spätere Streaming-Client-Entwicklung.

## Version 1.0 — Nutzung
1. APK auf den Fernseher übertragen, installieren und **Shield Diagnose** öffnen.
2. Soundbar einschalten und eARC wie gewohnt verwenden. Die Diagnose startet automatisch.
3. Nach dem Test bleibt der vollständige JSON-Bericht lokal gespeichert. Über **Bericht im WLAN** einen einmaligen, fünf Minuten gültigen Download im selben lokalen Netz starten. Alternativ **Bericht speichern** auf einen vom Android-Dateidialog angebotenen Speicherort. ADB-Fallback: `adb pull /sdcard/Android/data/com.shield.diagnostic/files/shield-diagnose-latest.json`.
4. Den JSON-Bericht für die weitere Analyse bereitstellen.

## Befunde
- System/SoC, RAM, ABI, Android, GPU/OpenGL, Vulkan, verfügbare NVIDIA-App-Versionen.
- Android-Displaymodi, HDR10/HDR10+/HLG/Dolby Vision, native Modusdaten, Anforderung des höchsten verfügbaren 120-Hz-Modus und beobachtetes Resultat.
- AV1, HEVC, AVC, VP9: konkrete Decoder (HW/SW), Profile, Level, Bitrate, Low Latency, Farbtiefe/Format- und Größen-/Bildratenmatrix bis 4K120.
- Acht synthetische 1,5-s-Videos: AVC/AV1 1080p60, AV1/HEVC 4K60, AV1 1080p120, AV1/HEVC 4K120; SDR sowie BT.2020/PQ (HEVC mit HDR10-Metadaten). Die App misst vollständige Decodierung, Output-Framezahl, Verarbeitungsrate, erste Ausgabe, Fehler und Decodername. Die Messung arbeitet ungepaced auf eine Surface; daraus folgt nicht, dass die physische TV-Ausgabe alle Bilder darstellt. AV1-PQ ist ein synthetischer HDR-Signaltest, keine Beurteilung von HDR-Bildqualität.
- Audio: verfügbare Ausgänge und deren Profile, direkte Wiedergabe-/Passthrough-Abfragen für PCM, Dolby Digital, E-AC3/JOC (Atmos), TrueHD, Dolby MAT, DTS/DTS-HD, 2.0/5.1/7.1/7.1.2/7.1.4; zusätzliche kurze lautlose PCM-Track-Initialisierungs-/Routingtests. Android-Angaben sind kein Nachweis für akustische Kanaltrennung oder Atmos-Objektwiedergabe.
- Netzwerktyp und Android-Bandbreitenschätzung (kein NVIDIA-Server-Latenztest).

GeForce NOW muss die Parameter serverseitig akzeptieren. Ein Gerätetest kann das nicht beweisen. Ein erfolgreicher 7.1.2-PCM-/Atmos-Befund ist ebenfalls kein Nachweis, dass GeForce NOW mehr als sein dokumentiertes 7.1 liefert.

## Bericht und Datenschutz
Keine Seriennummern, Konten, Standort-, SSID- oder MAC-Daten. Berichte sind privat lokal gespeichert; optionaler LAN-Download nur nach explizitem Klick aus dem privaten Netz mit zufälligem 128-Bit-Token, einmalig und maximal fünf Minuten. Keine Freigabe nach Verlassen der App. Keine NVIDIA-Anmeldung oder Zugriff auf andere App-Daten.

Der automatische Upload ist für einen **vorab eingerichteten HTTPS-Berichtsbroker** vorbereitet. Die private Build-Datei `app/src/main/assets/upload-config.json` hat `{"url":"https://…","token":"…"}`. Der Broker muss das empfangene JSON auf genau den vorgesehenen Drive-Ordner beschränken und mit `{"ok":true,"fileId":"…"}` antworten. Nur die Bestätigung wird als erfolgreich angezeigt. Keine Google-Anmeldedaten oder Service-Account-Schlüssel in APK oder Repository. Der öffentliche Standardbuild enthält absichtlich keine Upload-Konfiguration; eine vorhandene Drive-Ordner-ID allein gewährt keinen Schreibzugriff. Jeder Bericht wird unabhängig vom Upload lokal gesichert. Ein individueller Relay-Token muss eng begrenzt (nur neue Diagnoseberichte, begrenzte Größe, Ablauf, Rate Limit) und widerrufbar sein.

## Lokal bauen
Android SDK Plattform 36, Build Tools 35.0.0, JDK 17 oder 21, FFmpeg mit libx264/libx265/libsvtav1, Python 3, zip.
```sh
bash scripts/generate-samples.sh
python3 scripts/verify-samples.py
ANDROID_SDK_ROOT=/pfad/zum/sdk bash scripts/build.sh
```
Die Clips entstehen lokal aus FFmpeg-Testmustern; keine proprietären Medien oder APKs im Repository. Die generierte APK ist `build/shield-diagnose.apk`. Das Buildscript validiert die APK-Signatur und Android-/Leanback-Metadaten. Der Entwicklungsschlüssel wird lokal erstellt und nicht eingecheckt; für Updates denselben Schlüssel verwenden. Android minSDK 23, targetSDK 32, reiner Java-Code ohne ABI-spezifische Nativbibliotheken.

## Abnahme
APK-Signatur, Paket-/Leanback-Metadaten, und acht tatsächliche Clip-Metadaten werden im Build geprüft. Ein realer Gerätetest auf dem Philips ist unerlässlich; der Android-Emulator kann die Audio-/Video-Hardware dieses Geräts nicht ersetzen.


## Google Drive: einmaliger Rückkanal (vorbereitet, derzeit blockiert)
Der Ordner Shield enthält einen separaten, vom Nutzer kontrollierten Platzhalter für genau einen Diagnosebericht. Eine eng begrenzte Drive-Upload-Session kann dessen Inhalt aktualisieren; sie ist nur kurzzeitig gültig. Der Client unterstützt in der Entwicklungsfassung `{"mode":"drive-resumable-once","url":"…","expected_id":"…"}`; eine vollständige Diagnose wird per PUT übertragen und die Antwort auf erwartete Datei-ID und Dateigröße geprüft. Abgebrochene Tests verbrauchen die Session nicht. Der Token ist ausschließlich in der privaten individuellen APK, nie in GitHub.

Der Vorbereitungstest auf GitHub Actions **46430528114** scheiterte an der Google-Cloud-Workload-Identity-Attributbedingung (`unauthorized_client`): Shield ist nicht autorisiert. Es wurde keine Upload-Session erstellt. Erst nach expliziter Autorisierung des Shield-Repositories für den Dienst können der synthetische Test und die Session-Erstellung erfolgen. Keine Umgehung des vorhandenen Berechtigungsmodells. Der ausgelieferte v1.0-Build hat keine eingerichtete automatische Übertragung. Der Zustand des Berichtsplatzhalters bleibt bis zur erfolgreichen Diagnose unverändert.
