# Dynamische Insel für das Galaxy S26 Ultra

Eine Android-App, die eine iPhone-ähnliche **Dynamische Insel** um die Frontkamera legt.
Die Pille wächst, schrumpft und federt, je nachdem, was gerade passiert.

**Neu in 1.3:**
- **Kein Zappeln mehr:** Die Insel wird jetzt in ein festes, bildschirmbreites Fenster gezeichnet, das sich nie seitlich bewegt. Berührungen laufen über ein eigenes, unsichtbares Fenster. Vorher wurde das Fenster bei jeder Größenänderung verschoben, und beim Aufklappen war es breiter als der Bildschirm. Dadurch ist die Insel kurz zur Seite gesprungen.
- **Ziehen wie mit dem Finger festgehalten:** Nach unten ziehen öffnet, nach oben schieben schließt. Die Insel folgt dem Finger 1:1, mit Gummiband-Effekt am Ende, einem kleinen Klick (Vibration), sobald Loslassen öffnen bzw. schließen würde, und sie übernimmt beim Loslassen den Schwung des Fingers.
- **Ruhigere Federn:** nur noch ein leichtes Nachfedern beim Aufklappen, kein Wackeln beim Antippen.

**Neu in 1.2:**
- **Glas-Look:** Die Insel ist halbtransparent, mit leichtem Glanz und feinem Rand. Die Transparenz lässt sich von 0 % (schwarz wie beim iPhone) bis 80 % einstellen.
- **Runterziehen zum Öffnen:** Die Insel folgt dem Finger und klappt beim Loslassen auf. Ein kurzer, schneller Wisch reicht auch.
- **Stapeln:** Laufen mehrere Aktivitäten gleichzeitig (z. B. Timer und Musik), zeigt die Insel die wichtigste. Die zweite erscheint als kleine runde Blase daneben. Aufgeklappt stehen bis zu drei Aktivitäten untereinander.

![Animation](screenshots/insel-animation.gif)

![Alle Zustände](screenshots/uebersicht.png)

*(Die Bilder werden mit `./gradlew testDebugUnitTest` aus dem echten App-Code gerendert. Statusleiste und Hintergrund sind nachgestellt.)*

| Was | Kompakt (klein) | Ausgeklappt (antippen) |
|---|---|---|
| 🎵 Musik (Spotify, YouTube Music, …) | Cover + animierter Equalizer in Cover-Farbe | Titel, Interpret, Fortschritt (antippen zum Spulen), ⏮ ⏯ ⏭ |
| 💬 Neue Benachrichtigung | – | klappt 5 s auf: Bild, Absender, Text. Antippen öffnet die App |
| 📞 Anruf | eingehend: pulsierender grüner Hörer + Name; laufend: Anrufdauer | Kontaktbild, Name, Annehmen/Ablehnen bzw. Aktionen |
| ⏱ Timer / Stoppuhr / Aufnahme | Symbol + laufende Zeit | große Zeit + Knöpfe der Benachrichtigung (z. B. Pause) |
| 🧭 Navigation / Live-Updates (Android 16) | App-Symbol + Kurztext | Titel + Text |
| ⬇️ Downloads | Fortschrittsring | Fortschrittsbalken + Prozent |
| 🔋 Laden | Akku mit Blitz + Prozent (ca. 3 s) | – |
| 🔕 Ton-Modus | Lautlos / Vibrieren / Ton an (ca. 3 s) | – |
| 🗂 Mehrere gleichzeitig | wichtigste in der Insel, zweite als Blase daneben | alle untereinander: die wichtigste groß, weitere als Zeile (Musik mit ⏯) |

Reihenfolge im Stapel: eingehender Anruf > laufender Anruf > Timer/Stoppuhr > Navigation > Musik (läuft) > Download > Musik (pausiert).

**Gesten:** Antippen oder **nach unten ziehen** klappt die Insel auf · **nach oben schieben** klappt sie zu (beides folgt dem Finger) · **neben** der Insel nach unten wischen öffnet die Benachrichtigungsleiste · außerhalb tippen schließt.

Datenschutz: Die App hat **keine Internet-Berechtigung**, also werden keine Daten verschickt. Auf dem Sperrbildschirm zeigt sie nur „Neue Benachrichtigung“ statt des Inhalts.

---

## Installation (ca. 3 Minuten)

1. **APK aufs Handy laden:** `release/DynamischeInsel.apk` herunterladen (direkt am Handy).
2. **Öffnen → Installieren.** Fragt das Handy nach „Unbekannte Apps installieren“, für den Browser/„Eigene Dateien“ erlauben.
   *Wird die Installation blockiert?* Dann ist vermutlich der **Auto Blocker** an: Einstellungen → Sicherheit und Datenschutz → Auto Blocker → kurz ausschalten (danach wieder einschalten).
