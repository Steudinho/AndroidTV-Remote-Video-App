# An TV senden

Spielt Videos von Webseiten, die du auf dem iPhone in Safari schaust, im Vollbild auf deinem Android-TV.

## 1. App auf dem Fernseher installieren
1. Installiere auf dem Fernseher aus dem Play Store die App **Downloader** (von AFTVnews).
2. Gib dort diese Adresse ein: `https://github.com/Steudinho/AndroidTV-Remote-Video-App/releases/latest/download/an-tv-senden.apk`
3. Erlaube „Downloader“ die Installation, wenn der Fernseher danach fragt.

## 2. iPhone einrichten (einmalig)
1. Öffne die App auf dem Fernseher.
2. Gehe auf **Einstellungen → iPhone verbinden** und scanne den QR-Code mit der iPhone-Kamera. Beide Geräte müssen im selben WLAN sein.
3. Folge den Schritten auf der Seite, die sich öffnet. Dort legst du den Kurzbefehl „An TV senden“ an.

Gib dem Fernseher im Router möglichst eine feste IP-Adresse. Ändert sie sich, musst du den Kurzbefehl neu einrichten.

### Mehrere Fernseher mit einem Kurzbefehl
Trage unten auf der Einrichtungsseite unter **Weiteren Fernseher hinzufügen** Adresse und Code des anderen Fernsehers ein. Du bekommst dann ein gemeinsames Skript, und das iPhone fragt beim Senden nach dem Ziel. Auf beiden Fernsehern muss die App ab Version 1.4.0 geöffnet sein.

## 3. Schauen
1. Öffne die App auf dem Fernseher. Sie empfängt nur, solange sie geöffnet ist.
2. Starte das Video kurz in Safari und verlasse das Vollbild.
3. Tippe auf **Teilen** und dann auf **An TV senden**.

## Bildqualität
Die App wählt möglichst die höchste Stufe, die sie anzeigen kann, meist 1080p. Die Wiedergabeleiste zeigt die aktuelle Auflösung. Bei YouTube findest du mit **▼** auch „In der YouTube-App öffnen“, dort geht bis zu 4K. Mit **▼** und „Qualität ändern“ wählst du selbst. Der Punkt erscheint nur, wenn der Player seine Stufen verrät.

## Kopiergeschützte Videos
Der Kopierschutz gibt ein Video immer nur für ein bestimmtes Gerät frei. Die Freigabe auf dem iPhone gilt deshalb nicht für den Fernseher, dein Konto aber schon:
- Ist die TV-App des Anbieters installiert (z. B. Netflix, Disney+, Prime Video), öffnet „An TV senden“ das Video dort. Melde dich in dieser App einmal an.
- Sonst versucht die App es auf der Webseite. Melde dich dort einmal mit dem Zeiger an.

## Fernbedienung
| Taste | Beim Video | Auf der Webseite |
|---|---|---|
| OK | Pause / Weiter | Klicken (lange drücken: Videoliste) |
| ◀ ▶ | Tippen: 10 Sekunden springen. Halten: über die Leiste spulen, beim Loslassen spielt es dort weiter (Zurück bricht ab) | Zeiger bewegen |
| ▲ | Zeit anzeigen | Zeiger bewegen, am Rand scrollen |
| ▼ | Videoliste | Zeiger bewegen, am Rand scrollen |
| Zurück | Beenden | Beenden |

Läuft das falsche Video, drücke **▼** und wähle ein anderes. Die App merkt sich den Player für diese Webseite. In der Liste kannst du auch den Werbeblocker für die Seite ausschalten.

## So kommt das Video auf den Fernseher
1. Kennt das iPhone die direkte Adresse des laufenden Videos, spielt der Fernseher sie ohne Webseite und ohne Werbung ab. Starte dafür auf dem iPhone das richtige Video, nicht nur die Werbung davor.
2. Sonst lädt der Fernseher die Webseite und sucht das Video dort.

## Wenn kein Video gefunden wird
Fragt die Seite zuerst etwas (Alter, Cookies, „Ich bin ein Mensch“), zeigt die App sie an. Bestätige es mit dem Zeiger, danach sucht die App von selbst weiter.

Die App versucht es dann von selbst noch einmal ohne Werbeblocker und danach mit der Computer-Version der Seite. Was klappt, merkt sie sich für diese Seite. In der Liste (**▼** beim Video, **OK lange** auf der Webseite) kannst du beides auch selbst umschalten.

Liegt eine Abfrage über der Seite (Alter, Cookies), bestätige sie einmal mit dem Zeiger. Hilft das nicht, drücke **OK lange** und öffne **Technische Details**. Die Angaben dort zeigen, woran es liegt.

## Updates
Die App sucht beim Start nach einer neuen Version. Gibt es eine, steht das auf der Startseite. Installieren kannst du sie unter **Einstellungen → Updates**.

## Was nicht geht
- Kopiergeschützte Videos von Anbietern, die weder eine App für deinen Fernseher haben noch die Wiedergabe im Browser erlauben.
- Werbung entfernen, die fest ins Video eingebaut ist.
- Auf Seiten mit Anmeldung musst du dich einmal am Fernseher anmelden.

## Entwicklung
Tests: `./gradlew testDebugUnitTest` und `node tests/web/inject.test.js` (braucht Playwright). Steht auf `main` in `gradle.properties` eine neue `appVersion`, baut und veröffentlicht GitHub eine signierte APK. Dafür nötig sind die Actions-Secrets `KEYSTORE_BASE64` und `KEYSTORE_PASSWORD`.

Werbeliste: [StevenBlack/hosts](https://github.com/StevenBlack/hosts), MIT-Lizenz.
