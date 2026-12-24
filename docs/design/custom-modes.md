# Eigene Modi — Konzept (Vorschlag)

> Stand 2026-12-02, **Vorschlag zur Freigabe**, noch nicht umgesetzt. Kompass `01a1a982-c4d6`
> („Eigene Modi mit eigenem Prompt anlegen (Desktop + Android), mit übersichtlichem Durchwechseln“).
> Betrifft Android und WhisperLoom Desktop; das gemeinsame Einstellungsformat liegt in
> `CTreitges/whisperloom-desktop` → `docs/settings-format.md`.

## 1. Ziel

Nutzer legen eigene Modi an: ein **Name** und eine **Anweisung** an das Textmodell („Schreib das als
freundliche Kunden-E-Mail“, „Übersetze ins Englische“, „Mach daraus eine Stichpunkt-Liste“). Ein Diktat
läuft dann wie bei den eingebauten Stufen durch die Textverbesserung, nur mit dieser Anweisung.

Wichtig (Christofs Vorgabe): **Auch bei vielen eigenen Modi bleibt es übersichtlich.** Dafür gibt es
überall genau **einen Platz** für alle eigenen Modi, der sie der Reihe nach durchschaltet.

## 2. Bedienung

### 2.1 Der eine Platz („Eigene“)

