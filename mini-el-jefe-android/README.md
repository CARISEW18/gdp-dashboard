# Mini El Jefe fürs Galaxy S26 Ultra

Die Handy-Version von El Jefe. Er **schläft**, bis du den **Geheimcode** sagst oder tippst (Standard: „El Jefe“).
Dann kriecht er durchs Netz, steuert dein Handy und sortiert deine Gmail-Mails. Die KI läuft **lokal auf dem Handy**.

![Schlafmodus](screenshots/1-schlaf.png) ![Wach](screenshots/2-wach-hilfe.png)

## Installation

1. `release/ElJefe.apk` am Handy herunterladen, öffnen, **Installieren**.
   Blockiert? *Einstellungen → Sicherheit und Datenschutz → Auto Blocker* kurz aus.
2. **El Jefe** öffnen, Geheimcode „El Jefe“ tippen oder 🎤 drücken und sagen.
3. Optional, aber empfohlen: **KI-Modell → Gemma 4 E4B laden** (3,66 GB, am besten im WLAN).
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

### Mit Google-Konto (empfohlen)
Kein Passwort in der App, echte Gmail-Labels, und Gmails eigene Sortierung (Werbung, Soziale Netzwerke) hilft mit.
Google verlangt dafür einmalig ein eigenes kleines Cloud-Projekt (kostenlos, ca. 10 Minuten, am PC am einfachsten).
Die Schritte stehen auch in der App unter **Gmail**:

1. <https://console.cloud.google.com/projectcreate> → neues Projekt „El Jefe“.
2. <https://console.cloud.google.com/apis/library/gmail.googleapis.com> → **Aktivieren**.
3. <https://console.cloud.google.com/auth/overview> → **Jetzt starten**: App-Name „El Jefe“, deine Adresse, Zielgruppe **Extern**.
4. <https://console.cloud.google.com/auth/audience> → **App veröffentlichen** („In Produktion“).
   Im Testmodus nimmt Google die Freigabe nach 7 Tagen zurück, das war bisher der häufigste Grund für „geht plötzlich nicht mehr“.
   (Wer im Testmodus bleibt, muss dort seine Adresse als Testnutzer eintragen und alle 7 Tage neu zustimmen.)
5. <https://console.cloud.google.com/auth/clients/create> → Typ **Android**, Paketname `com.eljefe.mini`,
   SHA-1 aus der App (Knopf „Paketname + SHA-1 kopieren“). Für die APK in diesem Ordner ist das
   `A5:7D:5F:9B:55:87:F7:13:CA:34:3B:69:91:48:59:5D:28:B7:48:9B`.
6. In El Jefe **Gmail → Mit Google anmelden**. Die Warnung „App nicht überprüft“ kommt, weil es deine eigene App ist:
   *Erweitert → Zu El Jefe wechseln*.

**Seit 1.2 zuverlässiger:**
- El Jefe **merkt sich das Konto** (keine Kontoauswahl mehr bei mehreren Google-Konten auf dem Handy).
- Läuft der Zugangsschlüssel ab, holt er **von selbst einen neuen** und wiederholt den Auftrag.
  Kurze Störungen (Netz weg, Google überlastet) werden bis zu dreimal wiederholt.
- **Gmail → Verbindung testen** prüft Schritt für Schritt (Play-Dienste, Internet, Anmeldung, Gmail-API, Labels)
  und sagt bei ❌ genau, was fehlt, mit Knopf **Beheben** zur richtigen Seite in der Google Cloud.
- Ist zusätzlich ein **App-Passwort** gespeichert, nimmt El Jefe es automatisch, wenn das Google-Konto mal hakt.
- **Trennen** nimmt die Freigabe auch bei Google zurück. Kontrolle: <https://myaccount.google.com/connections>.
- **Bricht die Anmeldung ab** (ab 1.2.1), liest El Jefe Googles Fehlercode aus und sagt, woran es liegt:
  geht die Google-Seite sofort wieder zu, fehlt fast immer die Einrichtung in der Cloud (Schritte 1–5);
  bricht sie ab, nachdem du etwas gesehen hast, meist „Zugriff blockiert“ (Schritt 4) oder „Zurück“ statt „Erweitert“.
- **Code 8** („interner Fehler“, ab 1.2.2): El Jefe zeigt jetzt Googles genaue Meldung mit an und hat einen Knopf
  **Nochmal versuchen**. Kommt Code 8 wieder, fehlt fast immer etwas in der Cloud-Einrichtung (Projekt mit Gmail API,
  Google Auth Platform, veröffentlicht oder Testnutzer, Android-Client im selben Projekt). Der schnelle Ausweg ist das App-Passwort.