3. **App „Dynamische Insel“ öffnen** und die zwei Schritte oben abarbeiten:
   - **1 · Benachrichtigungszugriff → Erlauben** (für Musik, Anrufe, Timer, Nachrichten)
   - **2 · Bedienungshilfe → Öffnen** → *Installierte Apps* → *Dynamische Insel* → einschalten.
4. **Schalter ausgegraut / „Eingeschränkte Einstellung“?** Android schützt diese Rechte bei Apps, die nicht aus dem Play Store kommen:
   Einstellungen → Apps → Dynamische Insel → oben rechts **⋮** → **„Eingeschränkte Einstellungen zulassen“** → dann Schritt 1 und 2 nochmal.
5. Fertig: Die Insel erscheint um die Kamera. Unter **Ausprobieren** gibt es Test-Knöpfe (Nachricht, Timer, Laden und „Stapel: Timer + Download“).
6. **Update von einer älteren Version:** Das neue APK einfach drüber installieren. Einstellungen und Rechte bleiben erhalten.

### Tipps
- **Transparenz** stellst du unter *Aussehen & Position* ein (Standard 35 %). Ab etwa 25 % bekommt die Schrift einen weichen Schatten, damit sie auf hellen Hintergründen lesbar bleibt. Ausgeklappt wird die Insel automatisch etwas dunkler, damit die Statusleiste nicht durchscheint.
- **Position/Größe** passt du mit den Schiebereglern an, bis die Pille genau um dein Kameraloch sitzt. „Position zurücksetzen“ stellt alles auf Standard.
- Unter den Reglern stehen **Messwerte** (Bildschirmgröße, erkannte Kamera-Position, gemessene Fensterposition). Sitzt die Insel falsch, hilft ein Screenshot davon bei der Fehlersuche.
- Seit Version 1.1 erkennt die App, wenn das Handy die Kameraposition in der vollen Panel-Auflösung (QHD+) meldet, obwohl der Bildschirm auf FHD+ läuft – vorher saß die Insel dann seitlich neben der Kamera.
- **Doppelte Pop-ups:** Android zeigt neue Nachrichten zusätzlich als eigenes Pop-up. Wer nur die Insel möchte, kann Pop-ups pro App abschalten
  (Einstellungen → Benachrichtigungen → App-Benachrichtigungen → App → „Als Pop-up anzeigen“ aus) oder in der Insel-App „Neue Benachrichtigungen“ ausschalten.
- **Insel verschwindet nie / ist nie zu sehen?** Testweise „Bei offener Benachrichtigungsleiste“ und „Im Vollbild“ unter *Ausblenden* ausschalten.
- **Akku:** Die Insel zeichnet nur, wenn sich etwas bewegt. Bei ausgeschaltetem Bildschirm ist sie inaktiv.

---

## Wie es funktioniert (technisch)

| Datei | Aufgabe |
|---|---|
| `IslandService.kt` | Bedienungshilfe-Dienst. Nur er darf ein Overlay (`TYPE_ACCESSIBILITY_OVERLAY`) **über** die Statusleiste legen. Er nutzt zwei Fenster: ein bildschirmbreites, nicht berührbares Zeichen-Fenster (ändert nur seine Höhe) und ein unsichtbares Touch-Fenster genau über der Insel. Findet das Kameraloch über `Display.getCutout()`, passt das Fenster an, blendet sich bei Querformat / offener Benachrichtigungsleiste aus, meldet Laden und Ton-Modus. |
| `NotifListener.kt` | `NotificationListenerService`: erkennt Live-Aktivitäten (Anruf, Chronometer, Fortschritt, Android-16-Live-Updates), neue Benachrichtigungen und über `MediaSessionManager` die laufende Musik (inkl. Akzentfarbe aus dem Cover). |
| `IslandView.kt` | Zeichnet alles selbst per Canvas (Glas-Look, Stapel-Blase), morpht mit Feder-Physik (`Spring.kt`) zwischen Ruhe → Kompakt → Ausgeklappt, blendet Inhalte über, verarbeitet Gesten (Ziehen folgt dem Finger 1:1, `VelocityTracker` gibt den Schwung an die Federn weiter). Nur die Fläche der Insel ist berührbar, der Rest des Bildschirms bleibt bedienbar. |
| `MainActivity.kt` | Einrichtung, Schieberegler, Schalter, Test-Knöpfe. |

Keine Bibliotheken außer dem Android-SDK → APK ist ~100 KB groß.

### Selbst bauen

```bash
./gradlew assembleRelease          # → app/build/outputs/apk/release/app-release.apk
./gradlew testDebugUnitTest        # rendert alle Zustände nach screenshots/ (Robolectric)
```

Oder den Ordner in **Android Studio** öffnen und auf ▶ drücken (Handy per USB mit aktiviertem USB-Debugging).
Hinweis: Das APK ist mit einem Debug-Schlüssel signiert. Wird es auf einem anderen Rechner neu gebaut, muss die alte Version vor dem Update deinstalliert werden.