| Ort | Heute | Neu |
|---|---|---|
| Tastatur, Stufen-Leiste (`RefineBar`) | Aus · Glätten · Schön · Kurz · (Prompt) | dazu **ein** Feld, das den Namen des aktiven eigenen Modus zeigt (z. B. „E-Mail“) |
| Schwebender Knopf, Modus-Kreuz (PR #51) | Aus · Glätten · Verschönern · Zusammenfassen · (Prompt) | ein Ziel „Eigene“ statt eines zusätzlichen Ziels je Modus |
| Einstellungen › Text › Stufe | Radio-Liste | ein Eintrag „Eigener Modus“ mit Auswahlzeile darunter |
| Desktop: Stufen-Wähler am Cursor, Tray, Stufen-Hotkey | eingebaute Stufen | ein Eintrag „Eigene: <Name>“ |

Verhalten des Platzes:

1. **Tippen, wenn „Eigene“ noch nicht gewählt ist** → wählt den zuletzt benutzten eigenen Modus.
2. **Tippen, wenn „Eigene“ schon gewählt ist** → nächster eigener Modus (am Ende wieder der erste).
   Kurze Quittung in der Statuszeile wie heute bei den Stufen („Stufe: E-Mail“), TalkBack liest den Namen.
3. **Lange drücken** → Liste aller eigenen Modi zum direkten Wählen (bei mehr als ~4 Modi schneller als
   Durchschalten) und „Bearbeiten …“ (öffnet die Einstellungen).
4. **Keine eigenen Modi angelegt** → der Platz ist ausgeblendet (Tastatur wird nicht breiter).

Desktop: Der Stufen-Hotkey schaltet wie bisher durch die Stufen; steht er auf „Eigene“, schaltet ein
erneuter Druck durch die eigenen Modi, danach geht es mit „Aus“ weiter. **App-Profile** (`desktop.profiles[]`)
speichern heute nur einen Stufen-Schlüssel und der Hotkey ändert die Stufe des passenden Profils; ein Profil bekommt
deshalb ein eigenes optionales Feld `customActive` (`""` = keiner), das der Hotkey im Profil-Fall durchschaltet.
Ältere Desktop-Versionen bauen jedes Profil neu auf (`AppProfiles.Clean`) und verwerfen `profiles[].customActive`
still: der Import scheitert nicht, nur die Profil-Wahl des eigenen Modus geht dort verloren.

### 2.2 Anlegen und Bearbeiten (Einstellungen › Text › Eigene Modi)

- Liste mit Name und erster Zeile der Anweisung; Reihenfolge = Reihenfolge beim Durchschalten
  (verschieben per Pfeil-Knöpfe, barrierearm statt Ziehen).
- Felder: **Name** (Pflicht, höchstens 24 Zeichen, eindeutig), **Anweisung** (Pflicht, höchstens 2000
  Zeichen), optional **Textmodell** (leer = Modell der Stufe „Glätten“, `llm.stageModels.polish`).
- Höchstens 20 eigene Modi (Formular sagt das, statt still abzuschneiden).
- Löschen mit Rückfrage; war der gelöschte Modus aktiv, wird `customActive` leer und es gilt wieder die
  gespeicherte Stufe `refine.stage` (kann auch „Aus“ sein).
- Vorlagen-Knopf mit drei Beispielen (E-Mail, Stichpunkte, Englisch), damit der Einstieg leicht ist.

## 3. Textverbesserung mit eigener Anweisung

- System-Prompt = fester Rahmen + Anweisung des Nutzers. Der Rahmen bleibt wie bei den eingebauten
  Stufen: Sprache des Diktats, „gib nur den fertigen Text zurück, ohne Einleitung“, Füllwörter-Regel,
  Absätze-Regel. Die Anweisung steht als eigener, klar markierter Block darunter.
- Nachbearbeitung: eine **neue Variante** von `TextRefiner.cleanPrompt` (Vorspann und Anführungszeichen weg)
  **ohne** dessen Längenprüfung `requirePlausibleLength` — eine eigene Anweisung darf stark kürzen oder verlängern.
- Modell: `model` des Modus, leer = Modell der Stufe „Glätten“. **Kein** neuer Schlüssel unter
  `llm.stageModels`: ältere Versionen (Desktop `SyncValidator`, Android `SyncSettings`) lehnen dort jede unbekannte
  Stufe als Fehler ab, der ganze Import schlüge fehl.
- Fällt die Anfrage aus, gilt wie heute der Rohtext mit Hinweis.

## 4. Einstellungsformat (Vorschlag für v1, additiv)

```json
"refine": {
  "stage": "polish",
  "customActive": "email",
  "customModes": [
    {"id": "email", "name": "E-Mail", "instruction": "Schreib das als freundliche Kunden-E-Mail.", "model": ""}
  ]
}
```

- `refine.customActive` (Text, Standard `""`): ID des aktiven eigenen Modus; `""` = keiner, dann gilt
  `refine.stage`. **Bewusst kein neuer Wert für `refine.stage`:** Desktop prüft `refine.stage` streng, eine
  ältere Version würde eine Datei mit `"custom"` ganz ablehnen. Ein unbekanntes Feld innerhalb von `refine`
  geht in älteren Versionen nur verloren (Grundregeln des Formats), der Import scheitert nicht.
- `refine.customModes` (Liste, Standard `[]`): `id` (a–z, 0–9, `-`, höchstens 32, eindeutig), `name`,
  `instruction`, `model` (`""` = Standard). Listen werden beim Import ganz ersetzt (wie heute).
- Prüfung beim Import: Längen wie in 2.2, `customActive` muss eine vorhandene `id` oder `""` sein.
- Die Import-Vorschau nennt neue und geänderte eigene Modi mit **Namen und ganzer Anweisung** (seit Audit B6, vorher nur die erste Zeile; ab 2000 Zeichen gekürzt mit Hinweis), damit eine
  fremde Datei nicht still eine Anweisung austauscht. Ein Import setzt `customActive` (auch `profiles[].customActive`)
  **nie** auf einen Modus, den dieselbe Datei neu anlegt oder ändert (Warnung, bisherige Wahl bleibt). **Ausnahme
  Provisioning** (Datei bzw. Server der IT, gleicher Zusammenführungs-Code `SyncImport.Merge`): dort darf die IT einen
  Modus vorgeben; die Ausnahme hängt am Provisioning-Weg, nicht an der Datei.
- `refine.promptEnabled` bleibt unabhängig; „Prompt“ ist weiter eine eingebaute Stufe.
- **Richtlinie (Provisioning):** `refine.customModes` und `refine.customActive` sind sperrbare Pfade wie andere.
  Eine von der IT gesperrte (Fest) `refine.stage` schaltet `customActive` ab — sonst ginge Diktattext trotz Sperre
  „Aus“ an das Textmodell. Ist `refine` als Abschnitt gesperrt, gilt das für beide neuen Felder.
- Abwärts: Eine alte Version verwirft beide Felder still und nutzt `refine.stage`; ein Export aus einer alten
  Version enthält sie nicht, beim Import bleiben die vorhandenen eigenen Modi daher erhalten.

## 5. Sicherheit

- Die Anweisung ist Nutzertext und geht nur an das eingerichtete Textmodell, wie das Diktat selbst. Keine
  neuen Ziele, keine Keys im Format.
- Eine importierte Anweisung könnte das Modell anweisen, etwas anderes als den Diktattext auszugeben. Auf Android
  landet das nur im aktiven Feld. **Auf dem Desktop ist das ernster:** mit `insertMode: type` kann das aktive Feld
  ein Terminal sein, und `output.pressEnter` sendet danach Enter; auch `paste` mit mehrzeiligem Text kann in
  Konsolen Zeilen ausführen — eine fremde Anweisung könnte so einen Befehl ausführen lassen. Gegen: Vorschau mit erster Zeile der Anweisung (4.), kein automatisches Aktivieren importierter
  Modi (4.), Längen-Grenzen; auf dem Desktop zusätzlich bei eigenen Modi in Konsolen und Terminals **kein
  automatisches Enter und Zeilenumbrüche als Leerzeichen** — für `type` und `paste` (gleiche Erkennung wie heute
  beim Tippen von Zeilenumbrüchen).

## 6. Etappen

1. **Format:** `docs/settings-format.md` im Desktop-Repo um 4. ergänzen (Vertrag zuerst), Fixture
   `settings-v1.json` erweitern; Android-Tests lesen dieselbe Fixture.
2. **Android A1:** Prefs + Sync (`SyncSettings`, `SyncTree`), Einstellungs-Liste 2.2, Textverbesserung 3.
3. **Android A2:** Platz „Eigene“ in der Tastatur (2.1, Punkte 1–4) mit Robolectric-Tests über die echte Touch-Naht.
4. **Android A3:** Arm „Eigene“ im Modus-Kreuz des Knopfs (nach Merge von PR #51).
5. **Desktop D1:** Modell, Einstellungsseite, Stufen-Wähler, Tray und Hotkey.

## 7. Offene Fragen an Christof

1. Pro-Funktion (wie „Prompt“) oder für alle frei?
2. Modell je Modus wählbar (wie vorgeschlagen) oder ein gemeinsames Modell für alle eigenen Modi?
3. Reicht die Obergrenze von 20 Modi?

## 8. Nachtrag 2026-12-08: Plätze und „Nach Anweisung“ (umgesetzt in WA-MODES-CORE)

Verbindlich ist der Vertrag „Plätze und eigene Modi“ (Desktop und Android gleich, Arbeitsordner der Runs
`wl-android-pkg` und `wl-desktop-ux-modes`, `contract-slots.md`). Er beantwortet die offenen Fragen aus 7.:
Pro-Funktion wie „Prompt“, Modell je Modus, **keine Obergrenze** (statt 20). Was er gegenüber diesem Konzept ändert:

- **Plätze:** `refine.slots` (Liste aus genau 4 Texten, Standard `["polish","beautify","prompt","instruct"]`) legt fest,
  welche Modi neben „Aus“ und dem Platz „Eigene“ in Tastatur und Markieren-Menü stehen. Ein Eintrag ist ein
  eingebauter Schlüssel (`polish`, `beautify`, `summarize`, `prompt`, `instruct`) oder `custom:<id>`.
  Leseregel: fehlt, keine Liste oder nicht genau 4 → Standard; unbekannter Schlüssel oder `custom:<id>` ohne Modus →
  Standard derselben Position; Doppelte erlaubt. Android: `CustomModes.slotKeys`, gelesen über `Prefs.visibleSlots()`
  (die eine Lese-Funktion für Tastatur und Markieren-Menü).
- **Modus `instruct` („Nach Anweisung“, Tastatur „Anweisung“):** das Diktat ist die Anweisung, das Textmodell schreibt
  daraus den Text. Vorlage wörtlich aus dem Vertrag in `api/RefinePrompt.kt` (`RefinePrompt.instruct`, Paritätsquelle
  für den Desktop). Einziger neuer Wert für `refine.stage`; rechnet wie eigene Modi mit dem Modell der Stufe „Glätten“,
  `llm.stageModels` bekommt keinen Eintrag.
- **Eigene Modi** rechnen als `Refinement(INSTRUCT, custom = <Modus>)`: System-Prompt = fester Rahmen + Anweisung im
  Block `<auftrag>` (vertrauenswürdig), das Diktat nur in der Nutzer-Nachricht zwischen `<diktat>` (nicht
  vertrauenswürdig, Markierungen im Diktat fallen weg). Leere Anweisung → keine Anfrage, Hinweis, Text unverändert.
  Ohne Freischaltung gilt die gespeicherte Stufe, nie die Anweisung.
- **Eigene Seite „Modi“** in der Einstellungs-Übersicht unter „Textverbesserung“ (Vertrag, Nachtrag V1; Datei
  `ui/settings/ModesScreen.kt`): oben „Sichtbare Plätze“ (4 Auswahlen, „Standard
  wiederherstellen“), darunter die eigenen Modi (anlegen, bearbeiten, löschen mit Rückfrage, sortieren per Pfeil).
- **Zuletzt benutzt (2.1 Punkt 1):** Android merkt die ID des zuletzt benutzten eigenen Modus (`Prefs.lastCustomMode()`),
  nur auf dem Gerät, nicht im Sync-Format. „Eigene“ startet damit; ist er gelöscht oder keiner bekannt, mit dem ersten.
- **Laufender eigener Modus in der Anzeige:** „Textverbesserung“ nennt ihn über den Stufen und in der
  Einstellungs-Übersicht, die Startseite nennt ihn mit seinem Modell; keine Stufe ist dann als aktiv markiert.
- Unbekannte Felder in `refine` und in einzelnen Modi bleiben beim Lesen und Zurückschreiben erhalten.