### Mit App-Passwort (2 Minuten, ohne Cloud-Projekt)
Sortiert genauso: echte Labels, Archivieren und seit 1.2.1 auch Gmails eigene Kategorien (über Gmails IMAP-Suche).
**Gmail → App-Passwort einrichten**. Bestätigung in zwei Schritten an → <https://myaccount.google.com/apppasswords> → 16 Zeichen einfügen.
Das Passwort liegt verschlüsselt im Android-Schlüsselspeicher und geht nur an `imap.gmail.com`.

Läuft ein Gmail-Auftrag (oder ein anderer Befehl), heißt der Knopf unten **Stopp** (ab 1.2.2). Ein Abbruch wird als
„Abgebrochen“ angezeigt und nicht mehr als Gmail-Fehler („StandaloneCoroutine was cancelled“). Beim Sortieren sieht man,
wann die KI lädt und wie viele unklare Mails sie schon eingeordnet hat.

### So sortiert El Jefe
„Sortier meine Mails“: Er liest **nur Absender und Betreff** und Gmails Kategorie (mit Google-Konto auch eine kurze Vorschau)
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
  Mit Gemma 4 E4B klappt das deutlich besser als mit den kleinen Modellen von 1.0/1.1.
- Die Bedienungshilfe kann alles auf dem Bildschirm lesen. Schalte sie aus, wenn du sie nicht brauchst.

## Lokale KI (seit 1.2: Gemma 4)

Googles **Gemma 4** über die neue Laufzeit **LiteRT-LM** (Nachfolger von MediaPipe), frei ladbar, Apache-2.0-Lizenz.
Messwerte für das **Galaxy S26 Ultra** aus den offiziellen Modellkarten (Grafikchip, 1024 Token rein, 256 raus):

| Modell | Datei | Größe | Schreibtempo | Erste Antwort |
|---|---|---|---|---|
| **Gemma 4 E4B** (empfohlen) | `gemma-4-E4B-it.litertlm` | 3,66 GB | ca. 22 Token/s | 0,8 s |
| Gemma 4 E2B (schneller) | `gemma-4-E2B-it.litertlm` | 2,59 GB | ca. 52 Token/s | 0,3 s |

- El Jefe empfiehlt das Modell nach Arbeitsspeicher: ab ca. 7 GB (das S26 Ultra hat 12/16 GB) **E4B**, sonst E2B.
  Unter **KI-Modell** kannst du jederzeit wechseln.
- Größere Modelle (Gemma 4 12B/26B, Qwen3.5 9B) gibt es auch, sie sind aber für PCs gedacht und zu langsam
  bzw. zu groß fürs Handy.
- Startet erst auf dem **Grafikchip**, sonst auf dem **Prozessor**. Stürzt der Grafikchip-Start einmal ab,
  merkt El Jefe das und nimmt beim nächsten Mal von selbst den Prozessor („Grafikchip wieder versuchen“ setzt das zurück).
- Download: eigener Downloader mit Fortschritt in der Benachrichtigung, bis zu 8 neue Versuche,
  **setzt an derselben Stelle fort**. Danach prüft El Jefe die **SHA-256-Prüfsumme**. Eine beschädigte Datei wird
  gelöscht statt die App abstürzen zu lassen. Die alten Qwen-Modelle (`.task`) werden danach gelöscht.
- Eigene Modelle: **Modell-Datei vom Handy wählen** nimmt jede LiteRT-LM-Datei (`.litertlm`).
  Die Rückfragen vor Senden, Kaufen, Löschen usw. gelten bei jedem Modell.
- Notlösung: **Im Browser herunterladen** und danach **Modell-Datei vom Handy wählen**.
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
| `LocalAi.kt` / `ModelStore.kt` | Gemma 4 mit LiteRT-LM starten (Grafikchip/Prozessor, Startschutz), Modellwahl, Prüfsumme |
| `ModelDownloadService.kt` / `ResumableDownload.kt` | eigener Download mit Fortsetzen, Wiederholen, Benachrichtigung |
| `PhoneTools.kt` | Apps, Wecker, Timer, Licht, Akku, Kalender, Kontakte, Dateien, Fotos |
| `MailRules.kt` | Mail-Kategorien (feste Regeln + Gmails eigene Kategorien) |
| `GoogleMail.kt` | Gmail-API mit Google-Konto: Anmeldung, Schlüssel erneuern, Verbindung testen, Labels, Archivieren |
| `Gmail.kt` | Gmail per IMAP mit App-Passwort, verschlüsselte Zugangsdaten |
| `ControlAgent.kt` / `ControlService.kt` | Bildschirm lesen, KI-Schritte, Tippen/Schreiben/Wischen, Stopp/Erlauben-Leiste |
| `MainActivity.kt` / `OrbView.kt` | Oberfläche, Sprache, Sprachausgabe |

```bash
./gradlew testDebugUnitTest   # 45 Tests + rendert screenshots/
./gradlew assembleRelease     # → app/build/outputs/apk/release/app-release.apk
```
