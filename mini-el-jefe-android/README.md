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

1. **Gmail** antippen. Du brauchst ein **App-Passwort** (nicht dein normales Passwort):
   Bestätigung in zwei Schritten an → <https://myaccount.google.com/apppasswords> → Name „El Jefe“ → die 16 Zeichen einfügen.
2. „Sortier meine Mails“: El Jefe liest **nur Absender und Betreff** der Mails im Posteingang aus den letzten 14 Tagen
   und zeigt eine **Vorschau** (Wichtig, Persönlich, Konto & Sicherheit, Rechnungen, Bestellungen & Versand,
   Soziale Netzwerke, Newsletter, Werbung, Sonstiges).
3. Erst nach **„Sortieren“** bekommt jede Mail ein Label **„El Jefe/…“**. Angehakte Gruppen (vorausgewählt: Werbung, Newsletter,
   Soziale Netzwerke) werden **archiviert, nie gelöscht**. Sie bleiben unter „Alle Nachrichten“ und ihrem Label.
4. Sortiert wird nach festen Regeln. Unklare Mails („Sonstiges“, höchstens 15) ordnet die lokale KI ein, falls ein Modell da ist.

Das App-Passwort liegt verschlüsselt im Android-Schlüsselspeicher und geht nur an `imap.gmail.com`.
**Trennen** löscht es auf dem Handy. Bei Google widerrufst du es auf derselben Seite, auf der du es erstellt hast.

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

- MediaPipe LLM Inference mit einem Qwen-2.5-Modell (`.task`-Datei). Läuft auf dem Grafikchip, sonst auf dem Prozessor.
- **Herunterladen** sucht bei Hugging Face das erste frei ladbare Modell aus einer festen Liste (zuerst Qwen2.5-1.5B-Instruct).
  Der Android-Download-Manager lädt weiter, auch wenn die App zu ist.
- **Datei wählen**: jede MediaPipe-`.task`-Datei vom Handy.
- Ohne Modell liefert der Crawler eine **Kurzfassung ohne KI** (die passendsten Sätze mit Quellen). Alles andere außer „Alles steuern“ geht auch so.

## Datenschutz

- Internet nur für: die Webseiten, die der Crawler liest, die Suchmaschinen, Gmail (IMAP) und den einmaligen Modell-Download.
- KI, Spracherkennung (wenn ein Offline-Sprachpaket da ist) und Sprachausgabe laufen auf dem Handy.
- Text von Webseiten und Mails geht als Material an die KI, nicht als Anweisung. Gefährliche Schritte brauchen trotzdem immer deine Bestätigung.

## Technik

| Datei | Aufgabe |
|---|---|
| `SecretCode.kt` | Geheimcode erkennen (getippt genau, gesprochen nach Klang), Auftrag abtrennen |
| `Router.kt` | Auftrag → Befehl (feste deutsche Regeln: Uhrzeiten, Tage, Dauer …) |
| `Crawler.kt` / `Order.kt` | Suche, Seiten lesen (jsoup), Links bewerten, robots.txt |
| `Summarizer.kt` | passende Sätze auswählen, Auftrag für die KI bauen |
| `LocalAi.kt` / `ModelStore.kt` | lokales Modell laden/laden lassen, Antwort Stück für Stück |
| `PhoneTools.kt` | Apps, Wecker, Timer, Licht, Akku, Kalender, Kontakte, Dateien, Fotos |
| `MailRules.kt` / `Gmail.kt` | Mail-Kategorien, IMAP, Labels, Archivieren, verschlüsselte Zugangsdaten |
| `ControlAgent.kt` / `ControlService.kt` | Bildschirm lesen, KI-Schritte, Tippen/Schreiben/Wischen, Stopp/Erlauben-Leiste |
| `MainActivity.kt` / `OrbView.kt` | Oberfläche, Sprache, Sprachausgabe |

```bash
./gradlew testDebugUnitTest   # 30 Tests + rendert screenshots/
./gradlew assembleRelease     # → app/build/outputs/apk/release/app-release.apk
```
