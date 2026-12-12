# Mini El Jefe fürs Galaxy S26 Ultra

Die Handy-Version von El Jefe. Er **schläft**, bis du den **Geheimcode** sagst oder tippst (Standard: „El Jefe“).
Dann kriecht er durchs Netz, steuert dein Handy und sortiert deine Gmail-Mails. Die KI läuft **lokal auf dem Handy**.

![Schlafmodus](screenshots/1-schlaf.png) ![Wach](screenshots/2-wach-hilfe.png)

## Installation

1. `release/ElJefe.apk` am Handy herunterladen, öffnen, **Installieren**.
   Blockiert? *Einstellungen → Sicherheit und Datenschutz → Auto Blocker* kurz aus.
2. **El Jefe** öffnen, Geheimcode „El Jefe“ tippen oder 🎤 drücken und sagen.
3. Optional, aber empfohlen: **KI-Modell → Herunterladen** (ca. 1,5–2 GB, am besten im WLAN).
4. Schnellstart: Kachel **„El Jefe“** in die Schnelleinstellungen ziehen (oben runterwischen → ✏️).
   Ein Tipp darauf öffnet El Jefe und er hört sofort zu.

## Geheimcode

- **Gesprochen** wird nach Klang verglichen („El Chefe“, „El Hefe“, „Elle Jeffe“ gehen auch).
  Auftrag gleich dahinter: „El Jefe, Wecker um 6:30“.
- **Getippt** muss er genau stimmen (Groß-/Kleinschreibung und Satzzeichen sind egal).
- Ändern unter **Einstellungen**. Ehrlich gesagt: Gesprochen ist der Code ein Weckwort, kein Passwort,
  denn wer ihn hört, kann ihn nachsagen. Für echte Geheimhaltung einen eigenen Code nehmen und tippen.
- Verlässt du die App oder lässt sie 5 Minuten liegen, schläft El Jefe wieder ein.
  Im App-Wechsler wird der Inhalt nicht angezeigt.

## Was er kann

| Bereich | Beispiel | Was passiert |
|---|---|---|
| 🌐 Web-Crawler | „such nach Akku-Tipps S26“, „heise.de“ | sucht (DuckDuckGo → Bing → Wikipedia), liest bis zu 8 Seiten (einstellbar 3–25), folgt passenden Links, beachtet robots.txt; Antwort mit Quellen [1], [2] |
| 📱 Apps | „öffne Spotify“ | startet die App (verzeiht Tippfehler) |
| ⏰ Wecker & Timer | „Wecker um 6:30“, „weck mich halb acht“, „Timer 10 Minuten“ | stellt ihn in der Uhr-App |
| 🔦 Licht & Akku | „Taschenlampe an“, „Akku“ | |
| 📅 Kalender | „Was steht morgen an?“, „Trag Zahnarzt Freitag um 10 Uhr ein“ | Eintragen erst nach Bestätigung |
| 👥 Kontakte | „Ruf Mama an“, „SMS an Tom: bin gleich da“ | wählt bzw. bereitet vor; **anrufen und senden tust du** |
| 📁 Dateien & Fotos | „Finde PDF Versicherung“, „Zeig Fotos von gestern“, „Downloads aufräumen“ | Löschen nur nach Bestätigung |
| ✉️ Gmail | „Sortier meine Mails“, „Neue Mails?“ | siehe unten |
| 🤖 Alles steuern | „steuer in YouTube: such nach Lofi“, „tippe auf Einstellungen“, „scroll runter“, „zurück“ | siehe unten |

Rechte fragt El Jefe erst, wenn ein Befehl sie braucht.

## Gmail sortieren

### Mit Google-Konto (empfohlen, ab 1.1)
Kein Passwort in der App, echte Gmail-Labels, und Gmails eigene Sortierung (Werbung, Soziale Netzwerke) hilft mit.
Google verlangt dafür einmalig ein eigenes kleines Cloud-Projekt (kostenlos, ca. 10 Minuten). Die Schritte stehen auch in der App unter **Gmail**:

1. <https://console.cloud.google.com/projectcreate> → neues Projekt „El Jefe“.
2. <https://console.cloud.google.com/apis/library/gmail.googleapis.com> → **Aktivieren**.
3. <https://console.cloud.google.com/auth/overview> → **Jetzt starten**: App-Name „El Jefe“, deine Adresse, Zielgruppe **Extern**.
   Danach unter **Zielgruppe → Testnutzer** deine Gmail-Adresse eintragen.
4. <https://console.cloud.google.com/auth/clients/create> → Typ **Android**, Paketname `com.eljefe.mini`,
   SHA-1 aus der App (Knopf „Paketname + SHA-1 kopieren“). Für die APK in diesem Ordner ist das
   `A5:7D:5F:9B:55:87:F7:13:CA:34:3B:69:91:48:59:5D:28:B7:48:9B`.
5. In El Jefe **Gmail → Mit Google anmelden**. Die Warnung „App nicht überprüft“ kommt, weil es deine eigene App ist: *Erweitert → Weiter*.

Im Testmodus fragt Google eventuell alle 7 Tage neu nach der Freigabe. El Jefe zeigt die Abfrage dann von selbst.
Widerrufen: <https://myaccount.google.com/connections>.

### Mit App-Passwort (Alternative)
**Gmail → Stattdessen App-Passwort benutzen**. Bestätigung in zwei Schritten an → <https://myaccount.google.com/apppasswords> → 16 Zeichen einfügen.
Das Passwort liegt verschlüsselt im Android-Schlüsselspeicher und geht nur an `imap.gmail.com`.

