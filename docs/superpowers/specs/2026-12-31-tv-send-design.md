# An TV senden – Entwurf (freigegeben)

## Ziel
Videos von Video-Webseiten, die in Safari auf dem iPhone laufen, auf dem Android-TV ansehen.
AirPlay scheitert auf diesen Seiten oft; die Seiten enthalten viele Werbevideos.

## Ansätze
1. **Seite an TV senden (gewählt):** Die TV-App öffnet die Seite selbst und spielt das Hauptvideo. Volle Qualität, iPhone frei; einzelne Seiten können scheitern.
2. Bildschirm spiegeln: unabhängig vom Player, aber schlechteres Bild, fragil und aufwendig.
3. AirPlay-Empfänger: verworfen, hätte vermutlich dieselben Ausfälle.

## Verhalten
- iOS-Kurzbefehl im Teilen-Menü sendet Seitenadresse sowie, falls lesbar, Adresse, Position und Dauer des laufenden Videos.
- Kopplung per Code; Anfragen ohne gültigen Code werden abgelehnt.
- TV lädt die Seite in einer WebView, blockiert bekannte Werbeanbieter, Pop-ups und fremde Weiterleitungen.
- Kandidaten werden nach iPhone-Hinweis, Dauer, Größe und Stummschaltung bewertet; kurze Clips und Vorschauen fallen heraus.
- Eindeutiger Sieger: Vollbild, möglichst an gleicher Stelle. Sonst Auswahlliste, per Taste wieder aufrufbar.
- Pro Seite: gemerkter Player, Blocker abschaltbar.
- Kein Video gefunden: Seite anzeigen, mit Fernbedienung bedienbar. Fehler verständlich melden.
- Pause und Spulen per Fernbedienung.

## Nicht-Ziele
Spiegelung, AirPlay, kopiergeschützte Dienste, Play Store, iOS-App.

## Einschränkungen
iPhone und TV im selben WLAN. Test mit echtem iPhone/TV macht der Nutzer.

## Lieferung
APK plus deutsche Anleitung für Kurzbefehl und Installation. Übrige technische Wahl liegt beim Entwickler.