### So sortiert El Jefe
„Sortier meine Mails“: Er liest **nur Absender und Betreff** (mit Google-Konto auch Gmails Kategorie und eine kurze Vorschau)
der Mails im Posteingang aus den letzten 14 Tagen und zeigt eine **Vorschau**: Wichtig, Persönlich, Konto & Sicherheit, Rechnungen,
Bestellungen & Versand, Soziale Netzwerke, Newsletter, Werbung, Sonstiges. Erst nach **„Sortieren“** bekommt jede Mail ein Label **„El Jefe/…“**.
Angehakte Gruppen (vorausgewählt: Werbung, Newsletter, Soziale Netzwerke) werden **archiviert, nie gelöscht**.
Unklare Mails (höchstens 15) ordnet die lokale KI ein, falls ein Modell da ist.

## Alles steuern (Bedienungshilfe)

Einschalten: **Steuerung** → *Einstellungen öffnen* → *Installierte Apps* → *El Jefe* → an.
Ausgegraut? *Einstellungen → Apps → El Jefe → ⋮ → „Eingeschränkte Einstellungen zulassen“*.

- **Einfache Befehle** gehen ohne KI: „tippe auf …“, „zurück“, „Startbildschirm“, „scroll runter/hoch“.
- **Freie Aufgaben** („steuer in Spotify: spiel meine Lieblingssongs“) brauchen das KI-Modell. El Jefe liest den Bildschirm,
  die KI wählt den nächsten Schritt, höchstens 12 Schritte.
- Unten steht dabei immer eine Leiste mit **Stopp**. Knöpfe wie **Senden, Kaufen, Bestellen, Bezahlen, Löschen, Anrufen,
  Bestätigen** drückt El Jefe nur, wenn du dort **Erlauben** tippst.
- Ehrlich: Ein kleines Handy-Modell ist bei langen Aufgaben in fremden Apps unzuverlässig. Kurze, klare Aufträge klappen am besten.
  Das Qwen-3B-Modell ist klüger, aber langsamer (Datei unter **KI-Modell → Datei wählen**).
- Die Bedienungshilfe kann alles auf dem Bildschirm lesen. Schalte sie aus, wenn du sie nicht brauchst.

## Lokale KI

- MediaPipe LLM Inference mit Qwen 2.5 (`.task`-Datei). Läuft auf dem Grafikchip, sonst auf dem Prozessor.
- **KI-Modell → Herunterladen** holt `Qwen2.5-1.5B-Instruct_multi-prefill-seq_q8_ekv4096.task` (1,6 GB) von Hugging Face.
  **Kleines Modell** holt die 0,5B-Version (550 MB): schneller, aber einfacher.
- Seit 1.1 lädt El Jefe **selbst** statt mit dem Android-Download-Manager (der große Dateien auf Samsung-Handys gern still
  in „wartet auf WLAN“ parkt). Fortschritt, Tempo und Restzeit stehen in der App und in der Benachrichtigung.
  Bricht die Verbindung ab, versucht er es bis zu 8-mal neu und **setzt an derselben Stelle fort**. „Anhalten“ und „Weiter“ gehen jederzeit.
- Notlösungen: **Im Browser herunterladen** und danach **Modell-Datei vom Handy wählen**, oder jede andere MediaPipe-`.task`-Datei wählen.
- Ohne Modell liefert der Crawler eine **Kurzfassung ohne KI**. Alles andere außer „Alles steuern“ geht auch so.

## Datenschutz

- Internet nur für: die Webseiten, die der Crawler liest, die Suchmaschinen, Gmail (API oder IMAP) und den einmaligen Modell-Download.
- KI, Spracherkennung (wenn ein Offline-Sprachpaket da ist) und Sprachausgabe laufen auf dem Handy.
- Text von Webseiten und Mails geht als Material an die KI, nicht als Anweisung. Gefährliche Schritte brauchen trotzdem immer deine Bestätigung.

## Technik

| Datei | Aufgabe |
|---|---|
| `SecretCode.kt` | Geheimcode erkennen (getippt genau, gesprochen nach Klang), Auftrag abtrennen |
| `Router.kt` | Auftrag → Befehl (feste deutsche Regeln: Uhrzeiten, Tage, Dauer …) |
| `Crawler.kt` / `Order.kt` | Suche, Seiten lesen (jsoup), Links bewerten, robots.txt |
| `Summarizer.kt` | passende Sätze auswählen, Auftrag für die KI bauen |
| `LocalAi.kt` / `ModelStore.kt` | lokales Modell starten, passende Datei bei Hugging Face finden |
| `ModelDownloadService.kt` / `ResumableDownload.kt` | eigener Download mit Fortsetzen, Wiederholen, Benachrichtigung |
| `PhoneTools.kt` | Apps, Wecker, Timer, Licht, Akku, Kalender, Kontakte, Dateien, Fotos |
| `MailRules.kt` | Mail-Kategorien (feste Regeln + Gmails eigene Kategorien) |
| `GoogleMail.kt` | Gmail-API mit Google-Konto: Anmeldung, Labels, Archivieren |
| `Gmail.kt` | Gmail per IMAP mit App-Passwort, verschlüsselte Zugangsdaten |
| `ControlAgent.kt` / `ControlService.kt` | Bildschirm lesen, KI-Schritte, Tippen/Schreiben/Wischen, Stopp/Erlauben-Leiste |
| `MainActivity.kt` / `OrbView.kt` | Oberfläche, Sprache, Sprachausgabe |

```bash
./gradlew testDebugUnitTest   # 39 Tests + rendert screenshots/
./gradlew assembleRelease     # → app/build/outputs/apk/release/app-release.apk
```
