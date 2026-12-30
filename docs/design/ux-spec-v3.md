> **Stand 2026-09-06, Grundlage der v3-Implementierung; Abweichungen siehe CHANGELOG/Code.** Kopie der verbindlichen UX-Spezifikation (Arbeitsstand `research/ux-spec.md`); Fundstellen-Verweise auf `research/*.md` meinen die Reports unter `docs/research/`. Spätere Versionen sind als Nachträge ergänzt (§6.13–§6.19 für 3.4.0 bis 3.9.0, Markierungen `[Stand x.y.z]`); bekannte Abweichung vom Rahmen in §0.2: targetSdk ist seit der Play-Store-Vorbereitung 36.

# WhisperLoom v3 — Verbindliche UX-Spezifikation

Stand: 2026-09-06 · Autor: Lead-Design/Compose-Architektur · Gültig für Branch `v3-redesign`.
Diese Datei ist die **einzige Vorlage** für die Implementierungs-Agenten. Wo die drei Entwürfe (A „Fokus", B „Dashboard", C „Assistent") Alternativen offen ließen, ist hier **entschieden**. Abweichungen nur mit ausdrücklicher Freigabe des Nutzers.

---

## 0. Entscheidung und Rahmen

### 0.1 Bewertung der Entwürfe (0–10)

| Entwurf | Abdeckung 9 Pkt. | Erstnutzer-Klarheit | Modern/Dark | Compose-M3-Umsetzbarkeit | Konsistenz | Aufwand | Gesamt |
|---|---|---|---|---|---|---|---|
| A „Fokus" | 9 | 8 | 8 | 9 | 9 | 8 | **8,3** |
| B „Dashboard" | 9 | 7 | 8 | 7 | 8 | 6 | **7,4** |
| C „Assistent" | 10 | 9 | 9 | 8 | 9 | 7 | **8,7** |

**Gewinner: C „Geführter Assistent".** Übernommen aus A: Home-Hero als erstes Element mit maximalem Gewicht, Stufen-Auswahl als Radio-Liste statt 4-fach-Segmented, Snackbar statt Toast, Ausweg „Einrichten" im Share-Screen, präzise Icon-Pfadgeometrie. Übernommen aus B: Barrierefreiheits-Regeln (Live-Regions, `stateDescription`, verschmolzene Zeilen), ReadinessBanner auf Home, „Position zurücksetzen", 21-Balken-Pegelband in der IME, Notification-Tap → Home. Verworfen: B's `NavHost` (keine Nav-Lib), B's „Letztes Diktat"-Zeile (neuer Zustand ohne Nutzen), C's Ausprobier-Feld auf Home (gehört zu Tastatur), C's 4-fach-Segmented für Stufen (Labels zu lang), A's `gpt-5-nano`-Default (Auslauf 12/2026), A/B-Blau als Akzent (Türkis aus C ist markanter und kollidiert nicht mit Aufnahme-Rot).

### 0.2 Technischer Rahmen (verbindlich, aus `compose-stack.md`)

- Stack: AGP 9.4.0 · Gradle 9.6.1 · JDK 17 · compileSdk 37 · targetSdk 35 (inzwischen 36, Play-Vorgabe) · minSdk 26 · Compose BOM **2026.08.00** (ui 1.12.0, **material3 1.4.0**) · activity-compose 1.13.0 · lifecycle-runtime-compose 2.11.0. Quelle: https://developer.android.com/develop/ui/compose/bom/bom-mapping
- **Keine** Navigation-Lib, **keine** `material-icons-*`-Artefakte, **keine** Expressive-APIs (`@ExperimentalMaterial3ExpressiveApi`). Nur stabile material3-1.4.0-Komponenten: `Scaffold`, `TopAppBar`/`LargeTopAppBar`, `ElevatedCard`/`OutlinedCard`, `ListItem`, `Switch`, `RadioButton`, `SingleChoiceSegmentedButtonRow`+`SegmentedButton`, `ExposedDropdownMenuBox`, `Button`/`FilledTonalButton`/`OutlinedButton`/`TextButton`/`IconButton`, `LinearProgressIndicator(progress = { })`, `CircularProgressIndicator`, `ModalBottomSheet`, `AlertDialog`, `AssistChip`/`FilterChip`/`InputChip`, `OutlinedTextField`, `Snackbar`, `HorizontalDivider`, `FlowRow` (foundation).
- Navigation: `MainActivity` (einzige Compose-Activity) mit `sealed class Screen` + `rememberSaveable` + `BackHandler`. `ShareTranscribeActivity` bleibt als Intent-Ziel (Compose-Inhalt, `excludeFromRecents`). `SetupActivity` und `SettingsActivity` entfallen; `xml/method.xml` `settingsActivity` → `MainActivity` mit Extra `route=settings`.
- Theme: fest dunkel (`darkColorScheme` aus §3), **kein** Dynamic Color, `enableEdgeToEdge(SystemBarStyle.dark(TRANSPARENT), SystemBarStyle.dark(TRANSPARENT))`, Manifest-Theme `Theme.Material.NoActionBar` mit `windowBackground = @color/loom_background`.
- Eine Farb-Wahrheit: alle Hex-Werte in `res/values/colors.xml` (Präfix `loom_`), Compose hebt sie per `colorResource()` in `darkColorScheme` + `LocalLoomColors` (CompositionLocal für `recording`, `success`, `warning` + Container). IME/Overlay/Notification lesen dieselben `@color/loom_*`.
- Icons: Material Symbols Rounded (Weight 400, Fill 0, 24 dp) von https://fonts.google.com/icons als `res/drawable/ic_<name>.xml` eingecheckt; Compose per `painterResource`. Liste in §3.3.

---

## 1. Screen-Inventar, Navigation, Startlogik

### 1.1 Inventar

| ID | Screen | Technik | Zweck |
|---|---|---|---|
| R | Router (unsichtbar) | `MainActivity`, Funktion | Assistent oder Home |
| H | **Home** | Compose | Hero-Button Knopf starten/beenden + Status |
| W | **Einrichtungs-Assistent** | Compose, `AnimatedContent` je Seite | W1 Willkommen · Schritte 1–7 · W9 Fertig |
| W-Ü | Schritt-Übersicht | `ModalBottomSheet` | alle Schritte mit Status, anspringbar |
| E | **Einstellungen (Hub)** | Compose | 5 Gruppen + Über |
| E1 | Erkennung | Compose | Engine · Anbieter/Key/Modell (Transkription) · Sprache · Kontext |
| E2 | Text | Compose | Stufe · KI-Füllwörter · eigener LLM-Zugang · Regeln ohne KI |
| E3 | Knopf & Tastatur | Compose | Knopf-Status/Start/Position · Berechtigungen · Tastatur · Probierfeld |
| E4 | Offline-Modelle | Compose | Liste · Download · Löschen · Auswahl · Engine-Schalter |
| E5 | Hilfe & Anleitung | Compose | Anleitung · API-Keys · Eigener Server · Offline · Datenschutz · Probleme |
| E6 | Über WhisperLoom | `ModalBottomSheet` | Version, Lizenzen, Quellcode |
| S | **Transkription** (Share-Ziel) | Compose in `ShareTranscribeActivity` | geteilte Sprachnachrichten |
| B1 | Sheet „Wo bekomme ich einen Key?" | `ModalBottomSheet` | Schritte + Link je Anbieter |
| B2 | Sheet „Eigenes Modell" | `ModalBottomSheet` | Freitext Modell-ID |
| B3 | Sheet „Füllwörter bearbeiten" | `ModalBottomSheet` | Chips je Sprache + eigene Wörter |
| D1 | Dialog „Modell löschen?" | `AlertDialog` | Bestätigung |
| D2 | Dialog „Über mobile Daten laden?" | `AlertDialog` | vor Download über gebührenpflichtiges Netz |
| V1 | Schwebender Knopf + Abbrechen-Ziel | View (Overlay) | 4 Zustände |
| V2 | IME-Tastatur | View | Halten-zum-Sprechen |
| N1 | Foreground-Notification | Framework | „Diktat aktiv" + Beenden |
| E7 | Erweiterte Optionen | Compose | Sprachauftrag: Schalter · Server-Adresse · Token · Verbindung prüfen · Anleitung |
| T2 | Tutorial „Sprachauftrag" | Compose, `HorizontalPager` | 4 Seiten; eigenes Gesehen-Flag (`agent_tutorial_seen`) |
| W1w | **Sprachauftrag-Widget** | RemoteViews (`AppWidgetProvider`) | 4 Zustände auf dem Startbildschirm; `updatePeriodMillis=0`; skalierbar 1×1 bis 4×2, Profil je Widget (§6.14) |
| N2 | Foreground-Notification Sprachauftrag | Framework | „Nimmt auf …" + Senden |
| P | Patchnotes | Compose (DetailScaffold) | Hero · Das Wichtigste · Frühere Versionen · Vor Version 3 · GitHub |

> **Nachtrag 3.7.1:** E, E5, E7 („Erweitert“), E8 (Widgets), W1c, T2 und W1w sind geändert — siehe [§6.15](#615-nachtrag-371-pro-widgets).

> **Nachtrag Patchnotes:** P ist neu, H, E5 und E6 haben ein „?“ neben der Versionsnummer — siehe [§6.17](#617-nachtrag-patchnotes-p).

> **Nachtrag 3.8.5:** E4 hat einen zweiten Abschnitt TEXTVERBESSERUNG, E2 die Karte „Offline-Erkennung“, H/E/W2b/V1/V2 kennen das lokale Textmodell — siehe [§6.18](#618-nachtrag-390-lokales-textmodell).

### 1.2 Startlogik (Router) — präzise Bedingung „eingerichtet"

Wird bei jedem `onResume` der `MainActivity` ausgewertet (Systemdialoge ändern Status außerhalb der App):

```
providerNeedsKey  = Prefs.sttProvider != "custom"
recognitionReady  = (Prefs.engine == "online"
                        && Prefs.apiBaseUrl.isValidHttpUrl()
                        && (!providerNeedsKey || Prefs.apiKey.isNotBlank()))
                 || (Prefs.engine == "offline"
                        && ModelStore.isInstalled(Prefs.offlineModel))      // Datei ohne .part, Größe == Katalog
micGranted        = checkSelfPermission(RECORD_AUDIO) == GRANTED
overlayOk         = Settings.canDrawOverlays(ctx)
                 || (Prefs.overlaySkipped && imeEnabled())                 // bewusster „nur Tastatur"-Pfad
isSetUp           = recognitionReady && micGranted && overlayOk
```

- `Prefs.engine` Default `""` (nicht gewählt) → `recognitionReady = false`.
- Bedienungshilfe, Benachrichtigungen (API ≥ 33) und Tastatur sind **empfohlen/optional**, blockieren nicht (Clipboard-Fallback existiert; Notification hat nur „Beenden", das Home kann das auch).
- `isSetUp == false` → **W** öffnet auf dem **ersten nicht erledigten Schritt** (Reihenfolge §2.2); W1 Willkommen nur, wenn `Prefs.welcomeSeen == false`.
- `isSetUp == true` → **H**. H prüft zusätzlich weiche Punkte (Bedienungshilfe aus, Benachrichtigung verweigert, Offline gewählt aber Modell gelöscht) und zeigt sie als Banner/Ampel — nie als Rauswurf in den Assistenten.
- Sonderfall: Home offen, Nutzer entzieht später Mikrofon oder Overlay → Home bleibt, Hero-Button `enabled=false` mit Hinweis-Chip, der in den passenden Schritt springt.

```
Launcher / Notification-Tap (route=home) / IME-Zahnrad (route=settings) / Share-Fehler (route=setup)
        │
        ▼
   [R] isSetUp?
        ├── nein ──► [W] erster offener Schritt ──…──► [W9 Fertig] ──► [H]   (W vom Back-Stack entfernt)
        │              Zurück: Schritt zurück; auf erstem sichtbaren Schritt = App verlassen
        │              (W aus H/E geöffnet: Zurück = dorthin; Kopfzeile zeigt `close`)
        └── ja ────► [H] ──⚙──► [E] ──► E1 | E2 | E3 | E4 | E5 | E6
                     [H] ──?──► [E5]
                     [H] Status-Zeile ──► E1 / E2 / E3 / E4
                     [H] Hinweis-Chip / Banner ──► [W] auf genau dem Schritt
Teilen-Menü (ACTION_SEND / SEND_MULTIPLE audio/*) ──► [S]
                     [S] recognitionReady == false ──► Button „Einrichtung öffnen" ──► MainActivity(route=setup)
```

Deep-Link-Extras der `MainActivity`: `route` ∈ {`home`,`settings`,`setup`} und optional `step` ∈ {1..7}. Kein Screen ohne Ausweg: jeder Fehlerzustand besitzt eine Aktion (Erneut / Einrichten / Systemeinstellung öffnen / Schließen).

### 1.3 Globale Layout-Regeln

- `Scaffold(containerColor = background)`, Inhalt in `LazyColumn`/`Column(verticalScroll)`; horizontales Padding **20 dp**, Abstand zwischen Karten **16 dp**, Karten-Innenabstand **20 dp**, Abschnittsabstand **24 dp**, unten 24 dp + Navigations-Inset. Raster 4 dp.
- Karten: `ElevatedCard(shape = RoundedCornerShape(20.dp), colors = surfaceContainer, elevation 0)`; `OutlinedCard` mit `outlineVariant` 1 dp für Info/Leerzustände.
- Buttons: Primär `Button` 56 dp hoch (Hero 64 dp), volle Breite, voll rund; `FilledTonalButton` für Sekundär; `TextButton` für Tertiär. Alle interaktiven Elemente ≥ 48 × 48 dp; `ListItem` min 56 dp (mit Supporting 72 dp).
- Speichern: Einstellungen schreiben sofort (`onValueChange` bzw. Fokusverlust bei Textfeldern) in `Prefs` — kein „Speichern"-Button. Textfelder zusätzlich bei `onPause`.
- Fehler in Einstellungen immer feldbezogen (`isError` + `supportingText`) oder als Inline-Chip; Dialoge nur für destruktive Aktionen (D1) und Netz-Entscheidungen (D2).
- Snackbar (nie Toast) in allen Compose-Screens; Overlay/IME behalten Toast (kein Host).

---

## 2. Screens im Detail

Notation: Reihenfolge von oben nach unten; Texte sind die finalen Strings (Keys in §6); Abstände in dp.

### 2.1 H — Home

```
Scaffold
├─ TopAppBar (klein, 64 dp, containerColor background)
│    title  "WhisperLoom"                              titleLarge · onSurface
│    actions: IconButton ic_help      cd home_cd_help      → E5
│             IconButton ic_settings  cd home_cd_settings  → E
├─ [Padding 20 / Abstand 16]
├─ HERO-KARTE  ElevatedCard(surfaceContainer, radius 24, padding 20)          ← erstes Element, Hauptaktion
│    Row(gap 16, vertical center)
│    ├─ Box 56 dp Kreis:  AUS → primaryContainer, Icon ic_mic 28 dp onPrimaryContainer
│    │                    AN  → recordingContainer, 2 dp Ring recording, Icon ic_mic 28 dp recordingText,
│    │                          Puls-Ring (§5 Motion) hinter dem Kreis
│    └─ Column
│         Text titleLarge   home_hero_title "Schwebender Mikro-Knopf" (beide Zustände gleich)
│         Text bodyMedium onSurfaceVariant
│              AUS → home_hero_sub_off  "Aus — startet den Knopf über allen Apps"
│              AN  → home_hero_sub_on   "Läuft — antippen zum Diktieren, ziehen zum Verschieben"
│    Spacer 16
│    HAUPTBUTTON (volle Breite, 64 dp, shape voll rund, labelLarge 16 sp, Leading-Icon 24 dp)
│      AUS      → Button(primary/onPrimary)                    ic_play_arrow  home_hero_btn_start "Mikro-Knopf starten"
│      AN       → FilledTonalButton(container recordingContainer, content recordingText)  ic_stop  home_hero_btn_stop "Mikro-Knopf beenden"
│      PENDING  → wie zuvor, enabled=false, Icon ersetzt durch CircularProgressIndicator 20 dp (max. 500 ms, danach Status neu lesen)
│      BLOCKED  → Button enabled=false; darunter (8 dp) AssistChip(leading ic_warning, warningContainer/onWarningContainer, klickbar)
│                 Text: home_blocked_mic     "Mikrofon fehlt — beheben"            → W Schritt 3
│                       home_blocked_overlay "Über anderen Apps anzeigen fehlt — beheben" → W Schritt 4
│                 Chip ist Live-Region (Polite).
├─ READINESS-BANNER (nur wenn ≥ 1 weicher Punkt offen)  Card(warningContainer, radius 20, padding 16)
│    Row: Icon ic_warning 24 onWarningContainer · Column(weight 1)
│         Text titleSmall onWarningContainer   home_banner_title  "Noch nicht optimal"
│         Text bodyMedium onWarningContainer   eine der Zeilen (Priorität in dieser Reihenfolge, nur die erste):
│             home_banner_a11y   "Ohne Bedienungshilfe landet der Text nur in der Zwischenablage."
│             home_banner_model  "Offline gewählt, aber kein Modell geladen."
│             home_banner_notif  "Ohne Benachrichtigung kannst du den Knopf nur hier beenden."
│         FilledTonalButton (rechtsbündig, 40 dp)  home_banner_fix "Beheben"  → W Schritt 5 / E4 / W Schritt 6
├─ STATUS-KARTE  OutlinedCard(radius 20)
│    Text titleSmall onSurfaceVariant (padding 20/12)  home_status_title "Status"
│    ListItem ×4–5 (leading Status-Icon 24 dp: ic_check_circle success | ic_warning warning | ic_error error; trailing ic_chevron_right; ganze Zeile klickbar)
│    ├─ home_row_recognition "Erkennung"
│    │     Online:  "Online · {Anbieter} · {Modell-Label}"      Offline: "Offline · {Modell-Label} ({Größe})"
│    │     Icon: success | error wenn Offline ohne Modell                                             → E1
│    ├─ home_row_refine "Textverbesserung"
│    │     "Aus" | "{Stufe} · {LLM-Modell-Label}"   Icon: neutral ic_auto_fix_high onSurfaceVariant   → E2
│    ├─ home_row_permissions "Berechtigungen"
│    │     "Mikrofon ✓ · Über Apps ✓ · Bedienungshilfe ✓"  bzw. "… Bedienungshilfe ✗ (Zwischenablage)"
│    │     Icon: success wenn alle drei, warning wenn Bedienungshilfe fehlt, error wenn Pflicht fehlt   → E3
│    ├─ home_row_keyboard "Diktat-Tastatur"
│    │     "Aktiv" | "Aktiviert, nicht ausgewählt" | "Nicht aktiviert (optional)"   Icon: success | neutral ic_keyboard → E3
│    └─ home_row_models "Offline-Modelle"   (nur wenn ≥ 1 Modell installiert ODER engine == offline)
│          "{n} geladen · {MB} MB belegt" | "Keins geladen"                                           → E4
├─ INFO-KARTE  OutlinedCard  Row: Icon ic_voicemail 24 tertiary · Text bodyMedium home_share_hint
│    "Sprachnachrichten abtippen: in WhatsApp lange drücken → Teilen → WhisperLoom."  · TextButton common_more "Mehr" → E5 Abschnitt 1
└─ FOOTER  Text bodySmall outline, zentriert: home_version "WhisperLoom %1$s"  ·  TextButton(bodySmall) home_rerun_setup "Einrichtung erneut öffnen" → W Schritt 1 (Zurück = Home)
```

Zustände H: kein Lade-/Leerzustand (alles synchron aus Prefs/System; Service-Status via `FloatingMicService.isRunning`). PENDING max. 500 ms nach Tipp (bestehendes `postDelayed(500)`-Verhalten). Fehler: Service-Start scheitert (Overlay entzogen) → Snackbar `home_snack_overlay_lost` mit Aktion `home_snack_fix` → W Schritt 4.

Semantik: Hero-Button `contentDescription` = Label, `stateDescription` = home_state_running / home_state_stopped. Status-Zeilen `semantics(mergeDescendants = true)`, Status-Text als `stateDescription`; Chevron `contentDescription = null`.

### 2.2 W — Einrichtungs-Assistent

**Rahmen auf jeder Seite:**

```
Scaffold
├─ TopAppBar (klein): navigationIcon ic_arrow_back (Schritt zurück; auf W1 bzw. erstem sichtbaren Schritt: ic_close = App/Home verlassen) cd cd_back / cd_close
│    title titleMedium  setup_title "Einrichtung"
│    action IconButton ic_checklist cd setup_cd_overview → W-Ü   (nicht auf W1/W9)
├─ Fortschrittszeile (nicht auf W1/W9): LinearProgressIndicator(progress = { done/total }, 6 dp, strokeCap Round, primary auf surfaceContainerHighest), Padding 20/8
│    Text labelMedium onSurfaceVariant  setup_progress "Schritt %1$d von %2$d"   (total = 7 auf API ≥ 33, sonst 6)
├─ Inhalt Column(padding 24 horizontal, 16 top, gap 16), scrollbar
│    ├─ Box 72 dp Kreis primaryContainer  └─ Icon 36 dp onPrimaryContainer (Schritt-Icon)
│    ├─ Text headlineSmall onSurface        Schritt-Titel
│    ├─ Text bodyLarge onSurfaceVariant     Erklärung (2–3 Sätze)
│    ├─ Status-Chip AssistChip(enabled=false-Optik, Leading-Icon 18 dp):
│    │      setup_chip_done     "Erledigt"    ic_check_circle · successContainer/onSuccessContainer
│    │      setup_chip_open     "Fehlt noch"  ic_warning      · warningContainer/onWarningContainer
│    │      setup_chip_optional "Optional"    ic_info         · secondaryContainer/onSecondaryContainer
│    │      setup_chip_skipped  "Übersprungen" ic_remove_circle_outline · surfaceContainerHigh/onSurfaceVariant
│    └─ Schritt-spezifischer Inhalt (unten)
└─ Bottom-Bar  Surface(surfaceContainer, oben 1 dp outlineVariant, padding 20/16 + Nav-Inset)
     Row: TextButton setup_back "Zurück" (links; unsichtbar auf W1)  ·  Spacer  ·  [TextButton setup_skip "Überspringen" nur optionale Schritte]  ·  Button 56 dp (Hauptaktion)
     Hauptaktion: solange Schritt offen = schrittspezifischer Button; erledigt = Button setup_next "Weiter" (trailing ic_arrow_forward).
     Laufende Aktion (Download/Prüfung): Button enabled=false, Leading CircularProgressIndicator 18 dp, Text setup_working "Bitte warten …"
```

Rückkehr aus Systemdialogen/-einstellungen: `onResume` → Status aller Schritte neu prüfen; erledigter Schritt: Chip morpht zu „Erledigt" (§5 Motion), Hauptaktion wird „Weiter". Fehler → Snackbar mit Aktion `common_retry` „Erneut"; Schritt bleibt stehen. Kein Schritt ohne Weg vor (Überspringen/Alternative) oder zurück.

**W-Ü Schritt-Übersicht (`ModalBottomSheet`):** Titel titleLarge `setup_overview_title` „Alle Schritte"; je Schritt `ListItem`: Leading Status-Icon (ic_check_circle success / ic_radio_button_unchecked outline / ic_remove_circle_outline onSurfaceVariant), Headline Schrittname, Supporting Kurzstatus (z. B. „OpenAI · GPT Transcribe", „fehlt", „übersprungen"), Trailing ic_chevron_right; Tippen springt hin. Unten TextButton `common_close` „Schließen".

**W1 Willkommen** (nur `welcomeSeen == false`; kein Fortschritt, kein Chip):
- Hero: App-Icon-Motiv (Vordergrund-Vektor aus §4.1) 96 dp in primaryContainer-Kreis 120 dp.
- headlineMedium `welcome_title` „Diktiere in jede App."
- bodyLarge `welcome_body` „WhisperLoom nimmt auf, erkennt den Text über deinen eigenen Zugang oder ein Offline-Modell und tippt ihn ins aktuelle Feld. In ein paar Schritten ist alles bereit."
- Drei rahmenlose `ListItem` (Icon 24 primary + bodyMedium): `welcome_point_1` „Online oder offline — du entscheidest" (ic_cloud) · `welcome_point_2` „Dein Key bleibt auf dem Gerät" (ic_lock) · `welcome_point_3` „Dauert etwa zwei Minuten" (ic_schedule).
- Bottom: Button `welcome_start` „Los geht's" → setzt `welcomeSeen = true`, → Schritt 1.

**Schritt 1 — Erkennungsweg** (Icon ic_graphic_eq; Pflicht):
- Titel `setup_s1_title` „Wie soll WhisperLoom Sprache erkennen?"; Text `setup_s1_body` „Du kannst später jederzeit wechseln."
- Zwei auswählbare `OutlinedCard` untereinander (Radio-Semantik `selectableGroup`, Rahmen 2 dp primary bei Auswahl sonst 1 dp outlineVariant, Padding 20, Höhe wrap ≥ 96):
  - **Online** — Icon ic_cloud 28 primary · titleMedium `setup_s1_online` „Online-Dienst" · bodyMedium onSurfaceVariant `setup_s1_online_body` „Beste Qualität, schnell. Audio wird an den gewählten Anbieter gesendet. Braucht einen API-Key (bei Groq kostenlos)." · labelMedium primary `setup_s1_recommended` „Empfohlen".
  - **Offline** — Icon ic_offline_bolt 28 tertiary · `setup_s1_offline` „Offline auf dem Gerät" · `setup_s1_offline_body` „Alles bleibt auf dem Gerät. Modell einmalig laden (32–574 MB), Erkennung dauert einige Sekunden." · Wenn Gerät ungeeignet (`/proc/cpuinfo` ohne `fphp`+`asimddp` oder RAM < 3 GB, Quelle `whisper-cpp.md §3`): Karte `enabled=false`, Chip warning `setup_s1_offline_unavailable` „Auf diesem Gerät nicht verfügbar".
- Auswahl schreibt `Prefs.engine`. Hauptaktion: `setup_next` „Weiter" (enabled sobald gewählt).

**Schritt 2a — Zugang zum Dienst** (bei Online; Icon ic_key; Pflicht):
- Titel `setup_s2a_title` „Zugang zum Dienst"; Text `setup_s2a_body` „Wähle den Anbieter und füge deinen API-Key ein. Der Key wird nur auf diesem Gerät gespeichert."
- `ExposedDropdownMenuBox` Label `rec_provider` „Anbieter": OpenAI · Groq (kostenlos) · Mistral · Together AI · DeepInfra · OpenRouter · Eigener Server (Reihenfolge fest; Voreinstellung OpenAI). Auswahl setzt `sttProvider`, `apiBaseUrl` (Preset) und `apiModel` (erstes Modell der Liste, §8.2). Unter dem Feld bodySmall onSurfaceVariant: Base-URL des Presets (readonly).
- Nur bei „Eigener Server": `OutlinedTextField` `rec_base_url` „Base-URL" (`KeyboardType.Uri`, Placeholder `https://server:8000/v1`), supportingText `rec_base_url_hint` „Muss auf /v1 enden. http:// nur im eigenen Netz (LAN/VPN)."; Validierung `ServerUrlCheck.problem()` → `isError` + Meldung (`err_url_invalid`, `err_url_scheme`, `err_url_https_required`, `err_url_cleartext_public`, `err_url_v1`).
- `OutlinedTextField` `rec_api_key` „API-Key": `PasswordVisualTransformation`, `singleLine`, `imeAction Done`; Trailing-Icons: ic_visibility/ic_visibility_off (cd `cd_key_show`/`cd_key_hide`) und ic_content_paste (cd `cd_paste`, fügt Zwischenablage ein, supportingText kurz `rec_key_pasted` „Eingefügt"). supportingText Standard `rec_key_local` „Wird nur auf diesem Gerät gespeichert." Bei „Eigener Server": Label `rec_api_key_optional` „API-Key (optional)".
- `ExposedDropdownMenuBox` `rec_model` „Modell": Preset-Modelle des Anbieters (Labels aus §8.2) + letzter Eintrag `rec_model_custom` „Eigenes Modell…" → B2.
- TextButton mit Leading ic_help `rec_key_where` „Wo bekomme ich einen Key?" → B1.
- FilledTonalButton Leading ic_verified `rec_test` „Zugang prüfen": sendet 1 s Stille-WAV an `/audio/transcriptions` (Provider-Flags §8.2 beachten). Ergebnis-Chip inline (AnimatedVisibility): success `rec_test_ok` „Verbunden · %1$s s" / error `rec_test_fail` mit Grund aus `err_401` · `err_429` · `err_net` · `err_timeout` · `err_server` · `err_unknown`. Prüfung ist optional.
- bodySmall mit Leading ic_privacy_tip 16 onSurfaceVariant: `rec_privacy_online` „Audio wird zur Erkennung an %1$s gesendet."
- Chip: „Fehlt noch" → „Erledigt", sobald `recognitionReady`. Hauptaktion: `setup_next`.

**Schritt 2b — Offline-Modell laden** (bei Offline; Icon ic_download; Pflicht):
- Titel `setup_s2b_title` „Offline-Modell laden"; Text `setup_s2b_body` „Wähle ein Modell. Empfehlung: Small — gute Qualität für Deutsch bei 190 MB."
- Modell-Liste exakt wie E4 (§2.7 Zeilenaufbau), gleiche Komponente `ModelRow`.
- Chip „Erledigt", sobald das gewählte Modell installiert ist. Hauptaktion: `setup_next`.

**Schritt 3 — Mikrofon** (ic_mic; Pflicht, kein Überspringen):
- Titel `setup_s3_title` „Mikrofon erlauben"; Text `setup_s3_body` „Ohne Mikrofon kein Diktat. Android fragt dich gleich — bitte „Bei Nutzung der App" wählen."
- Hauptaktion: `setup_s3_btn` „Mikrofon erlauben" → Runtime-Dialog `RECORD_AUDIO`.
- Dauerhaft verweigert (`shouldShowRequestPermissionRationale == false` nach mind. einer Ablehnung): Text wird `setup_s3_denied` „Du hast das Mikrofon abgelehnt. Bitte in den App-Einstellungen erlauben.", Hauptaktion `setup_open_app_settings` „App-Einstellungen öffnen" (`ACTION_APPLICATION_DETAILS_SETTINGS`).

**Schritt 4 — Über anderen Apps anzeigen** (ic_layers; Pflicht mit Alternative):
- Titel `setup_s4_title` „Über anderen Apps anzeigen"; Text `setup_s4_body` „Der schwebende Mikro-Knopf liegt über anderen Apps. Dafür braucht Android deine Erlaubnis — du landest gleich in den Systemeinstellungen: dort „WhisperLoom" einschalten und zurück."
- Aufklappbare `OutlinedCard` (TextButton `setup_more_info` „Was passiert dabei?" → AnimatedVisibility) mit 3 nummerierten Zeilen `setup_s4_step_1..3` („Systemeinstellung öffnet sich", „Schalter „Über anderen Apps anzeigen" einschalten", „Zurück-Taste — WhisperLoom prüft automatisch").
- Hauptaktion: `setup_s4_btn` „Einstellung öffnen" → `ACTION_MANAGE_OVERLAY_PERMISSION` mit `package:`-URI. Rückkehr: `onResume` prüft `canDrawOverlays()`.
- Alternative: TextButton `setup_s4_keyboard_only` „Nur Tastatur nutzen" → `overlaySkipped = true`, Chip „Übersprungen", Schritt 7 (Tastatur) wird Pflicht (Chip „Fehlt noch", kein Überspringen dort). Hinweis bodySmall `setup_s4_keyboard_only_hint` „Ohne diesen Schritt funktioniert nur die Tastatur-Variante."

**Schritt 5 — Bedienungshilfe** (ic_accessibility_new; empfohlen):
- Titel `setup_s5_title` „Text automatisch einfügen"; Text `a11y_description` (bestehend).
- Info-Karte secondaryContainer/onSecondaryContainer, Icon ic_info: `setup_s5_fallback` „Ohne diesen Schritt landet der Text in der Zwischenablage — du fügst ihn dann selbst ein."
- Aufklappbar „Was passiert dabei?": `setup_s5_step_1..3` („Bedienungshilfe-Einstellungen öffnen sich", „Installierte Apps → WhisperLoom → Ein", „Bei „Eingeschränkte Einstellung": App-Info → ⋮ → Eingeschränkte Einstellungen zulassen, dann erneut"). Der dritte Punkt betrifft Sideload-Installationen ab Android 13 — im Gerätetest prüfen.
- Hauptaktion: `setup_s5_btn` „Bedienungshilfe aktivieren" → `ACTION_ACCESSIBILITY_SETTINGS`; Rückkehr prüft `TextInserterAccessibilityService.isRunning()`. TextButton `setup_skip`.

**Schritt 6 — Benachrichtigungen** (nur API ≥ 33; ic_notifications; empfohlen):
- Titel `setup_s6_title` „Beenden per Benachrichtigung"; Text `setup_s6_body` „Solange der Knopf läuft, zeigt Android eine stille Benachrichtigung mit „Beenden". Ohne Erlaubnis ist sie unsichtbar — beenden kannst du den Knopf dann in der App."
- Hauptaktion: `setup_s6_btn` „Benachrichtigungen erlauben" → `POST_NOTIFICATIONS`; dauerhaft verweigert → `setup_open_app_settings`. TextButton `setup_skip`.

**Schritt 7 — Diktat-Tastatur** (ic_keyboard; optional, Pflicht wenn `overlaySkipped`):
- Titel `setup_s7_title` „Diktat-Tastatur"; Text `setup_s7_body` „Alternative zum Knopf: die WhisperLoom-Tastatur mit Halten-zum-Sprechen. Zwei Schritte: aktivieren, dann auswählen."
- Zwei `ListItem` mit Leading Status-Icon + Trailing FilledTonalButton: `setup_s7_enable` „1 · Tastatur aktivieren" → `setup_s7_enable_btn` „Aktivieren" (`ACTION_INPUT_METHOD_SETTINGS`); `setup_s7_select` „2 · Tastatur auswählen" → `setup_s7_select_btn` „Auswählen" (`InputMethodManager.showInputMethodPicker()`), `enabled` erst wenn 1 erledigt.
- `OutlinedTextField` `setup_try_hint` (bestehend „Zum Diktieren hierher tippen …"), `minLines 2`.
- TextButton `setup_skip` (entfällt bei `overlaySkipped`). Erledigt = IME aktiviert (Auswahl ist nicht prüfbar-pflichtig).

**W9 Fertig** (kein Fortschritt/Chip):
- Hero: 96 dp Kreis successContainer, Icon ic_check 48 onSuccessContainer (Spring-Einblendung §5).
- headlineMedium `setup_done_title` „Bereit zum Diktieren".
- `ElevatedCard` `setup_done_summary` „Deine Einrichtung": `ListItem`-Zeilen mit Status-Icon: Erkennung („Online · Groq · Whisper Large v3 Turbo" / „Offline · Small"), Mikrofon, Über anderen Apps, Bedienungshilfe (ggf. `setup_done_a11y_skipped` „übersprungen — Zwischenablage"), Benachrichtigungen, Tastatur. Übersprungene Zeilen sind antippbar → Schritt.
- Kurzanleitung 3 `ListItem` (nummerierte 24-dp-Kreise primaryContainer): `help_dictate_1` „Knopf antippen = Aufnahme", `help_dictate_2` „Nochmal antippen = fertig & einfügen", `help_dictate_3` „Auf ✕ ziehen = verwerfen".
- Bottom: Button `setup_done_start` „Knopf starten & los" (startet `FloatingMicService`, → H; bei `overlaySkipped`: Text `setup_done_home` „Zum Start"). W wird vom Back-Stack entfernt.

### 2.3 E — Einstellungen (Hub)

> **3.7.1:** vier Gruppen mit Überschrift, dazu Widgets (E8) und Erweitert (E7) — siehe [§6.15](#615-nachtrag-371-pro-widgets).

```
Scaffold(topBar = LargeTopAppBar(title settings_title "Einstellungen", navigationIcon ic_arrow_back, scrollBehavior exitUntilCollapsed))
LazyColumn — ListItem je Gruppe (Leading: Icon 24 in 40-dp-Kreis surfaceContainerHigh · Headline titleMedium · Supporting bodyMedium = aktueller Wert · Trailing ic_chevron_right), getrennt durch HorizontalDivider(outlineVariant, inset 76 dp)
├─ ic_graphic_eq         settings_group_recognition "Erkennung"        "Online · {Anbieter} · {Modell}" | "Offline · {Modell}"   → E1
├─ ic_auto_fix_high      settings_group_text        "Text"             "{Stufe} · Füllwörter · Groß-Schreibung" (nur aktive Regeln)  → E2
├─ ic_touch_app          settings_group_button      "Knopf & Tastatur" "Knopf läuft · Tastatur aktiv" | "Knopf aus · Tastatur nicht aktiviert" → E3
├─ ic_download_for_offline settings_group_models    "Offline-Modelle"  "{n} geladen · {MB} MB belegt" | settings_models_none "Keins geladen" → E4
├─ ic_help               settings_group_help        "Anleitung & Hilfe" settings_help_sub "Anleitung, API-Keys, Datenschutz" → E5
└─ ic_info               settings_group_about       "Über WhisperLoom"  "Version {v}" → E6 (Sheet: Version, Lizenzen whisper.cpp MIT/Compose Apache 2.0, Link GitHub-Repo, Button common_close)
```

Keine Switches auf Hub-Ebene. Kein Lade-/Leerzustand.

### 2.4 E1 — Erkennung

```
LargeTopAppBar rec_title "Erkennung"
Column(padding 20, gap 16)
├─ SingleChoiceSegmentedButtonRow (volle Breite, 48 dp): [ic_cloud rec_engine_online "Online-Dienst"] [ic_offline_bolt rec_engine_offline "Offline-Modell"] → Prefs.engine
│    Wechsel auf Offline ohne installiertes Modell: darunter OutlinedCard(warningContainer-Rahmen): Icon ic_warning · rec_no_model "Kein Modell geladen" · FilledTonalButton rec_load_model "Modell laden" → E4
├─ [ONLINE] ElevatedCard rec_card_transcription "Transkription"  (Inhalt = identisch Schritt 2a: Anbieter-Dropdown · Base-URL-Zeile/-Feld · API-Key · Modell-Dropdown · „Wo bekomme ich einen Key?" · „Zugang prüfen" + Chip)
│    Abgekündigte Modelle tragen im Label das Suffix aus §8.2 („Auslauf 02/2027").
├─ [OFFLINE] ElevatedCard rec_card_offline "Offline-Modell": ListItem Headline "{Modell-Label}" Supporting "{MB} MB · {Qualitäts-Hinweis}" Trailing TextButton common_change "Ändern" → E4; bodySmall rec_offline_first_use "Erste Nutzung lädt das Modell in den Speicher (2–5 s)."
├─ ElevatedCard rec_card_language "Sprache & Kontext"
│    ExposedDropdownMenuBox rec_language "Sprache": Prefs.LANGUAGES (Automatisch erkennen · Deutsch · Englisch · Spanisch · Französisch · Italienisch)
│    [CTR-273: zusätzlich „Deutsch + Englisch" (`de+en`) nach Englisch; darunter bodySmall onSurfaceVariant rec_language_de_en_info bzw. offline rec_language_de_en_offline, nur wenn gewählt.]
│    OutlinedTextField pref_api_prompt_hint (bestehend), minLines 2, capitalization Sentences; supportingText pref_api_prompt_info (bestehend)
│    Bei Anbieter Mistral/OpenRouter (sttSendsPrompt=false): Label rec_context_words "Kontext-Wörter (kommagetrennt)", supportingText rec_context_words_info "Wird als Wortliste (context_bias) mitgeschickt."
│    [Stand 3.0.0: context_bias ist NICHT umgesetzt (Mistral-Doku: nur Englisch belastbar, OpenRouter kennt es nicht) — supportingText rec_context_unsupported "Dieser Anbieter nimmt keinen Kontext entgegen — …", Label bleibt pref_api_prompt_hint.]
│    [Stand 3.5.0: Das Textfeld ist ersetzt durch ListItem vocab_title "Vokabular" (Supporting vocab_count bzw. vocab_none, · vocab_row_file "Datei: %1$s") + FilledTonalButton vocab_open "Bearbeiten" → VocabularySheet (LoomSheet): Feld vocab_add_hint (Komma trennt), Liste der eigenen Begriffe mit ✕, Abschnitt vocab_file (Datei verknüpfen/Neu lesen/Andere Datei/Lösen, SAF mit persistenter Leseberechtigung, bei jedem Diktat neu gelesen), Zeile vocab_usage/vocab_usage_truncated. Speicherung weiter in apiPrompt (ein Eintrag pro Zeile) + vocab_file_uri/vocab_file_name. rec_context_unsupported lautet jetzt „Dieser Anbieter nimmt kein Vokabular entgegen — …".]
│    [CTR-273: context_bias ist für Mistral umgesetzt (`Provider.sttBiasField`); Hinweis rec_context_bias statt rec_context_unsupported. OpenRouter bleibt bei rec_context_unsupported.]
└─ Datenschutz-Zeile bodySmall onSurfaceVariant, Leading ic_privacy_tip 16: rec_privacy_online "Audio wird zur Erkennung an %1$s gesendet." | rec_privacy_offline "Alles bleibt auf dem Gerät."
```

Fehler nur feldbezogen (`isError`) oder als Test-Chip. Leerzustand nur „Offline ohne Modell" (Karte oben).

### 2.5 E2 — Text

```
LargeTopAppBar text_title "Text"
Column(padding 20, gap 16)
├─ ElevatedCard text_card_refine "Textverbesserung (KI)"  — Leading-Icon der Karte ic_auto_fix_high tertiary
│    Column(selectableGroup) — 4 ListItem mit RadioButton (Trailing) und Supporting:
│      level_off        "Aus"            text_level_off_sub       "Nur die Regeln unten, keine zweite Anfrage."
│      level_smooth     "Glätten"        text_level_smooth_sub    "Zeichensetzung, Groß-/Kleinschreibung, Absätze. Inhalt unverändert."
│      level_beautify   "Verschönern"    text_level_beautify_sub  "Formuliert flüssiger und klarer, behält Inhalt, Ton und deine Wörter."
│      level_summarize  "Zusammenfassen" text_level_summarize_sub "Kürzt auf das Wesentliche. Namen, Zahlen und Termine bleiben genau."
│    → Prefs.refineLevel (off|smooth|beautify|summarize). Migration: llmPolish==true → smooth.
│    bodySmall onSurfaceVariant  text_level_cost "Zweite Anfrage · ca. 1–2 s länger · geringe Zusatzkosten"
│    [Stand 3.8.1] ListItem + Switch pref_polish_readable "Lesbarer glätten" Supporting pref_polish_readable_info; Pref polish_readable (Default aus); enabled = Diktat- oder Share-Stufe „Glätten", sonst Supporting text_readable_needs_polish „Wirkt mit der Stufe „Glätten"." Gespeichert bleibt „Glätten"; an das Modell geht die interne Stufe READABLE (Prefs.effective).
│    ListItem + Switch  pref_smart_fillers (bestehend "Füllwörter intelligent entfernen") Supporting pref_smart_fillers_info (bestehend); enabled = level != off, sonst Supporting text_smart_needs_level "Braucht eine Stufe über „Aus"."
│    [Stand 3.5.0] ListItem + Switch pref_refine_paragraphs "Automatische Absätze" Supporting pref_refine_paragraphs_info; Pref refine_paragraphs (Default an); enabled wie pref_smart_fillers.
├─ ElevatedCard text_card_access "Zugang für die Textverbesserung"
│    ListItem + Switch text_own_access "Eigenen Zugang verwenden" → Prefs.llmUseOwn (Default AUS)
│      AUS: Supporting text_own_access_off "Nutzt Anbieter und Key der Erkennung (%1$s)."
│      AN : Supporting text_own_access_on  "Eigener Anbieter, Key und Modell."
│    AnimatedVisibility(AN): ExposedDropdownMenuBox text_llm_provider "Anbieter" (OpenAI · Groq · Mistral · OpenRouter · Anthropic · Google Gemini · DeepSeek · Eigener Server) · Base-URL (nur Eigener Server) · API-Key (Passwort, Auge, Einfügen) · Hinweis-Chip warning bei Gemini text_gemini_warning "Free-Tier: Google darf Inhalte zum Training nutzen." · bei DeepSeek text_deepseek_warning "Server in China — Datenschutz beachten."
│    [Stand 3.5.0] Anbieter zusätzlich „Ollama (lokal / Homeserver)" (Feld text_ollama_url „Server-Adresse", Key optional, InfoCard text_ollama_local_note) und „Ollama Cloud" (https://ollama.com, Key, InfoCard text_ollama_cloud_note), beide vor „Eigener Server". Bei Ollama: Modell-Auswahl aus Katalog + /api/tags (automatisch geladen, sobald verbunden) mit „Eigenes Modell …", TextButton text_ollama_load_models. „Eigenen Zugang verwenden" an leert URL/Key/Modell.
│    ExposedDropdownMenuBox text_llm_model "Modell": LLM-Modelle des wirksamen Anbieters (§8.2) + text_model_custom "Eigenes Modell…" → B2.
│      Wirksamer Anbieter ohne LLM-Modelle (Together, DeepInfra, Eigener Server): nur Freitextfeld text_llm_model mit Placeholder "z. B. qwen3:8b".
│      engine == offline und Switch AUS: Karte zeigt statt Modell-Dropdown OutlinedCard warning: text_needs_online "Textverbesserung braucht einen Online-Zugang." + FilledTonalButton text_add_access "Eigenen Zugang eintragen" (schaltet Switch AN).
│    FilledTonalButton ic_verified text_test "Zugang prüfen" (Chat-Completion „Antworte mit OK") + Ergebnis-Chip wie E1.
└─ ElevatedCard text_card_rules "Regeln ohne KI"  (immer aktiv, lokal)
     ListItem + Switch pref_remove_fillers (bestehend "Füllwörter entfernen (ähm, äh …)") Supporting text_fillers_sub "Feste Wortliste je Sprache" · zweite Zeile TextButton text_fillers_edit "Liste bearbeiten" → B3 (enabled = Switch AN)
     ListItem + Switch pref_auto_cap (bestehend)
     ListItem + Switch pref_trailing_space (bestehend)
     bodySmall (nur wenn smartFillers aktiv): text_fillers_paused "Die Wortliste pausiert, solange die KI über Füllwörter entscheidet."
```

**B3 Füllwörter bearbeiten (`ModalBottomSheet`):** Titel titleLarge `fillers_title` „Füllwörter"; `SingleChoiceSegmentedButtonRow` Sprachen (Deutsch · Englisch · Spanisch · Französisch · Italienisch; vorausgewählt = Prefs.language, bei „auto" Deutsch); Abschnitt labelLarge `fillers_builtin` „Eingebaut": `FlowRow` aus `FilterChip` (Standardwörter aus `TextPolisher.FILLERS[lang]`, abwählbar → `Prefs.disabledFillers`); Abschnitt `fillers_custom` „Eigene Wörter": `FlowRow` aus `InputChip` (Trailing ic_close, cd `cd_remove_word`) + `OutlinedTextField` `fillers_add_hint` „Wort hinzufügen" mit Trailing IconButton ic_add (cd `cd_add_word`), `imeAction Done` fügt hinzu (→ `Prefs.customFillers`, klein geschrieben, ohne Duplikate); Leerzustand bodyMedium onSurfaceVariant `fillers_empty` „Noch keine eigenen Wörter"; bodySmall `fillers_hint` „Nur eindeutige Füllsilben — echte Wörter wie „halt" bleiben, sonst kaputte Sätze."; Row: TextButton `fillers_reset` „Standard wiederherstellen" · Button `common_done` „Fertig".

### 2.6 E3 — Knopf & Tastatur

```
LargeTopAppBar button_title "Knopf & Tastatur"
Column(padding 20, gap 16)
├─ ElevatedCard button_card_bubble "Schwebender Knopf"
│    ListItem Headline = home_state_running "Läuft" | home_state_stopped "Aus" Leading Status-Icon; Trailing Button 48 dp (home_hero_btn_start / home_hero_btn_stop, gleiche Logik wie H)
│    ListItem ic_restart_alt button_reset_pos "Position zurücksetzen" Supporting button_reset_pos_sub "Setzt den Knopf an die Startposition" → Prefs.floatX/Y = Default, Snackbar button_pos_reset_done "Position zurückgesetzt"
│    ListItem button_text_output "Textausgabe" Supporting button_text_output_a11y "Bedienungshilfe: fügt direkt ins Feld ein" | button_text_output_clip "Zwischenablage (Bedienungshilfe aus)"
├─ ElevatedCard button_card_permissions "Berechtigungen"  — je Zeile Leading Status-Icon, Headline, Trailing: erledigt = ic_check_circle success; offen = FilledTonalButton
│    perm_mic "Mikrofon"                       → Button perm_allow "Erlauben" (Runtime / App-Einstellungen wie Schritt 3)
│    perm_overlay "Über anderen Apps anzeigen" → Button perm_open "Öffnen" (Overlay-Intent)
│    perm_a11y "Bedienungshilfe"  Supporting perm_a11y_sub "Empfohlen — fügt Text direkt ein" → Button perm_open
│    perm_notif "Benachrichtigungen" (nur API ≥ 33) → Button perm_allow
├─ ElevatedCard button_card_keyboard "Diktier-Tastatur"
│    bodyMedium button_keyboard_intro "Alternative zum Knopf: WhisperLoom als Tastatur mit Halten-zum-Sprechen. Nützlich, wenn eine App kein Overlay erlaubt."
│    ListItem setup_s7_enable / setup_s7_select mit Status + Buttons (wie Schritt 7)
│    OutlinedTextField setup_try_hint minLines 3
└─ OutlinedCard button_card_howto "Kurzanleitung": 3 Zeilen help_dictate_1..3 + help_dictate_4 "Rot = Fehler, antippen = erneut"
```

### 2.7 E4 — Offline-Modelle

```
LargeTopAppBar models_title "Offline-Modelle"
Column(padding 20, gap 16)
├─ bodyMedium onSurfaceVariant  models_intro "Modelle werden einmalig von huggingface.co geladen und bleiben auf dem Gerät. Kein Modell ist in der App enthalten."
│  bodySmall models_storage "Belegt: %1$s · Frei: %2$s"
├─ SingleChoiceSegmentedButtonRow rec_engine_online | rec_engine_offline (gleicher Pref wie E1; Offline nur wählbar, wenn ≥ 1 Modell installiert, sonst Snackbar models_need_download "Zuerst ein Modell laden")
├─ MODELL-LISTE — je Modell ElevatedCard(padding 16) = ModelRow:
│    Row: RadioButton (Auswahl = Prefs.offlineModel; enabled nur wenn installiert) · Column(weight 1): titleMedium Label · bodyMedium onSurfaceVariant Details · Trailing je Zustand
│    Zustände Trailing:
│      NICHT GELADEN → FilledTonalButton ic_download models_load "Laden (%1$s)"           cd "{Label} herunterladen"
│      LÄDT          → IconButton ic_close cd models_cancel_cd "Download abbrechen"; unter der Row: LinearProgressIndicator(progress, 4 dp, primary) + labelSmall models_progress "%1$d %% · %2$s von %3$s · %4$s"  (Fortschritt unbekannt → indeterminate + models_progress_unknown "%1$s geladen")
│      GELADEN       → Icon ic_check_circle success 24 + IconButton ic_delete cd models_delete_cd "{Label} löschen" → D1
│      FEHLER        → Rahmen 1 dp error; labelSmall error models_failed "Fehlgeschlagen: %1$s" + FilledTonalButton common_retry "Erneut" (Range-Resume)
│      ZU GROSS      → Karte gedimmt (38 %), Chip warning models_too_big "Für dieses Gerät zu groß" (nur Large auf < 6 GB RAM)
│    Chip primaryContainer models_recommended "Empfohlen" bei Small.
│    Modelle (Reihenfolge fest; Details-Text = "{Größe} · {RAM} RAM · {Qualität}"):
│      tiny   models_tiny  "Tiny"            "32 MB · ~250 MB RAM · nur zum Ausprobieren"
│      base   models_base  "Base"            "60 MB · ~355 MB RAM · schnell, kurze Sätze"
│      small  models_small "Small"           "190 MB · ~430 MB RAM · gute Qualität für Deutsch"   ← Empfohlen, Default
│      large  models_large "Large v3 Turbo"  "574 MB · ~1 GB RAM · beste Qualität, langsam, ab 6 GB Gerätespeicher"
└─ LEERZUSTAND (nichts installiert, kein Download aktiv) über der Liste: Icon ic_download_for_offline 64 outline zentriert · bodyLarge models_empty_title "Noch kein Modell geladen" · bodyMedium onSurfaceVariant models_empty_body "Empfehlung: Small — gute Qualität für Deutsch bei 190 MB."
   Fußzeile bodySmall outline models_source "Quelle: huggingface.co/ggerganov/whisper.cpp"
```

Verhalten: Download läuft in einem Foreground-Service (`dataSync`) weiter, wenn der Screen verlassen wird; Notification zeigt Fortschritt; Abbruch löscht `.part`. Vor Start über gebührenpflichtiges Netz → **D2** (`AlertDialog`): Titel `models_metered_title` „Über mobile Daten laden?", Text `models_metered_body` „%1$s werden heruntergeladen. Im WLAN ist das kostenlos.", TextButton `common_cancel` „Abbrechen", Button `models_metered_ok` „Laden". Integrität: Größe + SHA-256 aus Katalog (`whisper-cpp.md §5`); Mismatch → FEHLER-Zeile mit `err_model_checksum` „Datei beschädigt — erneut laden".
**D1** (`AlertDialog`): Titel `models_delete_title` „%1$s löschen?", Text `models_delete_body` „%1$s werden frei. Für die Offline-Erkennung muss dann ein anderes Modell geladen werden."; ist es das aktive und einzige Modell: Zusatz `models_delete_active` „Dies ist das aktive Modell — Offline ist danach nicht einsatzbereit."; Buttons `common_cancel` · `common_delete` „Löschen" (Textfarbe error). Nach Löschen des einzigen Modells bleibt `engine=offline`; Home zeigt Banner `home_banner_model`.

Modell-Daten (Dateinamen, Bytes, SHA-256, URL-Schema `https://huggingface.co/ggerganov/whisper.cpp/resolve/main/<datei>`): `ggml-tiny-q5_1.bin` 32 152 673 · `ggml-base-q5_1.bin` 59 707 625 · `ggml-small-q5_1.bin` 190 085 487 · `ggml-large-v3-turbo-q5_0.bin` 574 041 195 — Hashes in `whisper-cpp.md §5`.

### 2.8 E5 — Hilfe & Anleitung

> **3.7.1:** acht Abschnitte mit Illustration, neu „Widgets & Pro Widgets“ — siehe [§6.15](#615-nachtrag-371-pro-widgets).

`LargeTopAppBar` `help_title` „Anleitung & Hilfe". `LazyColumn` mit aufklappbaren `ElevatedCard`-Abschnitten (Kopfzeile: Icon 24 primary · titleMedium · Trailing ic_expand_more, rotiert 180° bei offen; `AnimatedVisibility`); Abschnitt 1 initial offen; Deep-Link `section` öffnet einen bestimmten. Links als `ListItem` mit Trailing ic_open_in_new (cd `cd_open_link`), `ACTION_VIEW`; kein Browser (`ActivityNotFoundException`) → Snackbar `err_no_browser` „Kein Browser gefunden" mit Aktion `common_copy_link` „Link kopieren".

1. `help_s1_title` „So funktioniert's" (ic_touch_app) — drei `ListItem`: Knopf (`help_s1_bubble` „Schwebender Knopf: antippen = Aufnahme, nochmal = fertig & einfügen, auf ✕ ziehen = verwerfen, rot = Fehler, antippen = erneut."), Tastatur (`help_s1_keyboard` „Diktier-Tastatur: Mikrofon gedrückt halten, sprechen, loslassen."), Teilen (`help_s1_share` „Sprachnachrichten: in WhatsApp lange drücken → Teilen → WhisperLoom. Der Text erscheint in Absätzen, du kannst ihn kopieren oder weitergeben.").
2. `help_s2_title` „Einrichtung Schritt für Schritt" (ic_checklist) — 7 Zeilen mit Ziffern-Badge, je TextButton `common_open` „Öffnen" → W Schritt n.
3. `help_s3_title` „API-Key bekommen" (ic_key) — bodyMedium `help_s3_intro` „Ein API-Key ist ein persönlicher Zugangsschlüssel. Du bezahlst nur, was du nutzt — ein Diktat kostet meist unter einem Cent." Je Anbieter `ListItem`: Headline Name, Supporting Kurzschritte + Preisniveau (Texte `help_key_openai` … `help_key_deepseek`, §6), Trailing open_in_new → Key-URL (§8.2). Fußnote `help_prices_note` „Preise Stand 09/2026, ohne Gewähr."
4. `help_s4_title` „Eigener Server" (ic_dns) — `help_s4_body` „Jeder OpenAI-kompatible Server funktioniert: Endpunkte /v1/audio/transcriptions (Erkennung) und /v1/chat/completions (Textverbesserung). Unter Erkennung → Anbieter „Eigener Server" Base-URL eintragen, Key nur wenn der Server einen verlangt. Empfohlene Server: speaches, whisper.cpp-server, LocalAI; für Textverbesserung Ollama. http:// nur im eigenen Netz oder per VPN — sonst https."
5. `help_s5_title` „Offline-Modus" (ic_offline_bolt) — `help_s5_body` „Ein Offline-Modell erkennt Sprache direkt auf dem Gerät. Es wird einmalig geladen (32–574 MB) und liegt im App-Speicher; löschen kannst du es unter Offline-Modelle. Small ist für Deutsch die beste Balance. Die Erkennung dauert je Modell 2–10 Sekunden."
6. `help_s6_title` „Datenschutz" (ic_lock) — zwei Karten nebeneinander (auf schmalen Geräten untereinander): `help_s6_online` „Online: Audio und Kontext-Prompt gehen an den gewählten Anbieter. Bei Textverbesserung geht der erkannte Text an das Sprachmodell. Dein Key bleibt auf dem Gerät. WhisperLoom speichert keine Aufnahmen." · `help_s6_offline` „Offline: Nichts verlässt das Gerät — nur der Modell-Download geht ins Netz." · Zeile `help_s6_a11y` „Die Bedienungshilfe liest nichts mit und speichert nichts; sie fügt nur den diktierten Text ein."
7. `help_s7_title` „Wenn etwas nicht klappt" (ic_build) — Akkordeon-Einträge, jeder mit Button zum passenden Ziel: `help_p1` „Knopf erscheint nicht" (→ Schritt 4; Text: Overlay-Recht + Akku-Optimierung ausschalten), `help_p2` „Text landet nur in der Zwischenablage" (→ Schritt 5), `help_p3` „Key ungültig (401) / Limit (429)" (→ E1; Text: Key neu erzeugen, Guthaben prüfen), `help_p4` „Eingeschränkte Einstellung" (→ App-Info), `help_p5` „Offline zu langsam" (→ E4; kleineres Modell).
8. Fußzeile bodySmall outline: `home_version` „WhisperLoom %1$s" · `about_license` „whisper.cpp (MIT) · Jetpack Compose (Apache 2.0)" · Link `about_source` „Quellcode auf GitHub".

Zustände E5: statisch; kein Lade-/Leerzustand.

### 2.9 S — Transkription (Share-Ziel)

```
Scaffold (ShareTranscribeActivity, Compose, excludeFromRecents)
├─ TopAppBar title share_title "Transkription" · navigationIcon ic_close cd cd_close (beendet, setzt cancelled) · action IconButton ic_content_copy cd share_copy (nur FERTIG)
├─ Column(padding 20, gap 16)
│  ├─ KOPF-KARTE ElevatedCard(surfaceContainer): Row: 40-dp-Kreis primaryContainer mit ic_voicemail 24 onPrimaryContainer · Column: titleMedium Quelle (displayName bzw. share_unknown_source "Sprachnachricht") · bodyMedium onSurfaceVariant share_head_single "%1$s · 1 Datei" | share_head_multi "%1$d Dateien · %2$s gesamt"
│  ├─ FORTSCHRITT (nur LADEN, AnimatedVisibility): LinearProgressIndicator(6 dp, Round, primary) determinate = (fileIndex + chunk/chunks) / files; labelMedium onSurfaceVariant (Live-Region Polite):
│  │     share_progress "Datei %1$d von %2$d · Stück %3$d von %4$d · %5$s"  (bei 1 Datei/1 Stück nur der Statusanteil: share_decoding / share_sending / share_starting, bestehend)
│  ├─ TEXT-BEREICH LazyColumn(weight 1):
│  │     je Datei ein Abschnitt; Überschrift (nur bei > 1 Datei oder Fehlern): 16 dp Abstand + HorizontalDivider + titleSmall primary share_section "%1$s · %2$s" (Quelle, Dauer)
│  │     Absätze: Text bodyLarge 16 sp / Zeilenhöhe 24 sp, onSurface, Absatzabstand 12 dp, in SelectionContainer
│  │       Absatzregel (verbindlich): (1) vorhandene "\n\n" übernehmen; sonst (2) neuer Absatz an jeder Stück-Grenze (AudioChunks); (3) innerhalb eines Stücks nach jeweils 3 Sätzen (Satzende = . ! ? gefolgt von Leerzeichen) oder sobald ≥ 350 Zeichen erreicht sind.
│  │     Zwischenergebnis: fertige Dateien sofort (bestehend partial=true); laufende Datei darunter Skeleton = 3 Box-Zeilen surfaceContainerHigh, 14 dp hoch, Radius 7, Breite 100/92/60 %, Alpha-Puls 0,6→1,0 1200 ms
│  │     Leer erkannt: bodyMedium outline kursiv share_nothing_recognised (bestehend "(nichts erkannt)")
│  │     Fehler je Datei: OutlinedCard(Rahmen error) Row: ic_error 24 error · bodyMedium share_one_failed (bestehend "Fehlgeschlagen: %1$s") · TextButton share_retry_file "Erneut" (nur diese Datei)
│  ├─ UMSCHALTER-LEISTE Surface(surfaceContainerLow, radius 16, 56 dp, nur FERTIG): Row: Column(weight 1): bodyMedium share_hide_fillers "Füllwörter ausblenden" · labelSmall onSurfaceVariant (AN share_hide_fillers_on "ähm, äh … ausgeblendet" | AUS share_hide_fillers_off "Wortgetreu, 100 %") · Switch (Default AN; cd = Label)
│  │     Wirkt sofort auf Anzeige und auf Kopieren/Teilen; lokal via TextPolisher (Sprache = Prefs.language), kein neuer Upload; Rohtext bleibt im State.
└─ AKTIONSLEISTE Surface(surfaceContainer, padding 20/16 + Nav-Inset, nur FERTIG oder FEHLER):
     Row(gap 12): FilledTonalButton ic_content_copy share_copy "Kopieren" (weight 1) · Button ic_share share_forward "Teilen" (weight 1) · [IconButton ic_refresh cd share_retry_all "Alles erneut" nur wenn ≥ 1 Fehler]
     Kopieren → Snackbar share_copied (bestehend). Teilen → ACTION_SEND text/plain (plainText() ohne Überschriften bei 1 Datei; mit Überschriften + Leerzeile bei mehreren).
```

Globale Zustände (zentrierte Karte, Icon 48 dp, titleMedium, bodyMedium, Buttons 56 dp):
- **KEINE DATEI** (kein Audio-URI): ic_music_off outline · `share_no_audio` (bestehend) · `share_no_audio_body` „Teile eine Audiodatei oder Sprachnachricht mit WhisperLoom." · Button `common_close`.
- **KEIN ZUGANG** (`ApiNotConfiguredException` / `recognitionReady == false`): ic_key warning · `share_not_configured` „Kein Zugang eingerichtet" · `share_not_configured_body` „Richte einen Online-Dienst oder ein Offline-Modell ein, dann klappt es." · Button `share_open_setup` „Einrichtung öffnen" (→ MainActivity route=setup) · TextButton `common_close`.
- **FEHLER GESAMT** (alle Dateien fehlgeschlagen): ic_error error · `share_all_failed` „Transkription fehlgeschlagen" · Grund (`share_one_failed`) · Button `common_retry` · TextButton `common_close`.
- **LADEN**: Kopf + Fortschritt + Skeleton; keine Aktionsleiste. Abbruch bei Schließen (bestehendes `cancelled`).
- Zwischenablage wird nie automatisch überschrieben (bestehend).

### 2.10 Sheets B1, B2

- **B1 „Wo bekomme ich einen Key?"** (`ModalBottomSheet`): Titel titleLarge `key_sheet_title`; `ListItem` je Anbieter mit LLM- oder STT-Bezug (Kontext: aus E1 nur STT-Anbieter, aus E2 nur LLM-Anbieter): Headline Name, Supporting Kurzschritte (`help_key_*`), Trailing ic_open_in_new → Key-URL. Unten `common_close`.
- **B2 „Eigenes Modell"**: Titel `model_custom_title` „Eigenes Modell"; `OutlinedTextField` `model_custom_hint` „Modell-ID" (Placeholder je Kontext: `whisper-1` bzw. `qwen3:8b`), supportingText `model_custom_info` „Genau so, wie der Anbieter die ID nennt."; Row: TextButton `common_cancel` · Button `common_apply` „Übernehmen" (enabled = nicht leer). Übernahme schreibt `apiModel` bzw. `llmModel`; Dropdown zeigt danach die freie ID als aktuellen Wert.

---

## 3. Farb-Tokens, Typografie, Ikonografie

### 3.1 Farbschema (fest dunkel; `res/values/colors.xml` mit Präfix `loom_`, Compose `darkColorScheme` + `LocalLoomColors`)

Akzent **Aurora-Türkis**, Aufnahme-Rot als eigener Token, Tertiär Lavendel für KI-/Textverbesserungs-Elemente, Sekundär kühles Blau für Info/Optional.

| M3-Rolle | Hex | Verwendung |
|---|---|---|
| `background` / `surface` | `#0E1116` | Fenster, Scaffold, IME-Grund |
| `surfaceContainerLowest` | `#090B0F` | Textfeld-Grund in Sheets |
| `surfaceContainerLow` | `#161A20` | Umschalter-Leiste (S), Bubble-Label |
| `surfaceContainer` | `#1A1F26` | ElevatedCard, Sheets, Bottom-Bars, Bubble IDLE |
| `surfaceContainerHigh` | `#242A32` | Chips, IME-Tasten, Skeleton, Icon-Kreise im Hub |
| `surfaceContainerHighest` | `#2E353E` | Progress-Track, Taste gedrückt, Timer-Pille |
| `surfaceBright` | `#343B45` | Drag-Hervorhebung, Menü-Grund |
| `onSurface` | `#E4E8EE` | Primärtext |
| `onSurfaceVariant` | `#B8C0CC` | Sekundärtext, inaktive Icons |
| `outline` | `#8A93A0` | Feldrahmen aktiv, Platzhalter, Fußzeilen |
| `outlineVariant` | `#3A424D` | Divider, Karten-Rahmen (dekorativ) |
| `primary` | `#6FD9C7` | Hauptbutton, Fortschritt, Auswahl-Rahmen, Mikro bereit, Switch an |
| `onPrimary` | `#00382F` | Text/Icon auf primary |
| `primaryContainer` | `#0F5B50` | Hero-Icon-Kreise, Bubble SENDING, App-Icon-Grund |
| `onPrimaryContainer` | `#B4F2E6` | darauf |
| `secondary` | `#A9C4E8` | neutrale Status-Icons |
| `onSecondary` | `#12304F` | — |
| `secondaryContainer` | `#2B4665` | Info-Karten, Chip „Optional", Segmented aktiv |
| `onSecondaryContainer` | `#D8E7FA` | darauf |
| `tertiary` | `#D7B8FF` | KI/Textverbesserung, Share-Kopf-Icon |
| `onTertiary` | `#3C1D6A` | — |
| `tertiaryContainer` | `#54368A` | Chip „KI aktiv" |
| `onTertiaryContainer` | `#EEDCFF` | darauf |
| `error` | `#FFB4AB` | Fehlertext, Fehler-Rahmen, Bubble ERROR-Ring |
| `onError` | `#690005` | — |
| `errorContainer` | `#93000A` | Bubble ERROR, Fehlerkarten, Cancel-Ziel „hover" |
| `onErrorContainer` | `#FFDAD6` | darauf |

**Zusatz-Tokens** (`LocalLoomColors` + `colors.xml`):

| Token | Hex | Verwendung |
|---|---|---|
| `recording` | `#FF4D4D` | Aufnahme-Rot: Bubble/IME RECORDING-Füllung, Puls-Ring, Pegel, Cancel-Ring |
| `onRecording` | `#1A0508` | Stop-Icon auf recording |
| `recordingContainer` | `#4A0F12` | Hero-Icon-Kreis im Laufzustand, Beenden-Button |
| `recordingText` | `#FF8A80` | Timer-Text, Beenden-Button-Text, IME-Status bei Aufnahme |
| `success` | `#6FDD8B` | Erledigt-Icons, Erfolg-Chip-Icon |
| `onSuccess` | `#00391A` | — |
| `successContainer` / `onSuccessContainer` | `#123D24` / `#B4F5C4` | Chip „Erledigt", Fertig-Hero |
| `warning` | `#FFC85C` | Warn-Icons, „Fehlt noch" |
| `onWarning` | `#3D2C00` | — |
| `warningContainer` / `onWarningContainer` | `#4A3600` / `#FFE3A8` | ReadinessBanner, Warn-Chips |

Disabled: `onSurface` 38 % Alpha (M3-Standard) — nie als einziger Informationsträger; disabled Buttons bekommen einen Erklär-Chip.

**Kontrast (WCAG 2.x, berechnet mit `research/contrast_final.py` am 2026-09-06):**

| Vordergrund | Hintergrund | Ratio | Bewertung |
|---|---|---|---|
| `onSurface` #E4E8EE | `surface` #0E1116 | 15,38:1 | AA |
| `onSurface` | `surfaceContainer` #1A1F26 | 13,47:1 | AA |
| `onSurface` | `surfaceContainerHigh` #242A32 | 11,76:1 | AA (IME-Tasten) |
| `onSurface` | `surfaceContainerHighest` #2E353E | 10,07:1 | AA |
| `onSurfaceVariant` #B8C0CC | `surface` | 10,31:1 | AA |
| `onSurfaceVariant` | `surfaceContainer` | 9,03:1 | AA |
| `onSurfaceVariant` | `surfaceContainerHighest` | 6,76:1 | AA |
| `outline` #8A93A0 | `surface` | 6,09:1 | AA (Fußzeilen, Platzhalter) |
| `outlineVariant` #3A424D | `surface` | 1,86:1 | nur dekorativ (Divider/Rahmen), nie Text |
| `primary` #6FD9C7 | `surface` | 11,19:1 | AA |
| `primary` | `surfaceContainerHighest` | 7,33:1 | AA |
| `onPrimary` #00382F | `primary` | 7,73:1 | AA |
| `onPrimaryContainer` #B4F2E6 | `primaryContainer` #0F5B50 | 6,38:1 | AA |
| `primary` | `primaryContainer` | 4,72:1 | AA (Sendet-Ring) |
| `secondary` #A9C4E8 | `surface` | 10,58:1 | AA |
| `onSecondaryContainer` #D8E7FA | `secondaryContainer` #2B4665 | 7,72:1 | AA |
| `tertiary` #D7B8FF | `surface` | 10,98:1 | AA |
| `onTertiaryContainer` #EEDCFF | `tertiaryContainer` #54368A | 7,18:1 | AA |
| `error` #FFB4AB | `surface` / `surfaceContainer` | 11,14 / 9,76:1 | AA |
| `onErrorContainer` #FFDAD6 | `errorContainer` #93000A | 7,24:1 | AA |
| `recording` #FF4D4D | `surface` / `surfaceContainer` | 5,78 / 5,06:1 | AA (Ring/Pegel) |
| `onRecording` #1A0508 | `recording` | 6,01:1 | AA (Stop-Icon) |
| Weiß #FFFFFF | `recording` | 3,27:1 | nur Grafik — **nicht** verwenden für Icon/Text auf Rot |
| `recordingText` #FF8A80 | `surface` / `surfaceContainerHighest` / `recordingContainer` | 8,28 / 5,43 / 6,72:1 | AA (Timer, Beenden-Button) |
| `success` #6FDD8B | `surface` / `surfaceContainer` | 11,16 / 9,77:1 | AA |
| `onSuccessContainer` #B4F5C4 | `successContainer` #123D24 | 9,77:1 | AA |
| `warning` #FFC85C | `surface` / `surfaceContainer` | 12,31 / 10,78:1 | AA |
| `onWarningContainer` #FFE3A8 | `warningContainer` #4A3600 | 9,24:1 | AA |
| `onPrimaryContainer` | App-Icon-Grund #0F5B50 | 6,38:1 | AA (Icon-Motiv) |

Regel: **jede Text-Paarung ≥ 4,5:1, jede Grafik-/Rahmen-Paarung ≥ 3:1**; Ausnahmen nur `outlineVariant` (dekorativ).

### 3.2 Typografie (M3 Type Scale, Systemschrift Roboto, kein eingebetteter Font; `Typography()`-Default)

| Token | Größe/Zeile | Einsatz |
|---|---|---|
| `headlineMedium` | 28/36 | W1-Titel, W9-Titel, LargeTopAppBar (ausgeklappt) |
| `headlineSmall` | 24/32 | Schritt-Titel im Assistenten |
| `titleLarge` | 22/28 | TopAppBar-Titel (Home, S), Sheet-Titel, Hero-Titel |
| `titleMedium` | 16/24 Medium | ListItem-Headlines, Karten-Titel, Modell-Namen |
| `titleSmall` | 14/20 Medium | Sektions-Überschriften („Status"), Share-Abschnitte |
| `bodyLarge` | 16/24 | Erklärtexte im Assistenten, Transkript-Absätze |
| `bodyMedium` | 14/20 | Supporting-Texte, Karten-Body |
| `bodySmall` | 12/16 | Fußnoten, Datenschutz-Zeilen, Kosten-Hinweise |
| `labelLarge` | 14/20 Medium | Buttons, Chips, Segmented (Hero-Button 16 sp) |
| `labelMedium` | 12/16 Medium | „Schritt 3 von 7", Fortschrittstexte, Bubble-Label |
| `labelSmall` | 11/16 Medium | Download-Prozent, Cancel-Ziel-Label, IME-Status |

Mindestgröße 11 sp (nur labelSmall), sonst ≥ 12 sp. `fontScale` wird respektiert; keine fixen Höhen bei Textcontainern (`wrapContentHeight`, Mindesthöhen). Timer mit `FontFeatureSettings("tnum")`.

### 3.3 Ikonografie — eigene VectorDrawables (Material Symbols Rounded, Weight 400, Fill 0, 24 dp; Quelle https://fonts.google.com/icons, Apache 2.0)

Dateiname `res/drawable/ic_<symbolname>.xml`, `android:tint`-frei (Tint per Compose `tint`/View `imageTintList`). Vollständige Liste (48 Icons):

`mic` · `mic_off` · `stop` · `play_arrow` · `refresh` · `replay` · `close` · `check` · `check_circle` · `radio_button_unchecked` · `remove_circle_outline` · `warning` · `error` · `info` · `help` · `settings` · `arrow_back` · `arrow_forward` · `chevron_right` · `expand_more` · `checklist` · `graphic_eq` · `cloud` · `offline_bolt` · `download` · `download_for_offline` · `delete` · `key` · `visibility` · `visibility_off` · `content_paste` · `content_copy` · `share` · `verified` · `open_in_new` · `privacy_tip` · `lock` · `schedule` · `layers` · `accessibility_new` · `notifications` · `keyboard` · `keyboard_return` · `backspace` · `language` · `touch_app` · `auto_fix_high` · `restart_alt` · `voicemail` · `music_off` · `add` · `dns` · `build`

Größen: Standard 24 dp; Wizard-Hero 36 dp; Leerzustand 48/64 dp; Bubble 28 dp; IME-Mikro 36 dp; IME-Tasten 22 dp. Jedes Icon-Only-Element hat `contentDescription` (Keys `cd_*`), dekorative Icons `null`. Emoji auf Tasten (🌐 ⌫ ⏎ ↻ ⚙ ✕) entfallen.

---

## 4. App-Icon, Share-Icon, Notification-Icon

Vorgaben: adaptive Ebenen 108 × 108 dp, sichtbarer Kern 66 × 66 dp (Kreis Ø 66 um (54,54), Radius 33), 18 dp Maskenreserve; Monochrom-Ebene für Themed Icons (API 33+). Quelle: https://developer.android.com/develop/ui/views/launch/icon_design_adaptive. Alle Koordinaten im 108er-Viewport (dp). Keine Schatten (flach), Parallax kommt vom Launcher.

### 4.1 Launcher-Icon `mipmap-anydpi-v26/ic_launcher.xml` (+ `ic_launcher_round.xml` = gleiche Referenz)

**Hintergrund `drawable/ic_launcher_background.xml`:** Vollfläche `M0,0 H108 V108 H0 Z` Fill `#0F5B50`; darüber radialer Verlauf (Kreis Mitte (54,48), Radius 64) `#177066` (Mitte) → `#0F5B50` (Rand). Keine weiteren Formen.

**Vordergrund `drawable/ic_launcher_foreground.xml`** (Motiv ≈ 60 × 42 dp, x 26,8–81,2 · y 34–76, alle Punkte ≤ 32 dp vom Zentrum):
1. **Mikrofon-Kapsel** — abgerundetes Rechteck x 45–63 (Breite 18), y 34–64 (Höhe 30), Radius 9: `M54,34 a9,9 0 0 1 9,9 v12 a9,9 0 0 1 -18,0 v-12 a9,9 0 0 1 9,-9 z`, Fill `#B4F2E6`.
2. **Grill** — drei Schlitze 8 × 2, Radius 1, x 50–58, Mittellinien y = 44 / 49 / 54, Fill `#0F5B50` bei Alpha 0,85.
3. **Bügel** — Bogen um (54,54), Radius 15, von (39,54) unten herum nach (69,54): `M39,54 a15,15 0 0 0 30,0`; Stroke 4, `strokeLineCap round`, kein Fill, Farbe `#B4F2E6`.
4. **Stiel + Fuß** — `M54,69 v7` und `M46,76 h16`; Stroke 4 round, `#B4F2E6`.
5. **Schallwellen** — je Seite zwei konzentrische Bögen um (54,50), Öffnungswinkel ±25° um die Horizontale, Stroke 3,5 round, Farbe `#6FD9C7` (innen Alpha 1,0; außen Alpha 0,6):
   - rechts innen R 23: `M74.8,40.3 a23,23 0 0 1 0,19.4`
   - rechts außen R 30: `M81.2,37.3 a30,30 0 0 1 0,25.4`
   - links innen R 23: `M33.2,40.3 a23,23 0 0 0 0,19.4`
   - links außen R 30: `M26.8,37.3 a30,30 0 0 0 0,25.4`
   Prüfung Safe-Zone: entferntester Punkt (81.2, 37.3) → Abstand zu (54,54) = 31,9 dp < 33 ✓; Fuß (46,76) → 23,4 ✓.

**Monochrom `drawable/ic_launcher_monochrome.xml`:** Pfade 1, 3, 4, 5 in **einer** Farbe `#FFFFFF` (System tönt), ohne Alpha (äußere Wellen voll), ohne Grill; Strichstärken +0,5 (Bügel/Stiel/Fuß 4,5; Wellen 4). XML: `<adaptive-icon>` mit `<background>`, `<foreground>`, `<monochrome>`; Legacy-PNG nicht nötig (minSdk 26). Play-Store-512-px-PNG bei Bedarf aus demselben Vektor rendern.

### 4.2 Share-Ziel-Icon `mipmap-anydpi-v26/ic_share.xml` (Manifest `android:icon` + `android:label="@string/share_label"` an `ShareTranscribeActivity`)

Gleicher Hintergrund wie 4.1. Vordergrund `drawable/ic_share_foreground.xml`: Mikrofon (Pfade 1–4) um **8 dp nach links** verschoben (Kapsel x 37–55, Bügel um (46,54), Stiel x 46, Fuß x 38–54), **keine** Wellen; rechts drei **Textzeilen** als abgerundete Balken Höhe 4, Radius 2, Fill `#6FD9C7`: x 62–82 (y 42–46), x 62–78 (y 50–54), x 62–72 (y 58–62). Lesart „Sprache → Text". Safe-Zone: (82,42) → 30,5 ✓. Monochrom analog (alles `#FFFFFF`).

### 4.3 Notification-Small-Icon `drawable/ic_stat_whisperloom.xml` (24 × 24, reine Alpha-Silhouette, Weiß auf transparent; Quelle https://documentation.onesignal.com/docs/en/notification-icons)

- Kapsel: `M12,3 a2,2 0 0 1 2,2 v5 a2,2 0 0 1 -4,0 V5 a2,2 0 0 1 2,-2 z` Fill `#FFFFFF` (x 10–14, y 3–12).
- Bügel: `M7.5,10 a4.5,4.5 0 0 0 9,0` Stroke 1,75 round.
- Stiel/Fuß: `M12,14.5 v3.5` und `M9.5,18 h5`, Stroke 1,75 round.
- Wellen R 7,5 um (12,10), ±22°: rechts `M18.95,7.2 a7.5,7.5 0 0 1 0,5.6`, links `M5.05,7.2 a7.5,7.5 0 0 0 0,5.6`, Stroke 1,5 round.
- Sicherheitsrand 2 dp eingehalten (x 5,05–18,95; y 3–18). `Notification.Builder.setColor(loom_primary)`; während RECORDING `setColor(loom_recording)`.

### 4.4 Weitere Vektoren

`ic_mic` (24 dp, für Bubble/IME/Hero; Material-Symbol) · `ic_stop` · `ic_replay` · `ic_close` (Cancel-Ziel). Splash: keine Lib; Manifest-Theme mit `windowBackground = @color/loom_background` (Android 12+ zeigt System-Splash mit dem adaptiven Icon).

---

## 5. Schwebender Knopf (V1), IME-Tastatur (V2), Notification (N1), Motion, Barrierefreiheit

### 5.1 Schwebender Knopf — Geometrie (`layout/floating_mic.xml`, `FloatingMicService`, `BubbleUi`)

- Container `FrameLayout` 96 × 96 dp (Platz für Puls-Ring 1,35 × 68 = 92 dp), Knopf-Kreis **68 dp** zentriert (bisher 56), Elevation 8 dp, `outlineSpotShadowColor` Schwarz 40 %.
- Ebenen (hinten → vorn): `pulse_ring` (View 84 dp oval, Stroke 4, nur RECORDING) · `state_ring` (View 72 dp oval, Stroke 2) · `bubble` (68 dp oval, `bubble_bg.xml` mit `@color/loom_*`) · `bubble_progress` (`ProgressBar` indeterminate 76 dp, Stroke 3, `indeterminateTint loom_primary`, nur SENDING) · `bubble_icon` (`ImageView` 28 dp) · darunter (4 dp Abstand) `bubble_label` (`TextView` in Pille: Höhe 22, Radius 11, Padding 10/0, labelMedium 12 sp, Grund `loom_surfaceContainerLow` 92 % Alpha).
- Touch-Ziel = ganzer 68-dp-Kreis. Drag/Tap-Unterscheidung, Positionsspeicherung (`floatX/floatY`), Clamp an Bildschirmrand: bestehend; **kein** Kanten-Snap (Position bleibt, wo losgelassen).

**Vier Zustände (`BubbleState`):**

| Zustand | Füllung | Ring | Icon (28 dp) | Label | Tipp / Ziehen |
|---|---|---|---|---|---|
| **IDLE** — bereit | `surfaceContainer` #1A1F26 @ 96 % | 2 dp `primary` | `ic_mic` in `primary` | keins | Tipp = Aufnahme starten · Ziehen = verschieben (Cancel-Ziel bleibt aus) |
| **RECORDING** — nimmt auf | `recording` #FF4D4D | Puls-Ring `recording` (§5.4) + statischer 2 dp Ring `recordingText` bei Reduce-Motion | `ic_stop` in `onRecording` #1A0508 | „● 0:07": Punkt 6 dp `recording` (blinkt 1 Hz), Text `recordingText`, 1×/s (`BubbleUi.formatDuration`, tnum) | Tipp = beenden + senden · Ziehen zeigt Cancel-Ziel |
| **SENDING** — sendet | `primaryContainer` #0F5B50 | rotierender 3-dp-Bogen `primary` (270°, 1 U/s) statt statischem Ring | `ic_mic` in `onPrimaryContainer` @ 50 % | `float_sending` „sendet …" `onSurfaceVariant` | Tipp ignoriert · Ziehen erlaubt; **keine** Gesamt-Alpha-Reduktion mehr |
| **ERROR** — fehlgeschlagen | `errorContainer` #93000A | 2 dp `error` | `ic_replay` in `onErrorContainer` #FFDAD6 | `float_retry_hint` „tippen = erneut", Pille `errorContainer`/`onErrorContainer` | Tipp = erneut senden (Audio bleibt gepuffert) · Ziehen aufs ✕ = verwerfen |
| *IDLE-Hinweis „kopiert"* (nur ohne Bedienungshilfe, 2 s nach SENDING) | wie IDLE | wie IDLE | `ic_content_copy` in `primary` | `float_copied_short` „Kopiert — einfügen" | wie IDLE |

`contentDescription` je Zustand (`View.setContentDescription` in `applyState`, plus `announceForAccessibility` beim Wechsel): `cd_bubble_idle` „Diktat starten" · `cd_bubble_recording` „Aufnahme läuft, %1$s — antippen zum Beenden" · `cd_bubble_sending` „Wird übertragen" · `cd_bubble_error` „Fehler — antippen für erneuten Versuch". Der Knopf ist ein einzelnes fokussierbares Element; Label `importantForAccessibility = no`.

### 5.2 Abbrechen-Ziel (`layout/floating_cancel.xml`)

- Kreis **72 dp** (bisher 64), unten mittig, Unterkante 96 dp über dem Bildschirmrand (bestehend), Füllung `surfaceContainerHigh` @ 92 %, Ring 2 dp `outline`, Icon `ic_close` 28 dp `onSurface`; darunter (6 dp) labelSmall `onSurfaceVariant` `float_cancel_label` „Verwerfen". Scrim: vertikaler Verlauf `#00000000` → `#66000000` über dem unteren Bildschirmviertel während des Drags.
- Erscheint nur beim Ziehen in RECORDING/ERROR (`fadeIn + scaleIn(0.8)` 200 ms). Treffer-Radius (Magnet) 56 dp (`BubblePosition.isOverCancel`): Ziel skaliert 1,12, Füllung `errorContainer`, Icon `onErrorContainer`, Label `float_cancel_release` „Loslassen zum Verwerfen"; Haptik `CONFIRM` beim Eintritt, `REJECT` beim Loslassen darüber. Loslassen → Toast `float_discarded` (bestehend), Knopf springt an gemerkte Position zurück, Zustand IDLE. Ziel `contentDescription` `cd_cancel` (bestehend „Diktat verwerfen").

### 5.3 IME-Tastatur (`layout/keyboard_view.xml`, `WhisperLoomInputMethodService`)

```
LinearLayout vertical, background @color/loom_background, oben 1 dp @color/loom_outlineVariant, paddingH 12, paddingTop 8, paddingBottom 12 (+ Nav-Inset); Gesamthöhe ≈ 240 dp
├─ Statuszeile   TextView labelMedium 13 sp, zentriert, Höhe 24, Farbe je Zustand:
│                kb_hint_hold (onSurfaceVariant) · kb_listening (recordingText) · kb_transcribing (onSurfaceVariant) · kb_error (error) ·
│                kb_need_permission (warning; Tipp → MainActivity route=setup step=3) · kb_not_configured "Kein Zugang eingerichtet — tippe zum Einrichten" (warning; Tipp → route=setup)
│                accessibilityLiveRegion = polite
├─ Pegelband     LevelBandView (custom View) Höhe 28, marginH 40: 21 Balken, 3 dp breit, 4 dp Gap, Radius 1,5, Höhe 4–24 dp aus RMS
│                (Attack 50 ms / Release 250 ms); Farbe loom_recording bei Aufnahme, sonst loom_surfaceContainerHighest flach; importantForAccessibility = no
├─ Mikro-Zone    FrameLayout 112 dp: Puls-Ring (View 104 dp oval, nur Aufnahme) + ImageButton 88 dp oval (mic_button_bg.xml, Level-Drawable):
│                IDLE      loom_surfaceContainerHigh + 2 dp Ring loom_primary, ic_mic 36 dp loom_primary
│                RECORDING loom_recording, ic_stop 36 dp loom_onRecording, Puls
│                SENDING   loom_primaryContainer + ProgressBar-Bogen loom_primary, ic_mic loom_onPrimaryContainer @ 50 %
│                ERROR     loom_errorContainer + 2 dp Ring loom_error, ic_replay loom_onErrorContainer
│                contentDescription cd_mic (bestehend); Halten-zum-Sprechen bleibt (ACTION_DOWN/UP)
└─ Tastenreihe   LinearLayout 52 dp, marginTop 8, Abstand 4 dp; Tasten: Höhe 48, minWidth 44, Radius 12, Füllung loom_surfaceContainerHigh, gedrückt loom_surfaceContainerHighest,
                 Ripple loom_onSurface @ 12 %; Icons 22 dp loom_onSurface, Text 18 sp loom_onSurface
                 [ic_language cd_kb_switch] [ "," cd_kb_comma ] [ Leertaste weight 1, Label kb_space "Leer" 15 sp onSurfaceVariant, cd_kb_space ] [ "." cd_kb_period ] [ic_backspace cd_kb_backspace] [ic_keyboard_return cd_kb_enter]
                 [ic_settings cd_kb_settings → MainActivity route=settings]
```

Subtypes de/en (`method.xml`) bleiben. Tastenhöhe wächst ab `fontScale ≥ 1,3` auf 56 dp. Alle Drawables referenzieren ausschließlich `@color/loom_*`.

### 5.4 Motion & Feedback (dezent, alle Werte verbindlich)

| Ereignis | Verhalten |
|---|---|
| Aufnahme-Puls (Bubble, IME, Home-Hero-Kreis) | äußerer Ring `recording`, Alpha 0,45 → 0, Skalierung 1,0 → 1,35, 1200 ms, `LinearOutSlowIn`, `Restart`; Pegel moduliert Startradius bis +15 %. Reduce-Motion (`ANIMATOR_DURATION_SCALE == 0` bzw. `LocalAccessibilityManager`): statischer 2-dp-Ring |
| IDLE → RECORDING | Farb-Crossfade 200 ms, Icon-Crossfade `mic`→`stop`; Haptik `CONFIRM` (API 30+, sonst `KEYBOARD_TAP`) |
| RECORDING → SENDING | Ring → rotierender Bogen; Icon fadet auf 50 % (150 ms); Haptik `CONTEXT_CLICK` |
| SENDING → IDLE (Erfolg) | 300 ms `success`-Ring 2 dp, dann IDLE |
| → ERROR | Shake ±6 dp, 3 Halbschwingungen, 300 ms; Haptik `REJECT` (API 30+, sonst `LONG_PRESS`); Label fade-in |
| Hero-Button (H) | `animateColorAsState` 250 ms primary ⇄ recordingContainer, Icon-Crossfade play ⇄ stop |
| Status-Chip offen → erledigt | Crossfade 250 ms, `check` skaliert 0,6 → 1,0 |
| W9 Erfolgs-Kreis | Spring `dampingRatio 0.6`, 0,8 → 1,0, einmalig |
| Schrittwechsel W | `AnimatedContent`: `slideInHorizontally(+30 %) + fadeIn` / `slideOutHorizontally(−30 %) + fadeOut`, 300 ms, rückwärts gespiegelt |
| Detail-Screens (H → E → E1…) | Fade-through: `fadeIn(220) + scaleIn(0.92)`; Sheets/Dialoge M3-Standard |
| Fortschritt | `animateFloatAsState` 300–400 ms, max. 1 Update/100 ms |
| Skeleton (S) | Alpha-Puls 0,6 → 1,0, 1200 ms |
| Ton | keiner |

Keine Bounces außer dem Shake; keine Animation > 500 ms außer Endlosschleifen.

### 5.5 Notification (N1)

`setSmallIcon(ic_stat_whisperloom)`, `setColor(loom_primary)` (RECORDING: `loom_recording`), Titel `float_running`, Text `float_running_text`, Aktion `float_stop` „Beenden" (`ic_stop`), `setOngoing(true)`, Kanal `float_channel` `IMPORTANCE_LOW`, **`contentIntent` → `MainActivity(route=home)`** (neu — bisher totes Ende).

### 5.6 Barrierefreiheit (verbindlich, Compose und View)

- Status nie nur über Farbe: Pill/Badge/Chip = Farbe + Icon + Text; TalkBack liest Status als `stateDescription` der Zeile, nicht als separates Element.
- Zeilen mit Aktion: `Modifier.semantics(mergeDescendants = true)`, Button mit `onClickLabel` („Mikrofon erlauben"). Dekorative Icons `contentDescription = null`.
- Live-Regions: Fortschrittstexte (S, E4, Schritt 2b), Test-Ergebnis-Chips, Hero-Hinweis-Chip → `Polite`; Fehlerkarten → `Assertive`.
- Passwortfeld: Auge-Icon `cd_key_show`/`cd_key_hide`, Einfügen `cd_paste`; Key wird nie im Klartext vorgelesen.
- Touch-Ziele ≥ 48 dp überall; IME-Tasten 48 dp; Bubble 68 dp; Cancel-Ziel 72 dp. `Modifier.minimumInteractiveComponentSize()` an IconButtons.
- Schriftskalierung: alle Größen `sp`, keine fixen Texthöhen; Karten wachsen mit.
- Fokus-Indikator (Tastatur/D-Pad): 2 dp `primary` Outline auf allen klickbaren Karten/Zeilen.
- Reduce-Motion respektiert (§5.4).

---

## 6. Strings (`res/values/strings.xml`, Deutsch) — vollständig

Regeln: bestehende Keys bleiben gültig (mit „(bestehend)" markiert; Text ggf. aktualisiert); Platzhalter `%1$s`/`%1$d` wie angegeben; Anführungszeichen als `„…"`; Ellipsen als `…`. Keys ohne Text-Änderung, die entfallen: `setup_step_api/mic/enable/select`, `setup_api_btn`, `setup_open_settings`, `setup_pick_ime`, `setup_try`, `setup_open_prefs`, `status_done`, `status_open`, `setup_float_*`, `setup_overlay_btn`, `setup_a11y_btn`, `setup_start_bubble`, `setup_stop_bubble`, `setup_notif_btn`, `pref_api_title`, `pref_api_url_hint`, `pref_api_key_hint`, `pref_api_model_hint`, `pref_api_examples`, `pref_llm_polish`, `pref_llm_polish_info`, `pref_llm_model_hint`, `api_not_configured`, `settings_title` (Text geändert).

### 6.1 Allgemein / gemeinsam

| Key | Text |
|---|---|
| `app_name` (bestehend) | WhisperLoom |
| `ime_label` (bestehend) | WhisperLoom Diktat |
| `subtype_de` / `subtype_en` (bestehend) | Deutsch / Englisch |
| `common_next` | Weiter |
| `common_back` | Zurück |
| `common_close` | Schließen |
| `common_cancel` | Abbrechen |
| `common_done` | Fertig |
| `common_apply` | Übernehmen |
| `common_open` | Öffnen |
| `common_change` | Ändern |
| `common_delete` | Löschen |
| `common_retry` | Erneut |
| `common_copy_link` | Link kopieren |
| `common_more` | Mehr |
| `cd_back` | Zurück |
| `cd_close` | Schließen |
| `cd_key_show` | %1$s anzeigen (Feld-Label, sonst „API-Key") |
| `cd_key_hide` | %1$s verbergen (Feld-Label, sonst „API-Key") |
| `cd_paste` | Aus Zwischenablage einfügen |
| `cd_open_link` | Link im Browser öffnen |
| `cd_add_word` | Wort hinzufügen |
| `cd_remove_word` | %1$s entfernen |
| `err_net` | Keine Verbindung |
| `err_timeout` | Server antwortet nicht (Zeitüberschreitung) |
| `err_401` | Key ungültig (401) |
| `err_429` | Limit erreicht (429) — später erneut |
| `err_server` | Server-Fehler %1$d |
| `err_unknown` | Unbekannter Fehler: %1$s |
| `err_no_browser` | Kein Browser gefunden |
| `err_url_invalid` | Ungültige URL |
| `err_url_scheme` | URL muss mit http:// oder https:// beginnen |
| `err_url_https_required` | Dieser Anbieter braucht https:// |
| `err_url_cleartext_public` | Unverschlüsselt über das Internet — https:// oder VPN verwenden |
| `err_url_v1` | Base-URL endet normalerweise auf /v1 |
| `err_storage_full` | Nicht genug Speicherplatz |
| `err_download_net` | Netzwerkfehler beim Laden |
| `err_model_checksum` | Datei beschädigt — erneut laden |
| `provider_openai` | OpenAI |
| `provider_groq` | Groq (kostenlos) |
| `provider_mistral` | Mistral |
| `provider_together` | Together AI |
| `provider_deepinfra` | DeepInfra |
| `provider_openrouter` | OpenRouter |
| `provider_anthropic` | Anthropic (Claude) |
| `provider_gemini` | Google Gemini |
| `provider_deepseek` | DeepSeek |
| `provider_custom` | Eigener Server |
| `level_off` | Aus |
| `level_smooth` | Glätten |
| `level_beautify` | Verschönern |
| `level_summarize` | Zusammenfassen |

### 6.2 Home (H)

| Key | Text |
|---|---|
| `home_cd_help` | Anleitung und Hilfe |
| `home_cd_settings` | Einstellungen |
| `home_hero_title` | Schwebender Mikro-Knopf |
| `home_hero_sub_off` | Aus — startet den Knopf über allen Apps |
| `home_hero_sub_on` | Läuft — antippen zum Diktieren, ziehen zum Verschieben |
| `home_hero_btn_start` | Mikro-Knopf starten |
| `home_hero_btn_stop` | Mikro-Knopf beenden |
| `home_state_running` | Läuft |
| `home_state_stopped` | Aus |
| `home_blocked_mic` | Mikrofon fehlt — beheben |
| `home_blocked_overlay` | „Über anderen Apps anzeigen" fehlt — beheben |
| `home_banner_title` | Noch nicht optimal |
| `home_banner_a11y` | Ohne Bedienungshilfe landet der Text nur in der Zwischenablage. |
| `home_banner_model` | Offline gewählt, aber kein Modell geladen. |
| `home_banner_notif` | Ohne Benachrichtigung kannst du den Knopf nur hier beenden. |
| `home_banner_fix` | Beheben |
| `home_status_title` | Status |
| `home_row_recognition` | Erkennung |
| `home_row_refine` | Textverbesserung |
| `home_row_permissions` | Berechtigungen |
| `home_row_keyboard` | Diktat-Tastatur |
| `home_row_models` | Offline-Modelle |
| `home_val_online` | Online · %1$s · %2$s |
| `home_val_offline` | Offline · %1$s (%2$s) |
| `home_val_offline_missing` | Offline · kein Modell geladen |
| `home_val_refine_off` | Aus |
| `home_val_refine` | %1$s · %2$s |
| `home_val_perms_ok` | Mikrofon ✓ · Über Apps ✓ · Bedienungshilfe ✓ |
| `home_val_perms_a11y_missing` | Mikrofon ✓ · Über Apps ✓ · Bedienungshilfe ✗ (Zwischenablage) |
| `home_val_perms_missing` | Pflicht-Berechtigung fehlt |
| `home_val_kb_active` | Aktiv |
| `home_val_kb_enabled` | Aktiviert, nicht ausgewählt |
| `home_val_kb_off` | Nicht aktiviert (optional) |
| `home_val_models` | %1$d geladen · %2$s belegt |
| `home_val_models_none` | Keins geladen |
| `home_share_hint` | Sprachnachrichten abtippen: in WhatsApp lange drücken → Teilen → WhisperLoom. |
| `home_rerun_setup` | Einrichtung erneut öffnen |
| `home_version` | WhisperLoom %1$s |
| `home_snack_overlay_lost` | „Über anderen Apps anzeigen" wurde entzogen |
| `home_snack_fix` | Erlauben |

### 6.3 Einrichtungs-Assistent (W)

| Key | Text |
|---|---|
| `setup_title` (bestehend, neu) | Einrichtung |
| `setup_cd_overview` | Alle Schritte anzeigen |
| `setup_progress` | Schritt %1$d von %2$d |
| `setup_chip_done` | Erledigt |
| `setup_chip_open` | Fehlt noch |
| `setup_chip_optional` | Optional |
| `setup_chip_skipped` | Übersprungen |
| `setup_back` | Zurück |
| `setup_skip` | Überspringen |
| `setup_next` | Weiter |
| `setup_working` | Bitte warten … |
| `setup_more_info` | Was passiert dabei? |
| `setup_open_app_settings` | App-Einstellungen öffnen |
| `setup_overview_title` | Alle Schritte |
| `setup_step_1` | Erkennungsweg |
| `setup_step_2` | Zugang oder Modell |
| `setup_step_3` | Mikrofon |
| `setup_step_4` | Über anderen Apps anzeigen |
| `setup_step_5` | Bedienungshilfe |
| `setup_step_6` | Benachrichtigungen |
| `setup_step_7` | Diktat-Tastatur |
| `setup_status_missing` | fehlt |
| `setup_status_skipped` | übersprungen |
| `setup_status_done` | erledigt |
| `welcome_title` | Diktiere in jede App. |
| `welcome_body` | WhisperLoom nimmt auf, erkennt den Text über deinen eigenen Zugang oder ein Offline-Modell und tippt ihn ins aktuelle Feld. In ein paar Schritten ist alles bereit. |
| `welcome_point_1` | Online oder offline — du entscheidest |
| `welcome_point_2` | Dein Key bleibt auf dem Gerät |
| `welcome_point_3` | Dauert etwa zwei Minuten |
| `welcome_start` | Los geht's |
| `setup_s1_title` | Wie soll WhisperLoom Sprache erkennen? |
| `setup_s1_body` | Du kannst später jederzeit wechseln. |
| `setup_s1_online` | Online-Dienst |
| `setup_s1_online_body` | Beste Qualität, schnell. Audio wird an den gewählten Anbieter gesendet. Braucht einen API-Key (bei Groq kostenlos). |
| `setup_s1_recommended` | Empfohlen |
| `setup_s1_offline` | Offline auf dem Gerät |
| `setup_s1_offline_body` | Alles bleibt auf dem Gerät. Modell einmalig laden (32–574 MB), Erkennung dauert einige Sekunden. |
| `setup_s1_offline_unavailable` | Auf diesem Gerät nicht verfügbar |
| `setup_s2a_title` | Zugang zum Dienst |
| `setup_s2a_body` | Wähle den Anbieter und füge deinen API-Key ein. Der Key wird nur auf diesem Gerät gespeichert. |
| `setup_s2b_title` | Offline-Modell laden |
| `setup_s2b_body` | Wähle ein Modell. Empfehlung: Small — gute Qualität für Deutsch bei 190 MB. |
| `setup_s3_title` | Mikrofon erlauben |
| `setup_s3_body` | Ohne Mikrofon kein Diktat. Android fragt dich gleich — bitte „Bei Nutzung der App" wählen. |
| `setup_s3_btn` | Mikrofon erlauben |
| `setup_s3_denied` | Du hast das Mikrofon abgelehnt. Bitte in den App-Einstellungen erlauben. |
| `setup_s4_title` | Über anderen Apps anzeigen |
| `setup_s4_body` | Der schwebende Mikro-Knopf liegt über anderen Apps. Dafür braucht Android deine Erlaubnis — du landest gleich in den Systemeinstellungen: dort „WhisperLoom" einschalten und zurück. |
| `setup_s4_step_1` | Die Systemeinstellung öffnet sich |
| `setup_s4_step_2` | Schalter „Über anderen Apps anzeigen" einschalten |
| `setup_s4_step_3` | Zurück-Taste — WhisperLoom prüft automatisch |
| `setup_s4_btn` | Einstellung öffnen |
| `setup_s4_keyboard_only` | Nur Tastatur nutzen |
| `setup_s4_keyboard_only_hint` | Ohne diesen Schritt funktioniert nur die Tastatur-Variante. |
| `setup_s5_title` | Text automatisch einfügen |
| `setup_s5_fallback` | Ohne diesen Schritt landet der Text in der Zwischenablage — du fügst ihn dann selbst ein. |
| `setup_s5_step_1` | Die Bedienungshilfe-Einstellungen öffnen sich |
| `setup_s5_step_2` | Installierte Apps → WhisperLoom → Ein |
| `setup_s5_step_3` | Bei „Eingeschränkte Einstellung": App-Info → ⋮ → Eingeschränkte Einstellungen zulassen, dann erneut |
| `setup_s5_btn` | Bedienungshilfe aktivieren |
| `setup_s6_title` | Beenden per Benachrichtigung |
| `setup_s6_body` | Solange der Knopf läuft, zeigt Android eine stille Benachrichtigung mit „Beenden". Ohne Erlaubnis ist sie unsichtbar — beenden kannst du den Knopf dann in der App. |
| `setup_s6_btn` | Benachrichtigungen erlauben |
| `setup_s7_title` | Diktat-Tastatur |
| `setup_s7_body` | Alternative zum Knopf: die WhisperLoom-Tastatur mit Halten-zum-Sprechen. Zwei Schritte: aktivieren, dann auswählen. |
| `setup_s7_enable` | 1 · Tastatur aktivieren |
| `setup_s7_enable_btn` | Aktivieren |
| `setup_s7_select` | 2 · Tastatur auswählen |
| `setup_s7_select_btn` | Auswählen |
| `setup_try_hint` (bestehend) | Zum Diktieren hierher tippen … |
| `setup_done_title` | Bereit zum Diktieren |
| `setup_done_summary` | Deine Einrichtung |
| `setup_done_a11y_skipped` | übersprungen — Text landet in der Zwischenablage |
| `setup_done_start` | Knopf starten & los |
| `setup_done_home` | Zum Start |
| `a11y_label` (bestehend) | WhisperLoom Text-Einfügen |
| `a11y_description` (bestehend) | Fügt diktierten Text ins gerade fokussierte Feld ein, damit du beim Diktieren nicht die Tastatur wechseln musst. Es wird nichts mitgelesen oder gespeichert. |

### 6.4 Einstellungen-Hub (E), Über (E6)

| Key | Text |
|---|---|
| `settings_title` (bestehend, neu) | Einstellungen |
| `settings_group_recognition` | Erkennung |
| `settings_group_text` | Text |
| `settings_group_button` | Knopf & Tastatur |
| `settings_group_models` | Offline-Modelle |
| `settings_group_help` | Anleitung & Hilfe |
| `settings_group_about` | Über WhisperLoom |
| `settings_help_sub` | Anleitung, API-Keys, Datenschutz |
| `settings_models_none` | Keins geladen |
| `settings_val_bubble_on` | Knopf läuft |
| `settings_val_bubble_off` | Knopf aus |
| `settings_val_kb_on` | Tastatur aktiv |
| `settings_val_kb_off` | Tastatur nicht aktiviert |
| `settings_val_text` | %1$s · %2$s |
| `settings_rule_fillers` | Füllwörter |
| `settings_rule_cap` | Groß-Schreibung |
| `settings_rule_space` | Leerzeichen |
| `about_version` | Version %1$s |
| `about_license` | whisper.cpp (MIT) · Jetpack Compose (Apache 2.0) · Material Symbols (Apache 2.0) |
| `about_source` | Quellcode auf GitHub |

### 6.5 Erkennung (E1) und Zugangs-Felder (auch Schritt 2a)

> **3.8.0:** Anbieter ElevenLabs (Scribe), Modellwahl mit Pro „Modelle vom Server“ — siehe [§6.16](#616-nachtrag-380-elevenlabs-und-modelle-vom-server).

| Key | Text |
|---|---|
| `rec_title` | Erkennung |
| `rec_engine_online` | Online-Dienst |
| `rec_engine_offline` | Offline-Modell |
| `rec_no_model` | Kein Modell geladen |
| `rec_load_model` | Modell laden |
| `rec_card_transcription` | Transkription |
| `rec_card_offline` | Offline-Modell |
| `rec_offline_first_use` | Erste Nutzung lädt das Modell in den Speicher (2–5 s). |
| `rec_card_language` | Sprache & Kontext |
| `rec_language` | Sprache |
| `rec_provider` | Anbieter |
| `rec_base_url` | Base-URL |
| `rec_base_url_hint` | Muss auf /v1 enden. http:// nur im eigenen Netz (LAN/VPN). |
| `rec_api_key` | API-Key |
| `rec_api_key_optional` | API-Key (optional) |
| `rec_key_local` | Wird nur auf diesem Gerät gespeichert. |
| `rec_key_pasted` | Eingefügt |
| `rec_model` | Modell |
| `rec_model_custom` | Eigenes Modell … |
| `rec_key_where` | Wo bekomme ich einen Key? |
| `rec_test` | Zugang prüfen |
| `rec_test_ok` | Verbunden · %1$s s |
| `rec_test_fail` | Fehler: %1$s |
| `rec_privacy_online` | Audio wird zur Erkennung an %1$s gesendet. |
| `rec_privacy_offline` | Alles bleibt auf dem Gerät. |
| `rec_context_unsupported` | Dieser Anbieter nimmt keinen Kontext entgegen — das Feld wirkt nur bei anderen Anbietern und offline. (3.0.0, statt rec_context_words/_info) |
| `pref_api_prompt_hint` (bestehend) | Kontext: Namen, Fachbegriffe, Schreibweisen |
| `pref_api_prompt_info` (bestehend) | Wird als Prompt mitgeschickt und hilft der Erkennung bei Eigennamen und Fachwörtern. Kostet nichts extra. |
| `pref_language` (bestehend) | Sprache |
| `model_custom_title` | Eigenes Modell |
| `model_custom_hint` | Modell-ID |
| `model_custom_info` | Genau so, wie der Anbieter die ID nennt. |
| `model_deprecated_suffix` | (Auslauf %1$s) |
| `key_sheet_title` | Wo bekomme ich einen Key? |

### 6.6 Text (E2) und Füllwörter-Sheet (B3)

| Key | Text |
|---|---|
| `text_title` | Text |
| `text_card_refine` | Textverbesserung (KI) |
| `text_level_off_sub` | Nur die Regeln unten, keine zweite Anfrage. |
| `text_level_smooth_sub` | Zeichensetzung, Groß-/Kleinschreibung, Absätze. Inhalt unverändert. |
| `text_level_beautify_sub` | Formuliert flüssiger und klarer, behält Inhalt, Ton und deine Wörter. |
| `text_level_summarize_sub` | Kürzt auf das Wesentliche. Namen, Zahlen und Termine bleiben genau. |
| `text_level_cost` | Zweite Anfrage · ca. 1–2 s länger · geringe Zusatzkosten |
| `pref_polish_readable` | Lesbarer glätten |
| `pref_polish_readable_info` | „Glätten“ repariert auch holprige Sätze: Satzabbrüche, Versprecher, Wiederholungen, Füllwörter. Deine Wörter und dein Ton bleiben. |
| `text_readable_needs_polish` | Wirkt mit der Stufe „Glätten“. |
| `pref_smart_fillers` (bestehend) | Füllwörter intelligent entfernen |
| `pref_smart_fillers_info` (bestehend, neu) | Statt fester Wortliste entscheidet die KI selbst, welche Füllwörter, Versprecher und Wiederholungen weg können. Im Zweifel bleibt das Wort. |
| `text_smart_needs_level` | Braucht eine Stufe über „Aus". |
| `text_card_access` | Zugang für die Textverbesserung |
| `text_own_access` | Eigenen Zugang verwenden |
| `text_own_access_off` | Nutzt Anbieter und Key der Erkennung (%1$s). |
| `text_own_access_on` | Eigener Anbieter, Key und Modell. |
| `text_llm_provider` | Anbieter |
| `text_llm_model` | Modell |
| `text_llm_model_placeholder` | z. B. qwen3:8b |
| `text_model_custom` | Eigenes Modell … |
| `text_gemini_warning` | Free-Tier: Google darf Inhalte zum Training nutzen. |
| `text_deepseek_warning` | Server in China — Datenschutz beachten. |
| `text_anthropic_note` | OpenAI-Kompatibilitätsschicht — von Anthropic als Test-Werkzeug eingestuft. |
| `text_needs_online` | Textverbesserung braucht einen Online-Zugang. |
| `text_add_access` | Eigenen Zugang eintragen |
| `text_test` | Zugang prüfen |
| `text_card_rules` | Regeln ohne KI |
| `pref_remove_fillers` (bestehend) | Füllwörter entfernen (ähm, äh …) |
| `text_fillers_sub` | Feste Wortliste je Sprache |
| `text_fillers_edit` | Liste bearbeiten |
| `pref_auto_cap` (bestehend) | Automatisch groß schreiben |
| `pref_trailing_space` (bestehend) | Leerzeichen nach Diktat anhängen |
| `text_fillers_paused` | Die Wortliste pausiert, solange die KI über Füllwörter entscheidet. |
| `fillers_title` | Füllwörter |
| `fillers_builtin` | Eingebaut |
| `fillers_custom` | Eigene Wörter |
| `fillers_add_hint` | Wort hinzufügen |
| `fillers_empty` | Noch keine eigenen Wörter |
| `fillers_hint` | Nur eindeutige Füllsilben — echte Wörter wie „halt" bleiben, sonst kaputte Sätze. |
| `fillers_reset` | Standard wiederherstellen |

### 6.7 Knopf & Tastatur (E3)

| Key | Text |
|---|---|
| `button_title` | Knopf & Tastatur |
| `button_card_bubble` | Schwebender Knopf |
| `button_reset_pos` | Position zurücksetzen |
| `button_reset_pos_sub` | Setzt den Knopf an die Startposition |
| `button_pos_reset_done` | Position zurückgesetzt |
| `button_text_output` | Textausgabe |
| `button_text_output_a11y` | Bedienungshilfe: fügt direkt ins Feld ein |
| `button_text_output_clip` | Zwischenablage (Bedienungshilfe aus) |
| `button_card_permissions` | Berechtigungen |
| `perm_mic` | Mikrofon |
| `perm_overlay` | Über anderen Apps anzeigen |
| `perm_a11y` | Bedienungshilfe |
| `perm_a11y_sub` | Empfohlen — fügt Text direkt ein |
| `perm_notif` | Benachrichtigungen |
| `perm_allow` | Erlauben |
| `perm_open` | Öffnen |
| `button_card_keyboard` | Diktier-Tastatur |
| `button_keyboard_intro` | Alternative zum Knopf: WhisperLoom als Tastatur mit Halten-zum-Sprechen. Nützlich, wenn eine App kein Overlay erlaubt. |
| `button_card_howto` | Kurzanleitung |
| `help_dictate_1` | Knopf antippen = Aufnahme |
| `help_dictate_2` | Nochmal antippen = fertig & einfügen |
| `help_dictate_3` | Auf ✕ ziehen = verwerfen |
| `help_dictate_4` | Rot = Fehler, antippen = erneut |

### 6.8 Offline-Modelle (E4, Schritt 2b, D1, D2, Download-Notification)

| Key | Text |
|---|---|
| `models_title` | Offline-Modelle |
| `models_intro` | Modelle werden einmalig von huggingface.co geladen und bleiben auf dem Gerät. Kein Modell ist in der App enthalten. |
| `models_storage` | Belegt: %1$s · Frei: %2$s |
| `models_need_download` | Zuerst ein Modell laden |
| `models_load` | Laden (%1$s) |
| `models_download_cd` | %1$s herunterladen |
| `models_cancel_cd` | Download abbrechen |
| `models_delete_cd` | %1$s löschen |
| `models_progress` | %1$d %% · %2$s von %3$s · %4$s |
| `models_progress_unknown` | %1$s geladen |
| `models_failed` | Fehlgeschlagen: %1$s |
| `models_too_big` | Für dieses Gerät zu groß |
| `models_recommended` | Empfohlen |
| `models_installed` | Geladen |
| `models_tiny` | Tiny |
| `models_tiny_sub` | 32 MB · ~250 MB RAM · nur zum Ausprobieren |
| `models_base` | Base |
| `models_base_sub` | 60 MB · ~355 MB RAM · schnell, kurze Sätze |
| `models_small` | Small |
| `models_small_sub` | 190 MB · ~430 MB RAM · gute Qualität für Deutsch |
| `models_large` | Large v3 Turbo |
| `models_large_sub` | 574 MB · ~1 GB RAM · beste Qualität, langsam, ab 6 GB Gerätespeicher |
| `models_empty_title` | Noch kein Modell geladen |
| `models_empty_body` | Empfehlung: Small — gute Qualität für Deutsch bei 190 MB. |
| `models_source` | Quelle: huggingface.co/ggerganov/whisper.cpp |
| `models_metered_title` | Über mobile Daten laden? |
| `models_metered_body` | %1$s werden heruntergeladen. Im WLAN ist das kostenlos. |
| `models_metered_ok` | Laden |
| `models_delete_title` | %1$s löschen? |
| `models_delete_body` | %1$s werden frei. Für die Offline-Erkennung muss dann ein anderes Modell geladen werden. |
| `models_delete_active` | Dies ist das aktive Modell — Offline ist danach nicht einsatzbereit. |
| `models_notif_title` | Modell wird geladen |
| `models_notif_text` | %1$s · %2$d %% |
| `models_notif_done` | %1$s ist bereit |

### 6.9 Hilfe (E5, B1)

| Key | Text |
|---|---|
| `help_title` | Anleitung & Hilfe |
| `help_s1_title` | So funktioniert's |
| `help_s1_bubble` | Schwebender Knopf: antippen = Aufnahme, nochmal = fertig & einfügen, auf ✕ ziehen = verwerfen, rot = Fehler, antippen = erneut. |
| `help_s1_keyboard` | Diktier-Tastatur: Mikrofon gedrückt halten, sprechen, loslassen. |
| `help_s1_share` | Sprachnachrichten: in WhatsApp lange drücken → Teilen → WhisperLoom. Der Text erscheint in Absätzen, du kannst ihn kopieren oder weitergeben. |
| `help_s2_title` | Einrichtung Schritt für Schritt |
| `help_s3_title` | API-Key bekommen |
| `help_s3_intro` | Ein API-Key ist ein persönlicher Zugangsschlüssel. Du bezahlst nur, was du nutzt — ein Diktat kostet meist unter einem Cent. |
| `help_key_openai` | platform.openai.com registrieren → Billing: Zahlungsmittel + Guthaben (mind. 5 $) → API keys → Create new secret key. GPT Transcribe ≈ 0,0045 $/min. |
| `help_key_groq` | console.groq.com registrieren → API Keys → Create API Key. Kostenlos ohne Zahlungsmittel (8 h Audio/Tag). |
| `help_key_mistral` | console.mistral.ai registrieren → Plan „Experiment" (gratis, Telefon-Verifizierung) oder Pay-as-you-go → API Keys → Create new key. Voxtral ≈ 0,003 $/min. |
| `help_key_together` | api.together.ai registrieren (Startguthaben) → Settings → API Keys → Create key. Whisper Large v3 ≈ 0,0015 $/min. |
| `help_key_deepinfra` | deepinfra.com anmelden → Dashboard → API Keys → New API Key → Guthaben aufladen. Whisper Turbo ≈ 0,0002 $/min. |
| `help_key_openrouter` | openrouter.ai anmelden → Credits aufladen → Settings → Keys → Create Key. Ein Key für viele Modelle. |
| `help_key_anthropic` | platform.claude.com registrieren → Billing → Settings → Keys → Create Key. Nur Textverbesserung. |
| `help_key_gemini` | aistudio.google.com/apikey öffnen → Create API key. Gratis, aber Free-Tier-Inhalte dürfen zum Training genutzt werden. Nur Textverbesserung. |
| `help_key_deepseek` | platform.deepseek.com registrieren → Top up → API keys → Create new API key. Nur Textverbesserung. |
| `help_prices_note` | Preise Stand 09/2026, ohne Gewähr. |
| `help_s4_title` | Eigener Server |
| `help_s4_body` | Jeder OpenAI-kompatible Server funktioniert: Endpunkte /v1/audio/transcriptions (Erkennung) und /v1/chat/completions (Textverbesserung). Unter Erkennung → Anbieter „Eigener Server" die Base-URL eintragen, Key nur wenn der Server einen verlangt. Empfohlene Server: speaches, whisper.cpp-server, LocalAI; für Textverbesserung Ollama. http:// nur im eigenen Netz oder per VPN — sonst https. |
| `help_s5_title` | Offline-Modus |
| `help_s5_body` | Ein Offline-Modell erkennt Sprache direkt auf dem Gerät. Es wird einmalig geladen (32–574 MB) und liegt im App-Speicher; löschen kannst du es unter Offline-Modelle. Small ist für Deutsch die beste Balance. Die Erkennung dauert je Modell 2–10 Sekunden. |
| `help_s6_title` | Datenschutz |
| `help_s6_online` | Online: Audio und Kontext-Prompt gehen an den gewählten Anbieter. Bei Textverbesserung geht der erkannte Text an das Sprachmodell. Dein Key bleibt auf dem Gerät. WhisperLoom speichert keine Aufnahmen. |
| `help_s6_offline` | Offline: Nichts verlässt das Gerät — nur der Modell-Download geht ins Netz. |
| `help_s6_a11y` | Die Bedienungshilfe liest nichts mit und speichert nichts; sie fügt nur den diktierten Text ein. |
| `help_s7_title` | Wenn etwas nicht klappt |
| `help_p1` | Knopf erscheint nicht |
| `help_p1_body` | „Über anderen Apps anzeigen" muss erlaubt sein. Zusätzlich in den Android-Einstellungen die Akku-Optimierung für WhisperLoom ausschalten. |
| `help_p2` | Text landet nur in der Zwischenablage |
| `help_p2_body` | Die Bedienungshilfe „WhisperLoom" ist aus. Aktivieren, dann fügt WhisperLoom den Text direkt ein. |
| `help_p3` | Key ungültig (401) oder Limit erreicht (429) |
| `help_p3_body` | Key beim Anbieter neu erzeugen und einfügen; Guthaben oder Tageslimit prüfen. |
| `help_p4` | „Eingeschränkte Einstellung" |
| `help_p4_body` | Bei manuell installierten Apps: App-Info → ⋮ → Eingeschränkte Einstellungen zulassen, dann die Bedienungshilfe erneut aktivieren. |
| `help_p5` | Offline zu langsam |
| `help_p5_body` | Ein kleineres Modell wählen (Base oder Small) oder auf den Online-Dienst wechseln. |

### 6.10 Transkription (S)

| Key | Text |
|---|---|
| `share_label` (bestehend) | Mit WhisperLoom transkribieren |
| `share_title` (bestehend) | Transkription |
| `share_starting` (bestehend) | Wird vorbereitet … |
| `share_decoding` (bestehend) | Audio wird entpackt … |
| `share_sending` (bestehend) | Wird übertragen … |
| `share_file_of` (bestehend) | Datei %1$d/%2$d |
| `share_progress` | Datei %1$d von %2$d · Stück %3$d von %4$d · %5$s |
| `share_head_single` | %1$s · 1 Datei |
| `share_head_multi` | %1$d Dateien · %2$s gesamt |
| `share_section` | %1$s · %2$s |
| `share_copy` (bestehend) | Kopieren |
| `share_forward` (bestehend) | Teilen |
| `share_copied` (bestehend) | In die Zwischenablage kopiert |
| `share_no_audio` (bestehend) | Keine Audiodatei erhalten |
| `share_no_audio_body` | Teile eine Audiodatei oder Sprachnachricht mit WhisperLoom. |
| `share_empty` (bestehend) | Die Datei enthält keine Tonspur |
| `share_nothing_recognised` (bestehend) | (nichts erkannt) |
| `share_one_failed` (bestehend) | Fehlgeschlagen: %1$s |
| `share_all_failed` | Transkription fehlgeschlagen |
| `share_unknown_source` (bestehend) | Sprachnachricht |
| `share_not_configured` | Kein Zugang eingerichtet |
| `share_not_configured_body` | Richte einen Online-Dienst oder ein Offline-Modell ein, dann klappt es. |
| `share_open_setup` | Einrichtung öffnen |
| `share_retry_file` | Erneut |
| `share_retry_all` | Alles erneut |
| `share_hide_fillers` | Füllwörter ausblenden |
| `share_hide_fillers_on` | ähm, äh … ausgeblendet |
| `share_hide_fillers_off` | Wortgetreu, 100 % |
| `share_cd_copy` | Text kopieren |

### 6.11 Schwebender Knopf (V1) und Notification (N1)

| Key | Text |
|---|---|
| `float_channel` (bestehend) | WhisperLoom Diktat |
| `float_running` (bestehend) | WhisperLoom-Diktat aktiv |
| `float_running_text` (bestehend) | Knopf antippen zum Diktieren, ziehen zum Verschieben |
| `float_stop` (bestehend) | Beenden |
| `float_no_overlay` (bestehend) | Bitte „Über anderen Apps anzeigen" erlauben |
| `float_clipboard_fallback` (bestehend) | Text kopiert — Bedienungshilfe aktivieren zum automatischen Einfügen |
| `float_copied_short` | Kopiert — einfügen |
| `float_sending` (bestehend) | sendet … |
| `float_retry_hint` (bestehend) | tippen = erneut |
| `float_discarded` (bestehend) | Diktat verworfen |
| `float_cancel_label` | Verwerfen |
| `float_cancel_release` | Loslassen zum Verwerfen |
| `float_not_configured` | Kein Zugang eingerichtet — in WhisperLoom einrichten |
| `cd_bubble_idle` | Diktat starten |
| `cd_bubble_recording` | Aufnahme läuft, %1$s — antippen zum Beenden |
| `cd_bubble_sending` | Wird übertragen |
| `cd_bubble_error` | Fehler — antippen für erneuten Versuch |
| `cd_cancel` (bestehend) | Diktat verwerfen |

### 6.12 IME-Tastatur (V2)

| Key | Text |
|---|---|
| `kb_hint_hold` (bestehend) | Halte das Mikrofon gedrückt und sprich |
| `kb_listening` (bestehend) | Höre zu … rechts wischen stellt fest |
| `kb_transcribing` (bestehend) | Wird übertragen … |
| `kb_need_permission` (bestehend) | Mikrofon-Berechtigung fehlt — tippe zum Einrichten |
| `kb_not_configured` | Kein Zugang eingerichtet — tippe zum Einrichten |
| `kb_error` (bestehend) | Fehler bei der Erkennung — erneut versuchen |
| `kb_space` (bestehend) | Leer |
| `cd_mic` (bestehend) | Diktat-Mikrofon — antippen zum Starten, gedrückt halten zum Sprechen |
| `cd_kb_switch` | Eingabemethode wechseln |
| `cd_kb_comma` | Komma |
| `cd_kb_space` | Leerzeichen |
| `cd_kb_period` | Punkt |
| `cd_kb_backspace` | Löschen |
| `cd_kb_enter` | Eingabe |
| `cd_kb_retry` | Erneut senden |
| `cd_kb_settings` | WhisperLoom-Einstellungen |

Wisch-Geste (V3):

| Key | Text |
|---|---|
| `kb_lock_armed` | Loslassen stellt die Aufnahme fest |
| `kb_cancel_armed` | Loslassen verwirft die Aufnahme |
| `kb_locked` | Aufnahme %1$s — senden oder verwerfen |
| `kb_discarded` | Aufnahme verworfen |
| `cd_kb_discard` | Aufnahme verwerfen |
| `cd_kb_send` | Aufnahme senden |
| `cd_kb_lock` | Aufnahme feststellen |
| `cd_mic_recording` | Aufnahme läuft, %1$s — antippen zum Senden |
| `cd_mic_locked` | Aufnahme festgestellt, %1$s — antippen zum Senden |
| `cd_mic_sending` | Wird übertragen |
| `cd_mic_error` | Fehler — antippen für erneuten Versuch |

Schnellzugriff Textverbesserung (V3):

| Key | Text |
|---|---|
| `cd_kb_refine` | Textverbesserung |
| `cd_kb_refine_level` | Textverbesserung: %1$s |
| `kb_refine_set` | Textverbesserung: %1$s |
| `kb_refine_needs_llm` | Für die KI-Stufen fehlt ein Zugang — tippe zum Einrichten |
| `kb_level_off` / `kb_level_smooth` / `kb_level_beautify` / `kb_level_summarize` | Aus / Glätten / Schöner / Kürzen (Kurzfassungen für die Tastenzeile) |

Die Statuszeilen-Quittung nutzt die ausgeschriebenen `level_*`-Strings des
Einstellungs-Screens (`RefineMode.SETTINGS`, ohne `paragraphs`), die Tasten die Kurzfassungen.

**Schnellzugriff (§5.3):** Ein 48-dp-Knopf mit `ic_auto_fix_high` klappt eine zweite Reihe
über `key_row` auf — eingeklappt `GONE`, damit die Ruhehöhe steht.

Der Knopf sitzt **in der Mikro-Zone** (`top|end`), nicht in `key_row`: die Reihe ist bei
360 dp Breite mit acht Kindern voll (7 × `minWidth` 44 dp + 8 × 4 dp Margin = 340 dp bei
336 dp verfügbar), eine neunte Taste drückt die Leertaste auf 0 dp und schneidet das Zahnrad
ab. Weil der Knopf nur außerhalb von `RECORDING`/`SENDING` sichtbar ist, kommt er den
Wisch-Zielen nie in die Quere; eine offene Leiste schließt beim Aufnahmestart.

Die vier Stufen tragen eigene **Kurz-Labels** (`kb_level_*`: Aus · Glätten · Schöner ·
Kürzen). Bei 360 dp stehen je Taste 72 dp für Text zur Verfügung; „Verschönern" (≈79 dp) und
„Zusammenfassen" (≈111 dp) würden abgeschnitten.
Die gewählte Stufe wird über `android:state_selected` markiert (nicht `state_activated`:
TalkBack sagt dazu von sich aus „ausgewählt"). Ohne eingerichteten LLM-Zugang sind die drei
KI-Stufen `isEnabled=false` und die Statuszeile erklärt es; „Aus" bleibt wählbar.
`applyKeyHeight` skaliert beide Reihen.

**Folge für den Einstellungs-Screen:** Die Tastatur ist ein eigener Dienst und schreibt mit
einer eigenen `Prefs`-Instanz. `PrefsState` horcht deshalb auf
`OnSharedPreferenceChangeListener` und liest seine Spiegel neu — sonst zeigt E2 nach einem
Griff in den Schnellzugriff die alte Stufe.

**Geste (§5.3):** Aus der laufenden Aufnahme nach rechts ziehen stellt fest, nach links
verwirft. Schwellen relativ zum Druckpunkt: einrasten ab 56 dp (wie `CANCEL_HIT_RADIUS_DP`),
lösen erst unter 56 − 12 dp (Hysterese), senkrechte Toleranz 64 dp — für ein eingerastetes Ziel
64 + 12 dp, weil ein Daumen-Wisch einen Bogen beschreibt und sonst auf der Grenzlinie die
Einrast-Haptik prasselt. Die Ziele erscheinen erst, wenn der Finger den `scaledTouchSlop`
überschritten hat (er ist auch die Untergrenze aller Schwellen); ein liegender Finger zittert. Haptik `CONFIRM` beim Einrasten und beim Feststellen, `REJECT`
beim Verwerfen. Während des Ziehens sind die beiden 56-dp-Ziele in der Mikro-Zone reine
Anzeigen (`state_activated` hebt das getroffene hervor, `importantForAccessibility=no`);
festgestellt werden daraus Tasten, rechts mit `ic_send` statt `ic_lock`. Im Zustand ERROR steht
nur links das ✕ (Aufnahme verwerfen); die Mikro-Taste sendet schon beim Aufsetzen dieselbe Aufnahme
erneut, die Verlauf-Taste ist solange weg (sie läge unter dem ✕).

**A11y (§5.6):** Die Mikro-Taste hat zusätzlich zum `OnTouchListener` einen `OnClickListener` —
mit TalkBack kommt Gedrückthalten nicht an. Ein per Klick gestartetes Diktat geht sofort in den
festgestellten Zustand, sonst gäbe es nichts, was die Aufnahme beendet. Die `contentDescription`
der Taste folgt dem Zustand (`cd_mic*`).

Die Statuszeile bleibt `accessibilityLiveRegion="polite"` — **außer im festgestellten Zustand**:
dort schreibt der Sekunden-Ticker sie laufend neu, und jede Änderung einer Live-Region wird
vorgelesen. Das wäre eine Ansage pro Sekunde in das eigene Diktat hinein. Das Feststellen selbst
wird noch angesagt (der erste Tick läuft davor), danach schaltet der Dienst die Region auf `none`
und beim Verlassen zurück auf `polite`.

### 6.13 Sprachauftrag — Widget (W1w), Erweiterte Optionen (E7), Tutorial (T2), Notification (N2)

> **3.7.1:** „Erweiterte Optionen“ heißt „Erweitert“, das Widget „Sprach-Command“, Server-Felder und Tutorial sind umgezogen — siehe [§6.15](#615-nachtrag-371-pro-widgets).

| Key | Text |
|---|---|
| `widget_label` | Sprachauftrag |
| `widget_description` | Aufnehmen und als Auftrag an deinen eigenen Agenten schicken. |
| `widget_ready` | Tippen und sprechen |
| `widget_working` | Wird gesendet … |
| `widget_sent` | Gesendet |
| `widget_no_mic` | Mikrofon nicht erlaubt — tippen |
| `widget_off` | Sprachauftrag ist aus — tippen |
| `widget_silent` | Kein Ton aufgenommen (über `widget_error_retry`: „Kein Ton aufgenommen — tippen für erneuten Versuch“; auch mit Auto-Stopp, wenn nur Nullen ankamen) |
| `widget_too_short` | Zu kurz — länger sprechen |
| `widget_error_retry` | %1$s — tippen für erneuten Versuch |
| `cd_widget_ready` | Sprachauftrag aufnehmen |
| `cd_widget_recording` | Nimmt auf, %1$s — antippen zum Senden |
| `cd_widget_working` | Auftrag wird gesendet |
| `cd_widget_sent` | Auftrag gesendet |
| `cd_widget_error` | %1$s — antippen für erneuten Versuch |
| `cd_widget_no_mic` | Mikrofon nicht erlaubt — antippen, um es zu erlauben |
| `agent_channel` / `agent_notif_title` | Sprachauftrag |
| `agent_notif_recording` | Nimmt auf … |
| `agent_notif_stop` | Senden |
| `settings_group_agent` | Erweiterte Optionen |
| `settings_agent_sub` | Sprachauftrag an einen eigenen Agenten |
| `settings_agent_off` | Aus |
| `agent_card_task` / `agent_card_connection` / `agent_card_mic` / `agent_card_help` | Sprachauftrag / Verbindung / Mikrofon / Hilfe |
| `agent_enable` | Sprachauftrag aktivieren |
| `agent_enable_sub` | Ein Widget auf dem Startbildschirm nimmt auf und schickt den Auftrag an deinen Server. |
| `agent_url` | Server-Adresse |
| `agent_url_hint` | Adresse deiner Bridge, z. B. https://hermes-bridge.example.de |
| `agent_token` | Token |
| `agent_check` | Verbindung prüfen |
| `agent_privacy` | Transkript und Auftrag gehen an genau den Server, den du hier einträgst — sonst nirgendwohin. … |
| `agent_mic_missing` | Für den Sprachauftrag fehlt die Mikrofon-Berechtigung. |
| `agent_mic_allow` | Mikrofon erlauben |
| `agent_widget_hint` | Widget hinzufügen: Startbildschirm lange drücken → Widgets → WhisperLoom → „Sprachauftrag". |
| `agent_tutorial` / `agent_tutorial_sub` | Anleitung ansehen / Widget hinzufügen, Server eintragen, Auftrag sprechen |
| `widget_fgs_failed` | Aufnahme ließ sich nicht starten — App öffnen und erneut versuchen |
| `agent_card_pending` | Offener Auftrag |
| `agent_discard` / `agent_discard_sub` / `agent_discard_done` | Offenen Auftrag verwerfen / Ein Auftrag wartet noch auf den Versand. / Auftrag verworfen |
| `tutorial_agent_p1..p4_title/_body`, `tutorial_agent_img_*` | Die vier Tutorial-Seiten und ihre Bildbeschreibungen |

Farben des Widgets folgen den Zuständen des schwebenden Knopfs (§3.1): bereit
`loom_surfaceContainer`/`loom_primary`, nimmt auf `loom_recordingContainer`/`loom_recording`,
arbeitet `loom_secondaryContainer`/`loom_secondary`, gesendet `loom_successContainer`/`loom_success`,
Fehler und „Mikrofon nicht erlaubt" `loom_errorContainer`/`loom_error`.

Der gesamte Widget-Bereich ist EIN Tippziel mit `contentDescription` je Zustand; das Symbol selbst
ist `importantForAccessibility="no"`, damit TalkBack nicht zweimal liest.

**Jeder** Zustand hat eine Tippfläche — auch „arbeitet". Sichtbar passiert dort nichts (weder eine
zweite Aufnahme noch ein zweiter Versand); der Tipp sieht nur nach, ob zu dem Auftrag überhaupt noch
ein Job eingeplant ist, und reiht ihn nötigenfalls neu ein. Ohne das wäre „arbeitet" eine Sackgasse:
stirbt der Prozess zwischen dem Ablegen des Auftrags und dem Einreihen, gäbe es nie einen Job, und
die zuletzt gezeichnete Fläche bliebe für immer stehen. Den Ausstieg von Hand gibt es in E7
(„Offenen Auftrag verwerfen").

„Gesendet" fällt **nicht** nach einer Kurzzeit auf „bereit" zurück, sondern bleibt bis zum nächsten
Ereignis stehen: das Warten hätte im Worker stattfinden müssen, der Auftrag wäre so lange RUNNING
geblieben, und eine in diesem Fenster aufgenommene neue Aufnahme hätte `ExistingWorkPolicy.KEEP`
lautlos verworfen. Ein Tipp auf „gesendet" startet ohnehin eine neue Aufnahme.

Höchstdauer einer Aufnahme: 5 Minuten (`VoiceTaskService.MAX_DURATION_MS`). Start und Stopp sind zwei
getrennte Tipps — anders als Overlay und Tastatur hat dieser Weg kein natürliches Ende.

### 6.14 Widgets — Profile, Größen, Auto-Stopp, Profilwahl

> **3.7.1:** Server je Widget, Name unter der Kachel, Tabs „Widgets“/„Pro Widgets“, neue Texte — siehe [§6.15](#615-nachtrag-371-pro-widgets).

**Profile.** Jedes Widget zeigt ein Profil: Name (max. 24 Zeichen, leer = `widget_label`), Symbol
(22 eingebaute oder ein Galerie-Bild, rund zugeschnitten) und Auto-Stopp mit Sprechpause. Das
Standardprofil gibt es immer; es ist bearbeitbar, aber nicht löschbar, und fängt jedes verwaiste
Widget auf. Der Zustand bleibt global (eine Aufnahme zur Zeit, alle Widgets zeigen sie); Auto-Stopp
richtet sich nach dem Widget, das gestartet hat. Das Profil-Symbol erscheint nur in „bereit“ und
„Fehler“, sonst die Zustands-Symbole aus §6.13.

**Größen.** Frei ziehbar von 1×1 bis 4×2, platziert wird 2×2. Drei Varianten: ICON (nur Symbol, unter
120 dp Breite), ROW (Symbol links, Name und Status rechts, ab 48 dp Höhe), STACK (untereinander, ab
110 dp Höhe). Ab Android 12 wählt das System aus der Größen-Map, darunter die App aus den gemeldeten
Spannen.

**Auto-Stopp** (pro Profil, ab Werk aus): nach erkannter Sprache und einer Pause von Kurz 1,2 s /
Normal 2 s / Lang 3,5 s wird wie per Tipp gesendet; frühestens nach 1,5 s. 8 s ohne erkannte Sprache:
Aufnahme verwerfen, nichts senden, Fehler `widget_no_speech`. Tipp und 5-min-Notbremse wirken weiter.

**Einstieg E8 „Widgets“:** Hub-Zeile immer sichtbar (`ic_layers`, Unterzeile „2 Profile · 1 auf dem
Startbildschirm“), zweiter Einstieg aus E7 (`agent_widget_manage`). Ist der Sprachauftrag nicht
eingerichtet, steht oben `widgets_agent_off` mit Link zu E7. Karten: Profile · Auf dem Startbildschirm
(nur mit platzierten Widgets; Tipp öffnet die Profilwahl) · So geht’s.

**Profilwahl W1c** (`WidgetConfigActivity`, durchsichtig, nur ein Sheet über dem Startbildschirm;
`android:configure` + `widgetFeatures="reconfigurable"`, **ohne** `configuration_optional`):

- Platzieren mit nur dem Standardprofil: unsichtbar, das Widget landet sofort.
- Sonst Sheet `widget_config_title` mit der Profilliste und „Neues Profil“ (öffnet den Editor, danach
  ist das neue Profil vorgewählt). Ein Tipp auf ein Profil bestätigt. Wegwischen/Zurück = Abbruch,
  beim Platzieren wird das Widget dann nicht hinzugefügt.
- Neu konfigurieren (ab Android 12: Widget lange drücken → „Neu konfigurieren“) zeigt die Auswahl
  immer, vorgewählt ist das aktuelle Profil. Unter Android 12 startet die Auswahl bei jedem
  Hinzufügen; umstellen geht dort über E8.

| Key | Text |
|---|---|
| `settings_group_widgets` | Widgets |
| `widgets_sub_profiles` / `widgets_sub_placed` / `widgets_sub_none_placed` | %d Profil(e) / %d auf dem Startbildschirm / noch keins auf dem Startbildschirm |
| `widgets_agent_off` | Der Sprachauftrag ist aus. Die Widgets nehmen erst auf, wenn er unter „Erweiterte Optionen“ eingerichtet ist. |
| `widgets_card_profiles` / `widgets_card_placed` / `widgets_card_help` | Profile / Auf dem Startbildschirm / So geht’s |
| `widgets_add_profile` | Neues Profil |
| `widgets_placed_row` / `widgets_placed_sub` | Widget %1$d · %2$s / Tippen, um das Profil zu wechseln |
| `widgets_help_size` | Größe ändern: Widget lange drücken und an den Rändern ziehen. … |
| `widgets_help_shared` | Alle Widgets zeigen dieselbe Aufnahme. Auto-Stopp richtet sich nach dem Widget, mit dem du gestartet hast. |
| `widget_config_title` | Welches Profil? |
| `widget_mode_toggle` / `widget_mode_autostop` | Tippen startet und stoppt / Stoppt nach Sprechpause · %1$s |
| `widget_profile_title` / `widget_profile_name` / `widget_profile_icon` | Profil bearbeiten / Name / Symbol |
| `widget_profile_gallery` / `widget_profile_remove_photo` / `widget_photo_failed` | Aus Galerie / Bild entfernen / Bild konnte nicht geladen werden. |
| `widget_profile_autostop` | Automatisch senden nach Sprechpause |
| `widget_profile_pause`, `widget_pause_short/normal/long` (+ `_sub`) | Sprechpause, Kurz / Normal / Lang |
| `widget_profile_language` / `widget_profile_language_app` | Sprache / Wie in der App (%1$s) — CTR-273: LoomDropdown nach den Claude-Optionen, „Wie in der App" + Prefs.LANGUAGES, gespeichert als `WidgetProfile.language` (`""` = wie App) |
| `widget_profile_delete` / `widget_profile_delete_confirm` | Profil löschen / %1$d Widget(s) zeigt/zeigen danach „%2$s“. |
| `widget_no_speech` | Nichts gehört (über `widget_error_retry`: „Nichts gehört — tippen für erneuten Versuch“) |
| `cd_widget_named` | %1$s: %2$s (Profilname: Zustand) |
| `widget_icon_*` | TalkBack-Namen der 22 Symbole |

### 6.15 Nachtrag 3.7.1: Pro Widgets

Ergänzt §1.1, §2.3, §2.8, §6.13, §6.14 und §8.1; wo sie widersprechen, gilt dieser Abschnitt.
Nutzer-Sicht: `docs/ANLEITUNG.md` Kapitel 13.

**Begriffe.** „Erweiterte Optionen“ → **„Erweitert“** (Ort zum Freischalten der Pro-/Entwickler-Funktionen) ·
Schalter „Sprachauftrag aktivieren“ → **„Pro Widgets“** · Widget „Sprachauftrag“ → **„Sprach-Command“**, das
Konzept heißt „Sprach-Command-Widget“ · ein Profil heißt im UI „Widget“ (Code weiter `WidgetProfile`),
„Widget-Profil“ nur bei der Zuordnung · „Auftrag“ bleibt.

**Code-Struktur.** `agent/WidgetKind.kt`: `Tier { NORMAL, PRO }` und `WidgetKind(key, tier, title,
description, icon)` mit `VOICE_COMMAND("voice_command", PRO)`; gespeichert wird `key`. `ProFeature`
(`WIDGETS`, `PROMPT`) mit `Prefs.isEnabled/setEnabled`; E7 und die Hub-Unterzeile iterieren `ProFeature.entries`.

**Screens.**
- **E (Hub)** in vier Gruppen mit `SectionHeader` (labelLarge, primary, Großbuchstaben, `heading()`):
  GRUNDLAGEN (E1, E4, E2) · BEDIENUNG (E3, E8) · PRO (E7) · INFO (E5, E6); letzte Zeile je Gruppe ohne
  Trenner. Unterzeilen: E8 „n Pro Widget(s) · …“ bzw. `widgets_sub_normal_soon`; E7 aktive
  `ProFeature.hubLabel`s mit „ · “ oder `settings_agent_off`.
- **E7 „Erweitert“** (`AdvancedScreen`, `Screen.Advanced`, Key `advanced`, `agent` bleibt Alias):
  `GuideHeader(ill_pro_features)` + Karte `advanced_card_features` mit je `ProFeature` einer `SwitchRow`;
  bei Pro Widgets an: `advanced_manage_widgets` → E8 Tab Pro, `advanced_tutorial` → T2. Keine Server-
  oder Mikrofon-Karte mehr; die Karte „Offener Auftrag“ (`agent_card_pending`, wie im Pro-Tab) nur bei
  Pro Widgets aus mit wartendem Auftrag — sonst ließe er sich nirgends verwerfen.
- **E8 Widgets** (`Screen.Widgets(tab, edit)`, Encoding `widgets:<tab>:<edit>`, `WidgetTab { NORMAL, PRO }`):
  Pro Widgets aus → keine Tabs, nur Normal-Inhalt (`GuideHeader(ill_widgets_normal)`, InfoCard
  `widgets_pro_unlock` mit Button → E7). Pro an → `PrimaryTabRow` „Widgets“ | „Pro Widgets“ (Start: Pro;
  der Tab steht im Back-Stack). Pro-Tab: `GuideHeader(ill_pro_widgets)` · Mikrofon (nur ohne Erlaubnis,
  Disclosure vor dem Systemdialog) · Offener Auftrag (nur mit Auftrag) · „Neues Pro Widget“ (je
  `WidgetKind.of(PRO)`) · „Deine Pro Widgets“ (Host · Modus bzw. `widgets_server_missing` als Warnung) ·
  „Auf dem Startbildschirm“ · Hilfe. `edit` öffnet den Editor einmalig.
- **Editor „Widget bearbeiten“** (`WidgetProfileSheet`): Name (Pflicht, leer → `isError` +
  `widget_profile_name_missing`, gespeichert nur ein nicht-leerer Name) · `widget_profile_show_name` ·
  Server (nur `VOICE_COMMAND`: `agent_url`, `agent_token`, `agent_check`, `agent_privacy`) · Symbol ·
  Auto-Stopp · Löschen (verwirft einen offenen Auftrag dieses Widgets).
- **W1c** `widget_config_title` „Welches Widget-Profil?“: nur `VOICE_COMMAND`-Profile, bei Pro aus InfoCard
  `widget_config_pro_off`; „Neues Widget-Profil“.
- **T2** Tutorial „Pro Widgets“ (`TutorialKind.PRO_WIDGETS`, Key `agent`, Flag `agent_tutorial_seen`):
  6 Seiten `tutorial_pro_p1..p6` (freischalten · anlegen · Server · platzieren · aufnehmen · Antwort).
- **E5 Hilfe**: 8 Abschnitte, jeder beginnt mit `GuideHeader` + Kurztext; neu Abschnitt 6 „Widgets &
  Pro Widgets“ (`help_widgets_*`, ic_layers); Datenschutz = 7, Probleme = 8.
- **W** Assistent: Schritt-Illustration (`GuideHeader`, max. 140 dp) statt 72-dp-Icon-Kreis. **E3**: Karte
  „Kurzanleitung“ zuerst, mit `ill_tutorial_button`.

**Anleitungsbilder** `res/drawable/ill_*.xml` (320 × 240, Vektor, nur `loom_*`-Farben), je mit Bildtext
`img_<name>` (≤ 120 Zeichen); Komponente `ui/components/Guide.kt` `GuideHeader(image, imageText, modifier,
text)`: Bild max. 168 dp hoch, Text bodyMedium onSurfaceVariant.

**W1w Widget.** Jedes Layout (STACK, ROW, ICON, Preview) = Kachel `widget_tile` (Hintergrund, Symbol,
Status) + Name `widget_name` darunter (12 sp, eine Zeile, `loom_onSurface`, Schatten `loom_labelShadow`),
je Widget abschaltbar (`showName`). Idealgrößen ICON 40 × 58, ROW 120 × 48, STACK 120 × 110 dp. Neuer
Zustand **NO_SERVER**: Hintergrund wie bereit, `ic_dns` in `loom_outline`, `widget_no_server`. Ruhezustand
je Widget (aus → kein Mikrofon → laufender Auftrag → kein Server → bereit); aktive Zustände zeigen alle.
Tipp-Ziele: Pro aus → E7, kein Mikrofon → E8 Tab Pro, kein Server → Editor dieses Widgets, sonst E8 Tab Pro
(auch die Aufnahme-Notification). Erneut senden (Fehler mit offenem Auftrag, egal auf welchem Widget)
prüft das Widget des Auftrags wie der Worker: gelöscht → verwerfen und neu aufnehmen, Pro aus → E7, ohne
Server → dessen Editor, sonst senden. Routen `AppNav.ROUTE_ADVANCED = "advanced"` (Alias `agent`),
`ROUTE_WIDGETS = "widgets"` mit Extra `profile`.

**Daten.** `WidgetProfile` neu `kind`, `showName` (true), `serverUrl`, `serverToken` in
`whisperloom_widgets.xml` (backup-ausgeschlossen; `toString()` maskiert das Token). Prefs `agent_url` /
`agent_token` entfallen: `WidgetProfileStore.migrateLegacyServer` kopiert sie beim App-Start einmalig in
jedes Profil ohne Server und löscht sie danach. `agent_enabled` bleibt der Key von „Pro Widgets“
(`Prefs.proWidgetsEnabled`). `VoiceTaskStore` neu `profile_id`: der Auftrag geht an den Server seines
Widgets; fehlt das Widget, wird er verworfen, nie umgeleitet.

| Key | Text |
|---|---|
| `settings_section_basics` / `_controls` / `_pro` / `_info` | Grundlagen / Bedienung / Pro / Info (angezeigt in Großbuchstaben) |
| `settings_group_advanced` | Erweitert (ersetzt `settings_group_agent`) |
| `advanced_intro` | Pro-Funktionen für Entwickler und Bastler. Für das normale Diktieren brauchst du hier nichts. |
| `advanced_card_features` / `advanced_manage_widgets` / `advanced_tutorial` | Pro-Funktionen / Pro Widgets verwalten / Anleitung Pro Widgets |
| `pro_widgets` / `pro_widgets_sub` / `pro_widgets_hub` | Pro Widgets / Blendet im Widget-Menü den Tab „Pro Widgets“ ein: Sprach-Command-Widgets mit eigenem Server. / Pro Widgets |
| `prompt_enable_sub` | Zusätzliche Stufe in Tastatur und Einstellungen → Text: formt ein Diktat zu einem gegliederten Prompt für KI-Assistenten wie ChatGPT oder Claude. |
| `kind_voice_command` / `kind_voice_command_sub` | Sprach-Command-Widget / Sprechen und an deinen Server schicken |
| `widget_label` / `widget_description` | Sprach-Command / Pro Widget: sprechen und als Auftrag an deinen eigenen Server schicken. |
| `widget_off` / `widget_no_server` / `cd_widget_no_server` | Pro Widgets aus — tippen / Server fehlt — tippen / Server fehlt. Tippen, um ihn einzutragen. |
| `cd_widget_ready` | Auftrag aufnehmen (TalkBack stellt den Widget-Namen voran: „Einkauf: Auftrag aufnehmen“) |
| `agent_channel` / `agent_notif_title` | Pro Widgets / Sprach-Command (Kanal-ID `whisperloom_agent` bleibt) |
| `widget_task_profile_gone` / `widget_task_pro_off` / `widget_task_no_server` | Widget gelöscht — Auftrag verworfen / Pro Widgets sind aus / Server fehlt im Widget „%1$s“ (über `widget_error_retry`) |
| `widgets_sub_profiles` / `widgets_sub_normal_soon` | %d Pro Widget(s) / Normale Widgets folgen bald |
| `widgets_tab_normal` / `widgets_tab_pro` | Widgets / Pro Widgets |
| `widgets_normal_soon` / `widgets_pro_unlock` / `widgets_pro_intro` | Normale Widgets für den Startbildschirm kommen mit einem späteren Update. / Für Entwickler: Pro Widgets lassen sich unter „Erweitert“ freischalten. / Sprach-Command-Widgets nehmen auf und schicken den Text an deinen eigenen Server. … |
| `widgets_card_new_pro` / `widgets_card_pro` / `widgets_server_missing` / `widgets_card_help` | Neues Pro Widget / Deine Pro Widgets / Server fehlt / Hilfe |
| `widgets_add_profile` / `widget_config_title` / `widget_config_pro_off` | Neues Widget-Profil / Welches Widget-Profil? / Pro Widgets sind aus. In der App unter Einstellungen → Erweitert einschalten. |
| `widget_profile_title` / `widget_profile_default_name` | Widget bearbeiten / Sprach-Command %d |
| `widget_profile_name_sub` / `widget_profile_name_missing` / `widget_profile_show_name` / `widget_profile_server` | Steht unter dem Widget auf dem Startbildschirm. / Jedes Widget braucht einen Namen. / Name unter dem Widget anzeigen / Server |
| `widget_profile_delete` / `widget_profile_delete_unused` | Widget löschen / Es liegt gerade nicht auf dem Startbildschirm. |
| `agent_mic_missing` / `agent_privacy` / `agent_widget_hint` / `agent_tutorial_sub` | Für Pro Widgets fehlt die Mikrofon-Berechtigung. / Der Auftrag geht nur an den Server dieses Widgets. Erkennung und Textverbesserung laufen wie beim Diktat über die eingestellten Anbieter. / Widget platzieren: … → „Sprach-Command“. / Widget anlegen, Server eintragen, Auftrag sprechen |
| `agent_url_hint` | Adresse deiner Bridge, ohne /v1/task (Platzhalter im Feld: `https://bridge.example.de`) |
| `help_widgets_title` / `_intro` / `_unlock` / `_create` / `_server` / `_place` / `_open` | Hilfe-Abschnitt 6 „Widgets & Pro Widgets“ |
| `help_s1_intro` … `help_s4_intro`, `help_s6_intro`, `help_s7_intro` | Kurztexte unter den Hilfe-Bildern |
| `tutorial_pro_p1..p6_title` / `_body` | Die sechs Seiten von T2 (ersetzt `tutorial_agent_p1..p4`) |
| `img_*` | Bildtexte der Illustrationen `ill_*` (ersetzt `tutorial_agent_img_*`); Hilfe 4 „Eigener Server“ hat `ill_help_server` / `img_help_server`, `ill_agent_server` bleibt im Tutorial T2 |

Entfallen: `settings_group_agent`, `settings_agent_sub`, `agent_card_task` / `_connection` / `_help`,
`agent_enable` / `_sub`, `widgets_agent_off`, `widgets_card_profiles`, `agent_widget_manage`, `prompt_card`,
`tutorial_agent_*`. Kein UI-Text trägt mehr den alten Namen „Sprachauftrag“.

### 6.16 Nachtrag 3.8.0: ElevenLabs und Modelle vom Server

Ergänzt §6.5, §6.6, §6.9, §6.15 (E7) und §8.1/§8.2; wo sie widersprechen, gilt dieser Abschnitt.
Nutzer-Sicht: `docs/ANLEITUNG.md` 7.1, 7.4, 7.6, 8.2, 8.4.

**ElevenLabs (Scribe).** Katalog-Eintrag `elevenlabs` direkt nach Mistral, nur Erkennung (`ApiStyle.ELEVENLABS`,
Baustein `api/ElevenLabsStt.kt`), Modelle `scribe_v2` (Voreinstellung) und `scribe_v2_medical`. E1: Vokabular-
Hinweis `rec_context_keyterms` statt `pref_api_prompt_info`. E2: Ist der Erkennungs-Anbieter ein reiner
Erkennungs-Anbieter (ElevenLabs, Together, DeepInfra) und „Eigenen Zugang verwenden“ aus, zeigt die Zugangs-Karte
InfoCard `text_no_llm` (Warnfarben) mit Button `text_add_access`, kein Modellfeld, `text_test` gesperrt.
Test-Chip neu `err_402`. Hilfe E5 Abschnitt 3 listet ElevenLabs automatisch über `keyUrl` (`help_key_elevenlabs`).

**Modelle vom Server (Pro).** `ProFeature.SERVER_MODELS` (Pref `pro_server_models`, ab Werk aus) als dritter
Schalter in E7; Hub-Label = Titel. An: Das Modellfeld in E1/Schritt 2a und E2 (auch bei „wie Erkennung“, jeder
Anbieter inkl. Eigener Server und Ollama) wird `LoomPickerField` (Optik `LoomDropdown`, Tag `picker:<Label>`) und
öffnet `ModelPickerSheet` (`LoomSheet(scroll = false)`, eigene LazyColumn): Suchfeld `models_search` · gewähltes
Modell ohne Listenplatz markiert ganz oben · „Empfohlen“ (`models_recommended`, Katalog mit Notiz; nicht mehr
gelistete Empfehlung in Warnfarbe mit `models_stale` — nicht bei ElevenLabs, nicht bei leerer Liste) · „Vom
Server · Stand <Datum>“ (`models_server`, `DateFormat.SHORT`; leere Liste → `models_none`) · Fußzeile
`rec_model_custom` / `common_close`. Darunter `LoadModelsButton` `models_refresh` (ic_refresh, beim Laden
`models_loading`) mit Snackbar `models_count` / `models_none` / `models_load_failed`. Beim Öffnen stilles
Nachladen (700 ms, nie solange das Adressfeld den Fokus hat, siehe `ServerKey`; nur wenn die Liste fehlt oder älter als 24 h ist und der Key, falls nötig, da ist; Fehler
stumm). Aus: Dropdown wie bisher; Ollama lädt weiter bei jedem Öffnen, Knopf `text_ollama_load_models`
(ic_download_for_offline), leere Liste → `text_ollama_no_models`. Hilfe E5 Abschnitt 6 nennt die Funktion mit
`help_widgets_models` (ic_refresh), weil dort „Erweitert“ erklärt wird.

**Daten.** Geladene Listen in eigener Prefs-Datei `whisperloom_models` (`ModelCache`, backup-ausgeschlossen),
Schlüssel `<providerId>|<stt|llm>|<baseUrl>`, Wert `{fetchedAt, models[]}` — nie Keys.

| Key | Text |
|---|---|
| `provider_elevenlabs` | ElevenLabs (Scribe) |
| `help_key_elevenlabs` | elevenlabs.io registrieren → Settings → API Keys → Create API Key, Berechtigung „Speech to Text“ erlauben. Scribe v2 ≈ 0,22 $/h. |
| `rec_context_keyterms` | Geht als Schlüsselbegriffe an ElevenLabs und hilft bei Eigennamen und Fachwörtern. Vokabular kostet bei ElevenLabs etwa 20 % Aufpreis. |
| `text_no_llm` | %1$s erkennt nur Sprache und bietet keine Textverbesserung. |
| `err_402` | Guthaben aufgebraucht (402) — beim Anbieter aufladen |
| `pro_server_models` / `pro_server_models_sub` | Modelle vom Server / Lädt bei jedem Anbieter die aktuelle Modell-Liste – für Erkennung und Textverbesserung. |
| `models_pick` / `models_search` / `models_server` / `models_stale` | Modell wählen / Modell suchen / Vom Server · Stand %1$s / nicht mehr gelistet |
| `models_refresh` / `models_loading` / `models_none` / `models_load_failed` | Modelle aktualisieren / Lade Modelle … / Keine passenden Modelle gefunden. / Modelle nicht geladen: %1$s |
| `models_count` (Plural) | %d Modell gefunden / %d Modelle gefunden |
| `text_ollama_cloud_note` | Modelle laufen auf ollama.com. Den Key legst du unter ollama.com/settings/keys an. Weitere Modelle lädt der Knopf unter dem Feld „Modell“ vom Server. (stimmt mit und ohne Pro) |
| `help_widgets_models` | Auch unter Erweitert: „Modelle vom Server“ – das Modell wählst du dann aus der aktuellen Liste des Anbieters, nicht nur aus den Empfehlungen. |

Entfallen: `text_ollama_loading`, `text_ollama_models_found`, `text_ollama_models_failed` (gleicher Text jetzt
`models_loading`, `models_count`, `models_load_failed`).

### 6.17 Nachtrag: Patchnotes (P)

Ergänzt §1.1, §2.1 (H), §2.3 (E6) und §2.8 (E5); wo sie widersprechen, gilt dieser Abschnitt.
Nutzer-Sicht: `docs/ANLEITUNG.md` 2.4 und „Der Startbildschirm“.

**Inhalt.** `CHANGELOG.md` und `fastlane/metadata/android/de-DE/changelogs/<versionCode>.txt` sind App-Inhalt:
Gradle kopiert sie beim Build nach `assets/patchnotes/` (Task `copy<Variant>PatchnotesAssets`, nicht in
`src/main/assets`). `ui/patchnotes/PatchnotesParser.kt` liest sie (reines Kotlin, `[Unreleased]` und `### Technik`
werden nicht angezeigt), `PatchnotesInline.kt` setzt fett, `Code` und Links (https) als `AnnotatedString`.

**Einstiege (?).** `VersionWithPatchnotes` = Versionstext + `IconButton` (48 dp) mit `ic_help` in primary,
contentDescription `cd_patchnotes`:
- **H:** Fußzeile wird `FlowRow` (zentriert, bricht bei 360 dp um): Version mit (?) · „Einrichtung erneut öffnen“.
  Der Trenner „·“ entfällt.
- **E5:** Fußzeile, Version mit (?).
- **E6:** `about_version` (titleMedium) mit (?) 20 dp; schließt das Sheet und öffnet P, Zurück führt in den Hub.
- Die Hub-Zeile „Über WhisperLoom“ bekommt **kein** (?): die ganze Zeile ist schon klickbar.

**Screen P.** `DetailScaffold` + `LazyColumn` ohne Seitenpadding (wie der Hub), Karten 20 dp seitlich:
- **Hero** (`SectionCard`, `HeroShape`): 56-dp-Kreis primaryContainer mit `ic_auto_fix_high`, Kicker
  `patchnotes_kicker`, Version in displaySmall primary; Kopf als eine Überschrift `patchnotes_cd_hero`. Darunter
  Chip `patchnotes_installed` (successContainer, nur bei der installierten Version) und Datum „d. MMMM yyyy“,
  Tagline, `patchnotes_highlights` mit nummerierten Highlights (Kicker: Neu primary, Pro tertiary, Behoben
  success). `TextButton` `patchnotes_show_all` / `patchnotes_show_less` mit `ic_expand_more` (180°) klappt alle
  Details auf. Ohne Highlights stehen die Details direkt da.
- **Frühere Versionen** (`SectionHeader`, ab Major 3) und **Vor Version 3** (mit `patchnotes_legacy_hint`): je
  eine Karte, Zeile = `LoomRow` `patchnotes_version`, Unterzeile „Datum · Teaser“ (max. 2 Zeilen), Überschrift,
  Zustand `patchnotes_state_expanded`/`_collapsed`; aufgeklappt die Details.
- **Details:** Intro, je Kategorie ein Kopf (32-dp-Kreis, Label, Anzahl; TalkBack „Neu, 1 Punkt“, Überschrift)
  und die Punkte (6-dp-Punkt in der Akzentfarbe, Lead titleSmall, Text bodyMedium, Unterpunkte mit „–“).
- **Ganz unten** `LinkRow` `patchnotes_github` / `patchnotes_github_sub` auf `CHANGELOG.md` bei GitHub.
- **Fehlen die Assets:** `OutlinedSection` mit `patchnotes_unavailable_title`, `_body` und Button
  `patchnotes_unavailable_action` (tonal, `ic_open_in_new`).

**Kategorie-Rollen** (nie nur Farbe: immer Icon und Text):

| Kategorie | Label | Icon | Akzent | Container / on |
|---|---|---|---|---|
| Hinzugefügt | `patchnotes_cat_added` | `ic_add` | primary | primaryContainer / onPrimaryContainer |
| Geändert | `patchnotes_cat_changed` | `ic_refresh` | secondary | secondaryContainer / onSecondaryContainer |
| Behoben | `patchnotes_cat_fixed` | `ic_build` | success | successContainer / onSuccessContainer |
| Sicherheit | `patchnotes_cat_security` | `ic_lock` | tertiary | tertiaryContainer / onTertiaryContainer |
| Entfernt | `patchnotes_cat_removed` | `ic_remove_circle_outline` | onSurfaceVariant | surfaceContainerHigh / onSurfaceVariant |
| Bekannte Punkte | `patchnotes_cat_known` | `ic_warning` | warning | warningContainer / onWarningContainer |
| anderer Titel | Originaltitel | `ic_info` | onSurfaceVariant | surfaceContainerHigh / onSurfaceVariant |
| Technik | — ausgeblendet, zählt nicht mit, steht auf GitHub | | | |

| Key | Text |
|---|---|
| `patchnotes_title` / `cd_patchnotes` | Patchnotes / Patchnotes anzeigen |
| `patchnotes_kicker` / `patchnotes_cd_hero` | Was ist neu / Was ist neu in Version %1$s |
| `patchnotes_installed` / `patchnotes_version` / `patchnotes_highlights` | Installiert / Version %1$s / Das Wichtigste |
| `patchnotes_show_all` (Plural) / `patchnotes_show_less` | Die Änderung im Detail · Alle %1$d Änderungen im Detail / Weniger anzeigen |
| `patchnotes_state_expanded` / `_collapsed` | aufgeklappt / zugeklappt |
| `patchnotes_earlier` / `patchnotes_legacy` | Frühere Versionen / Vor Version 3 |
| `patchnotes_legacy_hint` | Die erste App-Generation – manches gibt es so nicht mehr. |
| `patchnotes_cat_added/changed/fixed/security/removed/known` | Neu · Geändert · Behoben · Sicherheit · Entfernt · Bekannte Punkte |
| `patchnotes_entries` (Plural) | %d Punkt / %d Punkte |
| `patchnotes_only_tech` | Nur technische Änderungen – Details auf GitHub. |
| `patchnotes_github` / `_sub` | Vollständiges Changelog / Auf GitHub, mit technischen Details |
| `patchnotes_unavailable_title` | Patchnotes nicht verfügbar |
| `patchnotes_unavailable_body` | In dieser App-Version fehlen die Patchnotes. Alle Änderungen stehen auf GitHub. |
| `patchnotes_unavailable_action` | Auf GitHub ansehen |

### 6.18 Nachtrag 3.8.5: Lokales Textmodell

Ergänzt §2.1 (H), §2.2 (W2b), §2.4 (E1), §2.5 (E2), §2.7 (E4), §2.9 (S), §5 (V1, V2) und §6.5/§6.6/§6.8; wo sie widersprechen, gilt dieser
Abschnitt. Kein neuer Screen, keine neue Navigationsebene. Nutzer-Sicht: `docs/ANLEITUNG.md` 3 (Schritt 2b), 8.2, 9.6,
**9.7**, 11. Verbindliche Fassung der Logik: `RefineDecision` (Entscheidungstabelle, `localModelMissing`, `stagesReady`).

- **E4:** `SectionHeader` `models_section_stt` (wie bisher) und `models_section_llm` mit `models_llm_intro`, Pflichtkarte,
  `ModelListSection(text = true)` (Gemma 4 E2B/E4B als `ModelRow`, unter 8 GB E4B gedimmt `models_too_big`),
  `models_llm_source`. Speicherzeile zählt beide Arten samt Cache.
- **E2:** Karte `text_card_offline` (ic_offline_bolt, tertiary) zwischen „Geteilte Sprachnachrichten“ und
  `text_card_access` (neuer Titel „Online-Zugang für die Textverbesserung“): Modellzeile (`text_local_loaded` + Ändern
  bzw. `text_local_none` + Laden), `text_rule_title`, Radio `text_rule_local/_online_local/_skip` mit `_sub`.
  Offline ohne eigenen Zugang ersetzt `OfflineAccessNote` (`text_access_offline_*`) den früheren `text_needs_online`.
- **Pflichtkarte** `LocalModelRequiredCard` (warningContainer, `local_missing_title/_body`, Knöpfe `local_missing_skip`
  und `local_missing_load`): E1 bei Offline, E4 Abschnitt Textverbesserung, E2 statt der Modellzeile, W2b statt der
  Wahlkarten. Kein Dialog (§1.3: Dialoge nur für destruktive Aktionen und Netz-Entscheidungen).
- **H:** Status-Zeile `home_val_refine_local/_online_local/_skip_offline/_local_missing` (nur Letzteres warning),
  Banner `TEXT_MODEL` (Priorität A11Y > MODEL > TEXT_MODEL > NOTIF) `home_banner_text_model` → E2. **E:** Hub-Unterzeile
  Text mit `settings_rule_offline_*`.
- **W2b:** `setup_s2b_body` neu, darunter `setup_s2b_text_title` und zwei `EngineOption`-Karten `setup_s2b_local` /
  `setup_s2b_skip`; Weiter erst nach Whisper-Modell und Wahl (`setup_s2b_text_open`), Download im Hintergrund
  (`setup_s2b_text_bg`). `isSetUp` hängt nicht davon ab.
- **V1/V2:** Phase Textverbesserung sichtbar (`float_refining`, `cd_bubble_refining`, `kb_refining`, `cd_mic_refining`),
  Tipp = ohne KI einfügen. V2 Stufenleiste: offline nach Regel bereit, sonst `kb_refine_needs_local` → E4.
- **S:** `share_refining_local`, `share_refine_local_fallback`.

### 6.19 Nachtrag 3.9.0: Neuordnung, Stufen-Seiten, Pause, Verlauf

Ergänzt §2.1 (H), §2.3 (E), §2.5 (E2, ersetzt), §2.6 (E3), §2.7 (E4), §5.3 (V2) und §6.4–§6.8, §6.12; wo sie widersprechen,
gilt dieser Abschnitt. Nutzer-Sicht: `docs/ANLEITUNG.md` 3, 5.3, **8**, **11**, 12. Herleitung: Plan „Pause, Stufen-Einstellungen,
Neuordnung, Verlauf“ (2026-10-08, außerhalb des Repos).

- **E (Hub):** Gruppen nach Gegenständen: `settings_section_text` (Textverbesserung, Wörterbuch & Regeln) ·
  `settings_section_models` (Spracherkennung, KI-Zugang, Offline-Modelle) · `settings_section_controls` (Knopf & Tastatur,
  Widgets) · `settings_section_history` (Verlauf) · Pro · Info. Unterzeile = aktueller Wert, Zeilenname = Seitentitel.
  Alte Schlüssel bildet `Screen.decode` ab (`text` → Refine, `text-page:access|offline|rules|dictation|share`).
- **E2 Textverbesserung** (`Screen.Refine`, ersetzt Text-Hub und Text › Diktat/Sprachnachrichten): Karten „Beim Diktieren“ und
  „Bei geteilten Sprachnachrichten“ mit je einer `StageRow` pro Stufe; unter dem Diktat Kostenzeile und Link Wörterbuch &
  Regeln; nur bei `offlineSupported` die Zeile „Bei Offline-Erkennung“ → E4. Die Schalter „Lesbarer glätten“,
  „Füllwörter intelligent“ und „Automatische Absätze“ entfallen.
- **StageRow** (`ui/components/StageRow.kt`): zwei Ziele. Tipp auf den Punkt wählt die Stufe, Tipp auf die Zeile öffnet ihre
  Einstellungen (erkennbar am ›). Die Zone um den Punkt ist eine eigene `selectable`-Fläche (72 dp × volle Zeilenhöhe,
  `RadioButton(onClick = null)` darin, begrenzte Ripple), ohne sichtbare Tönung; die Zeile ist eine Schaltfläche
  „Einstellungen öffnen“. Auch „Aus“ hat beide Ziele und eine eigene kleine Seite. Listeninfo für TalkBack selbst gesetzt
  (`stageList`/`stageListItem`). Die Schnellwahl der Tastatur (V2) bleibt unverändert.
- **Stufen-Seite** (`Screen.Stage(stage, way)`, Schlüssel `stage:<stufe>:<weg>`, `StageScreen`): oben Karte des Wegs mit
  Kurzbeschreibung und „Beim Diktat/Bei Sprachnachrichten aktiv“ bzw. „Für … verwenden“. Diktat: Glätten Bereinigung
  (`stage_cleanup_plain|clean|readable`) + Absätze + Modell · Verschönern Absätze + Modell · Zusammenfassen Form
  (`stage_form_auto|prose`) + Modell · Prompt Modell · Aus feste Regeln mit Link. Sprachnachrichten: eigene Bereinigung bzw.
  Form, Absätze nur als Hinweis (immer gegliedert), Modell als „Wie beim Diktat · …“ mit Link zur Diktat-Seite (ein Satz
  Stufen-Modelle für beide Wege), kein Prompt.
- **Wörterbuch & Regeln** (`Screen.Dictionary`): Karte „Wörterbuch“ (Vokabular, bisher E1) und „Feste Regeln“ (Füllwörter
  mit Liste, immer bedienbar; Groß-Schreibung). „Leerzeichen nach Diktat“ → E3 Karte „Einfügen“. **KI-Zugang**
  (`Screen.LlmAccess`): Zugangskarte wie bisher, darunter die Übersicht „Modell je Stufe“, Zeilen → Stufen-Seite Diktat.
  **E4:** Karte „Textverbesserung bei Offline-Erkennung“ unter den Textmodellen (E2-Karte Offline-Erkennung entfällt).
  **E3:** oben Schwebender Knopf (Textausgabe antippbar), Diktat-Tastatur, Einfügen; unten Berechtigungen.
- **V2 Pause:** Nur im festgestellten Zustand ist die Mikro-Taste Pause (`ic_pause`) bzw. Weiter (Mikrofon); Senden nur über
  ➤ (der frühere Tipp aufs Mikro = senden entfällt). Status `kb_locked`/`kb_paused`, in der Pause Pegelband und Uhr still,
  Zauberstab verborgen. TalkBack: `cd_mic_locked`/`cd_mic_paused`, Aktionen `cd_kb_send`/`cd_kb_discard` an der Mikro-Taste.
  Globus gesperrt, solange ein Diktat offen ist (`cd_kb_switch_blocked`, Tipp → `kb_finish_first`). Online: `kb_long` ab
  10 min, bei 12 min Auto-Pause `kb_capped`, Weiter gesperrt. `BubbleState` bleibt bei vier Werten (`DictationSession` hält
  NONE/HOLDING/LOCKED/PAUSED). Feld weg beim Einfügen: Ruhe-Status `kb_only_in_history`.
- **Verlauf (neu):** Einstiege H-Titelleiste (`ic_history`, `home_cd_history`, vor ? und ⚙) und Hub-Zeile („An · 12 von 50“ /
  „Aus“), beide → Liste. Liste (`Screen.History`): klassische Detailseite, Abschnitte Heute/Gestern/Datum, Zeile = Ursprung in
  bis zu drei Zeilen, `history_meta`, Etikett der Stufe bzw. `history_failed`; Wischen löscht mit Snackbar „Rückgängig“,
  TalkBack-Aktion Löschen; ⋮ Verlauf-Einstellungen / Alle löschen; Leer- und Aus-Zustand. Eintrag (`HistoryDetail`): Aufbau des
  Sprachnachrichten-Fensters (Kopfkarte, Chips Ursprung + Fassungen, markierbarer Text, Hinweiszeile, beim Ursprung
  „Füllwörter ausblenden“), untere Leiste Kopieren / „Andere Stufe …“ (Sheet `StageSheet`: Glätten mit Bereinigungen,
  „Weitere Stufen“, „vorhanden“), ✎ → Bearbeiten (`HistoryEdit`, Vollbild-Dialog, Speichern, Rückgängig/Wiederholen,
  Kopieren/Teilen, Rückfrage beim Verwerfen), ⋮ Teilen/Löschen. Verlauf-Einstellungen (`HistorySettings`): Speichern
  an/aus (aus löscht nach Rückfrage), Größe 10–500 (Rückfrage beim Verkleinern), Alle löschen, Hinweis „nur auf diesem
  Gerät“. Untere Aktionsleiste stapelt die Knöpfe bei großer Schrift.

---

### 6.20 Nachtrag 3.9.5: Einstellungen in drei Gruppen, Unterseiten statt Hub-Zeilen

Ergänzt §2.1 (H), §2.3 (E), §2.4 (E1), §2.5/§6.19 (E2), §2.7 (E4, entfällt), §6.15 (E7) und §1.2; wo sie widersprechen, gilt dieser Abschnitt.
Nutzer-Sicht: `docs/ANLEITUNG.md` 3, 8, 9.3, 9.7, 14.2. Herleitung: Usability-Analyse 2026-10-28 am Stand 3.9.1 (Emulator-Screenshots):
sechs Gruppen mit zwei Ein-Zeilen-Gruppen (VERLAUF, PRO) und einer Platzhalter-Zeile (Widgets); ein Thema auf drei bis vier Hub-Seiten
verteilt (Textverbesserung = Textverbesserung + KI-Zugang + Offline-Modelle + Wörterbuch; Spracherkennung = Spracherkennung + Offline-Modelle
mit doppeltem Engine-Umschalter); „KI-Zugang" als Hub-Zeile für Standardnutzer („wie Erkennung") eine fast leere Seite; Gruppierung nach
Gegenständen („Modelle & Zugänge") verlangt Architekturwissen (STT- vs. LLM-Zugang vs. Offline-Modell).

- **E (Hub):** drei Gruppen nach Tätigkeit: `settings_section_speech` SPRACHE & TEXT (Spracherkennung → E1, Textverbesserung → E2, Wörterbuch &
  Regeln) · `settings_section_controls` BEDIENUNG (Knopf & Tastatur → E3; Widgets → E8 nur bei `proWidgetsEnabled`, sonst keine Zeile — Abweichung
  von der Entscheidung 2026-09-30 „immer sichtbar", zur Bewertung am Prototyp) · `settings_section_more` WEITERES (Verlauf, Pro-Funktionen → E7,
  Anleitung & Hilfe → E5, Über → E6). Keine Zeilen KI-Zugang und Offline-Modelle mehr. Unterzeile der Spracherkennung = `recognitionValue` (wie H:
  „Online · … · …", „Offline · Small (190 MB)", `home_val_offline_missing`). Trenner: letzte Zeile je Gruppe ohne; Knopf & Tastatur nur mit
  Widgets-Zeile darunter.
- **E1 Spracherkennung:** `EngineSwitch` (einziger Umschalter, Offline auch ohne Modell), bei Offline statt der Karte Offline-Modell der Abschnitt
  `rec_card_offline` als `SectionHeader` mit `models_intro`, `models_storage`, `ModelListSection` (Whisper, mit Leerzustand) und `models_source`,
  `rec_offline_first_use`. Die Warnkarte „Kein Modell geladen" (`rec_no_model`, `rec_load_model`) entfällt — die Liste zeigt den Leerzustand.
  Online unverändert (Transkription mit Fallback, Sprache, Datenschutz-Zeile).
- **E2 Textverbesserung:** unter den beiden Stufen-Karten die Karte `refine_card_models` „Zugang & Modelle" mit `PageLinkRow` KI-Zugang
  (`accessValue`) → `Screen.LlmAccess` und, bei `offlineSupported`, `refine_offline` „Bei Offline-Erkennung" (`offlineValue`) → `Screen.OfflineText`.
  Die bisherige Einzelkarte „Bei Offline-Erkennung" entfällt.
- **Offline-Textverbesserung** (`Screen.OfflineText`, Schlüssel `offline-text`, `OfflineTextScreen`, Titel `offline_text_title`): `models_llm_intro`,
  `models_storage`, Pflichtkarte (compact), `ModelListSection(text = true)`, `models_llm_source`, Regel-Karte `text_rule_title` (bei `offlineSupported`).
  Ersetzt E4 (`ModelsScreen`, `Screen.Models`). `decode("models")` → Recognition, `decode("text-page:offline")` → OfflineText.
- **E7 Pro-Funktionen:** `settings_group_advanced` = „Pro-Funktionen" (Seitentitel und Hub-Zeile), Karte `advanced_card_features` = „Freischalten".
  Alle Verweise (`help_widgets_unlock`, `help_widgets_models`, `widgets_pro_unlock`, `widget_config_pro_off`, `tutorial_pro_p1_body`) nennen
  Pro-Funktionen; `AnleitungsTexteTest` verbietet „Erweitert" und „Offline-Modelle" in Strings.
- **H Home:** Status-Karte mit vier Zeilen (`recognitionValue` für die Spracherkennung); die Zeile Offline-Modelle und `HomeStatus.showModelsRow`
  entfallen. Banner MODEL → E1, TEXT_MODEL → OfflineText.
- **Router (§1.2):** `models` → [Start, E, E2, OfflineText], `llm-access` → [Start, E, E2, LlmAccess] (Zurück in die Textverbesserung).
- **Meldungen:** `OfflineNotAvailableException.MSG_NO_MODEL`/`MSG_LOAD_FAILED` „unter Spracherkennung …", `RefinePlan.MSG_LOCAL_MISSING`
  „unter „Offline-Textverbesserung" laden …", `setup_s2b_skip_body` und `help_s5_body` entsprechend.
- **Prototyp-Build:** `-Pwhisperloom.applicationId`, `-Pwhisperloom.appLabel` (Manifest-Platzhalter `${appLabel}` am `<application>`),
  `-Pwhisperloom.versionSuffix` — installierbar neben der Release-App.
- **Tests:** `SettingsHubTest` (Zeilen, Unterseiten, Widgets nur mit Pro, Route models), `MainFlowTest` (drei Gruppen, Trenner, Whisper-Liste in E1),
  `TextModelUiTest` (E1 offline/online, OfflineTextScreen, Hub-Zeile), `ApplyRouteTest`, `RouteRequestTest`, `SettingsScreenshotTest` (vier neue PNGs).

### 6.22 Nachtrag: Diktat-Knopf — Halten, Passwortfelder, Höchstdauer, Ausblenden

(§6.21 ist von CTR-272 „Zugang Basis 2“ belegt, PR #36.) Ergänzt §5.1, §5.2, §5.5 und §6.20; wo sie widersprechen, gilt
dieser Abschnitt. Herleitung: Plan CTR-274 (Bedienmuster
nach Vorbild Wispr Flow, außerhalb des Repos). Übernommen sind nur Bedienmuster, keine Form, Icons, Farben oder
Animationen.

- **V1 Halten zum Sprechen.** In IDLE startet Halten ohne Bewegung die Aufnahme, sobald die Halte-Zeit des Systems
  (`ViewConfiguration.getLongPressTimeout()`, folgt der Einstellung „Berührungs- und Haltedauer“) abgelaufen ist:
  RECORDING wie beim Tipp, Haptik `CONFIRM`. Loslassen sendet (`CONTEXT_CLICK`) — außer in der ersten Sekunde nach
  Ablauf der Halte-Zeit (`BubbleGesture.HOLD_MIN_MS`, gemessen an den Touch-Zeitstempeln): Das war ein langsamer Tipp, die Aufnahme läuft weiter wie nach einem
  Tipp (kein fast leerer Clip, den die Erkennung mit Erfundenem füllt). **Ab 4.0 (Branch `feat/bubble-textfeld`):**
  Nach Ablauf der Halte-Zeit öffnet sich das Modus-Kreuz; Bewegung wählt einen Modus oder das ✕ und verschiebt nicht
  mehr — Gesten, Maße, Rand, Sprache und TalkBack stehen verbindlich in `docs/design/bubble-textfeld.md`.
  Bewegt sich der Finger vor Ablauf der Halte-Zeit, ist es nur Verschieben. Ein abgefangener
  Touch (`ACTION_CANCEL`) im Halten sendet, damit kein Diktat verloren geht (wie die IME). Kurzer Tipp, TalkBack-Doppeltipp
  und die Aktionen aus §6.20 bleiben unverändert. Die Logik steht Android-frei in `BubbleGesture`.
- **E3 Schalter.** Karte „Schwebender Knopf“: `SwitchRow` `button_hold_to_talk` „Halten zum Sprechen“ mit
  `button_hold_to_talk_sub`. Ab Werk an (Getter-Default `Prefs.holdToTalk`). Aus: Halten wirkt wie ein langsamer Tipp.
  Künftige Zugangs-Profile (CTR-272) setzen ihn aus.
- **V1 Nie in Passwortfelder.** Ist das Fokusfeld der Bedienungshilfe ein Passwortfeld (`isPassword` oder
  Passwort-Eingabetyp), fügt der Knopf nicht ein, kopiert nicht in die Zwischenablage und schreibt nicht in den Verlauf.
  Toast `float_password_blocked`, Haptik `REJECT`, kein Erfolgs-Ring, Zustand IDLE. Zahlen- und Telefonfelder bleiben
  erlaubt. (Die Konfiguration der Bedienungshilfe ändert erst „Sichtbar nur am Textfeld“ unten.)
- **V1 Höchstdauer (nur Online-Erkennung).** Gleiche Grenzen wie die IME (`DictationSession.LONG_MS`/`MAX_MS`): ab
  10 min einmal Haptik `REJECT` und Toast `float_too_long_soon`; bei 12 min sendet der Knopf von selbst (wie ein Tipp)
  mit Toast `float_too_long_sent`. Offline gibt es keine Grenze. Gemessen wird die Aufnahmezeit seit offenem Mikrofon.
  Deckt sich mit der Höchstdauer aus §6.21 (CTR-272 B2); treffen beide zusammen, gilt §6.21 (Warnung 20 s vor Ende).
- **V1/§5.2 Ausblenden bis zum nächsten Feld** (Stand 26.11.2026, ersetzt das 15-min-Ausblenden aus #38). In IDLE
  erscheint beim Ziehen dasselbe Ziel unten mittig als Ausblenden-Ziel: Icon `ic_visibility_off`, Label
  `float_hide_label` „Ausblenden“, im Magnet-Radius `float_hide_release` „Loslassen zum Ausblenden“, Füllung bleibt
  `surfaceContainerHigh` (kein `errorContainer`), Beschreibung `cd_hide`. Loslassen darüber: Haptik `CONFIRM`, Knopf
  springt an die gemerkte Position und verschwindet, bis die Bedienungshilfe den Fokus auf ein **anderes** editierbares
  Feld meldet (`FieldKey` = Fenster-ID + Knoten-Kennung, kein Inhalt). Dasselbe Feld erneut fokussiert: bleibt weg.
  Keine Frist, keine Notification-Aktion „Einblenden“; der Dienst läuft weiter (Android 15/16: kein Neustart aus dem
  Hintergrund nötig), „Beenden“ bleibt. Die Notification bleibt wie §5.5.
- **V1 Sichtbar nur am Textfeld** (Stand 27.11.2026, Ziel 4.0, Branch `feat/bubble-textfeld`). Der Knopf ist nur zu
  sehen, wenn die Bedienungshilfe ein fokussiertes, editierbares Feld **und** ein offenes Fenster vom Typ
  Eingabemethode (`AccessibilityWindowInfo.TYPE_INPUT_METHOD`) meldet. Schließt sich die Tastatur oder verliert das
  Feld den Fokus, verschwindet er — außer in RECORDING und SENDING, dann bleibt er bis zum Ende (ein laufendes
  Mikrofon ist nie unsichtbar). Nie in Passwortfeldern (Knoten oder Eingabetyp), Zahlen- und Telefonfelder ja. Ohne
  Bedienungshilfe nie. Nach dem Start erscheint er erst am nächsten Feld, nicht sofort auf dem Home-Screen.
  Keine Option „immer zeigen“. Während einer Berührung wird nicht versteckt (erst nach dem Loslassen). Die
  Bedienungshilfe empfängt dafür `typeViewFocused`, `typeWindowsChanged`, `typeWindowStateChanged` (plus
  `typeWindowContentChanged` wie bisher) mit `flagRetrieveInteractiveWindows` und liest nur Metadaten: editierbar,
  Passwort, Eingabetyp, Fenstertyp, Knoten-Kennung (`FieldFocus`), nie Inhalt. Die Logik steht Android-frei in
  `BubbleVisibility`; das Ausblenden bis zum nächsten Feld (oben) liegt mit darin.
- **V1 Durchsichtig in Ruhe.** IDLE ohne Berührung: Deckkraft 50 % (`BubbleVisibility.IDLE_ALPHA`, kein Regler).
  Voll bei Berührung, in RECORDING, SENDING, ERROR und solange „Kopiert — einfügen“ steht. Wechsel 150 ms
  (`BubbleMotion.ALPHA_FADE_MS`), bei Reduce-Motion sofort.
- **H/E3 Ohne Bedienungshilfe.** `HomeStatus.Blocked.A11Y`: „Mikro-Knopf starten“ ist gesperrt, Warn-Chip
  `home_blocked_a11y` „Bedienungshilfe fehlt — ohne sie kein Knopf“ führt in W Schritt 5 (Hinweis vorab bleibt vor
  dem Systemdialog). Ein laufender Knopf lässt sich immer beenden (`HomeStatus.toggleEnabled`). Banner, Textausgabe-
  Zeile in E3, `setup_s5_fallback`, `home_hero_sub_on`, `float_running_text`, `a11y_description`,
  `disclosure_a11y_body`, `help_s6_a11y` sagen, dass der Knopf ohne Bedienungshilfe nicht erscheint.

---

## 7. Akzeptanzkriterien (prüfbar, je Screen)

**H Home**
1. Bei `isSetUp == true` ist H der erste gezeichnete Screen; erstes sichtbares Element unter der App-Bar ist die Hero-Karte mit dem 64-dp-Hauptbutton (Text „Mikro-Knopf starten" bzw. „Mikro-Knopf beenden").
2. Tipp auf den Hauptbutton startet/stoppt `FloatingMicService`; spätestens 500 ms später zeigt der Button den neuen Zustand (Text, Farbe, Icon).
3. Ist Mikrofon oder Overlay entzogen, ist der Button `enabled=false` und ein klickbarer Warn-Chip führt in den passenden Assistenten-Schritt; kein Screen-Wechsel in den Assistenten ohne Nutzeraktion.
4. Jede Status-Zeile navigiert (E1/E2/E3/E4); Status ist als `stateDescription` für TalkBack lesbar; Chevrons ohne contentDescription.
5. ReadinessBanner erscheint genau dann, wenn Bedienungshilfe aus, Offline ohne Modell oder Benachrichtigung (API ≥ 33) verweigert ist, und verschwindet nach Behebung bei `onResume`.
6. Kein Text unter 12 sp; alle Textpaarungen ≥ 4,5:1 (Tokens §3.1).

**W Assistent (alle Schritte)**
1. Bei `isSetUp == false` öffnet W auf dem ersten nicht erledigten Schritt; W1 nur beim allerersten Start.
2. Jede Seite hat genau einen primären Button in der Bottom-Bar; Pflichtschritte sind ohne Erledigung nicht überspringbar, optionale zeigen „Überspringen".
3. Rückkehr aus jedem System-Intent aktualisiert den Status-Chip innerhalb eines `onResume` ohne Nutzeraktion.
4. Mikrofon dauerhaft verweigert → Button wird „App-Einstellungen öffnen"; Overlay verweigert → „Nur Tastatur nutzen" führt zu einem lauffähigen Zustand (Schritt 7 wird Pflicht).
5. Schritt 2a: „Weiter" ist aktiv, sobald Key (bzw. bei Eigener Server: gültige URL) vorliegt; „Zugang prüfen" liefert innerhalb 15 s Erfolg- oder Fehler-Chip mit Klartext.
6. Schritt 2b/E4: Download zeigt Prozent + MB, ist abbrechbar, überlebt Screen-Wechsel, verweigert bei falscher Größe/SHA-256 mit Fehlerzeile und Erneut-Button.
7. W9 „Knopf starten & los" startet den Service und landet auf H; Zurück von H verlässt die App (W nicht im Back-Stack).

**E Hub**
1. Fünf Gruppen + Über in fester Reihenfolge; Supporting-Texte zeigen aktuelle Werte (Anbieter/Modell, Stufe, Knopf-/Tastaturstatus, Modelle).
2. Keine Switches auf dieser Ebene; jede Zeile navigiert; Zurück = H.

**E1 Erkennung**
1. Segmented „Online/Offline" schreibt `Prefs.engine` sofort; Offline ohne Modell zeigt die Warnkarte mit „Modell laden".
2. Anbieter-Wechsel setzt Base-URL und erstes Modell des Presets; Base-URL-Feld ist nur bei „Eigener Server" editierbar; ungültige URL → `isError` mit Klartext aus §6.1.
3. API-Key-Feld maskiert, Auge und Einfügen funktionieren, Key wird nie im Klartext vorgelesen.
4. Modell-Dropdown enthält exakt die Preset-Modelle (§8.2) + „Eigenes Modell …"; freie ID wird nach Übernahme als Wert angezeigt.
5. Datenschutz-Zeile nennt den tatsächlichen Anbieter bzw. „Alles bleibt auf dem Gerät".

**E2 Text**
1. Vier Stufen als Radio-Liste; `smartFillers`-Switch ist bei „Aus" deaktiviert mit Hinweistext.
2. „Eigenen Zugang verwenden" AUS → Supporting nennt den Erkennungs-Anbieter; AN → eigene Felder erscheinen animiert; bei Offline-Engine ohne eigenen Zugang erscheint die Warnkarte mit „Eigenen Zugang eintragen".
3. Gemini/DeepSeek/Anthropic zeigen ihren Hinweis-Chip.
4. B3: Standardwörter je Sprache abwählbar, eigene Wörter hinzufügbar/entfernbar, Leerzustand-Text, „Standard wiederherstellen" leert `disabledFillers`/`customFillers`.

**E3 Knopf & Tastatur**
1. Start/Beenden-Button verhält sich wie auf H; „Position zurücksetzen" setzt `floatX/floatY` auf Default und bestätigt per Snackbar.
2. Berechtigungszeilen zeigen Check oder Aktions-Button; nach Rückkehr aus dem System-Intent aktualisiert sich die Zeile bei `onResume`.
3. Tastatur-Zeilen: „Auswählen" erst nach „Aktivieren" enabled; Probierfeld nimmt Fokus an.

**E4 Offline-Modelle**
1. Liste zeigt genau Tiny/Base/Small/Large v3 Turbo mit Größe, RAM, Hinweis; Small trägt „Empfohlen"; Large ist auf Geräten < 6 GB RAM gedimmt.
2. Download über gebührenpflichtiges Netz fragt D2; Abbruch entfernt `.part`; Fortschritt determinate mit Prozent/MB/Rate.
3. Löschen fragt D1 mit Größe; aktives einziges Modell löst Zusatzhinweis aus; nach Löschen zeigt H das Banner „Offline gewählt, aber kein Modell geladen".
4. Leerzustand mit Illustration und Empfehlung, wenn nichts installiert und kein Download läuft.
5. Kein Modell liegt im APK (APK ohne `assets/*.bin`).

**E5 Hilfe**
1. Sieben Abschnitte in fester Reihenfolge, aufklappbar, erster offen; jeder Link öffnet den Browser oder zeigt „Kein Browser gefunden" mit „Link kopieren".
2. Abschnitt 2 hat je Schritt einen „Öffnen"-Button, der den Assistenten auf dem Schritt öffnet; Abschnitt 7 hat je Problem einen Button zum Ziel.
3. Datenschutz nennt Online- und Offline-Fall sowie die Bedienungshilfe.

**S Transkription**
1. Kopf zeigt Quelle + Dauer (bzw. „n Dateien · Gesamtdauer"); während der Arbeit Fortschritt „Datei x von y · Stück n von m · Status" mit determinate Balken.
2. Ergebnis erscheint in Absätzen (Regel §2.9) in `SelectionContainer`; Teilergebnisse erscheinen vor Abschluss aller Dateien.
3. „Füllwörter ausblenden" ist standardmäßig AN; AUS zeigt den unveränderten Rohtext (wortgetreu); Kopieren/Teilen liefern den angezeigten Stand.
4. Fehler je Datei zeigt Grund + „Erneut" nur für diese Datei; „Kein Zugang" zeigt „Einrichtung öffnen" (führt in W), „Keine Audiodatei" zeigt „Schließen".
5. Kopieren zeigt Snackbar; Zwischenablage wird nie automatisch überschrieben; Schließen bricht laufende Arbeit ab.
6. Die Activity trägt im Teilen-Menü das Icon `ic_share` (Mikrofon + Textzeilen) und das Label „Mit WhisperLoom transkribieren".

**V1 Schwebender Knopf**
1. Knopf 68 dp; die vier Zustände unterscheiden sich gleichzeitig in Füllung, Ring, Icon und Label (Tabelle §5.1).
2. RECORDING zeigt Timer „● m:ss" im Sekundentakt und Puls-Ring (statisch bei Reduce-Motion); SENDING zeigt rotierenden Bogen ohne Gesamt-Alpha; ERROR zeigt Shake einmalig, Tipp sendet erneut.
3. Ziehen in RECORDING/ERROR blendet das 72-dp-Abbrechen-Ziel ein; im Treffer-Radius wächst es auf 1,12 und färbt `errorContainer`; Loslassen verwirft mit Toast und stellt Position wieder her.
4. `contentDescription` wechselt je Zustand; ohne Bedienungshilfe erscheint nach dem Senden 2 s „Kopiert — einfügen".
5. Alle Farben stammen aus `@color/loom_*`; kein zweiter Hex-Wert in Drawables/Code.

**V2 IME-Tastatur**
1. Grund `loom_background`, Tasten `loom_surfaceContainerHigh`, Text/Icon `loom_onSurface`; keine Emoji-Glyphen.
2. Mikro-Taste 88 dp zeigt dieselben vier Zustände wie der Knopf; Pegelband (21 Balken) reagiert nur während der Aufnahme.
3. Statuszeile zeigt bei fehlendem Mikrofon/Zugang einen Warntext, dessen Tipp den Assistenten auf dem passenden Schritt öffnet.
4. Jede Taste ≥ 48 dp und mit contentDescription; Zahnrad öffnet E.

**N1 Notification**
1. Small-Icon ist die weiße Silhouette `ic_stat_whisperloom` (kein Quadrat); Farbe `loom_primary`, während RECORDING `loom_recording`.
2. Aktion „Beenden" stoppt den Service; Tipp auf die Notification öffnet H.

**Icons**
1. `ic_launcher` ist adaptiv mit Hintergrund, Vordergrund und Monochrom-Ebene; Motiv liegt vollständig im 66-dp-Kern (alle Pfadpunkte ≤ 33 dp vom Zentrum); Themed-Icon-Darstellung auf API 33+ zeigt das Mikrofon lesbar.
2. Der Launcher zeigt bei Kreis-, Squircle- und Rounded-Square-Maske keine abgeschnittenen Wellen.

---

## 8. Anhang

### 8.1 Neue/geänderte Prefs (`Prefs.kt`; bestehende Keys bleiben)

> **3.8.0:** `serverModelsEnabled` (Key `pro_server_models`); Modell-Listen in eigener Datei `whisperloom_models` — siehe [§6.16](#616-nachtrag-380-elevenlabs-und-modelle-vom-server).

> **3.7.1:** `agentEnabled` heißt `proWidgetsEnabled` (Key `agent_enabled` bleibt); `agent_url`/`agent_token` wandern in die Widget-Profile — siehe [§6.15](#615-nachtrag-371-pro-widgets).

| Property | Key | Typ / Default | Zweck |
|---|---|---|---|
| `engine` | `engine` | String, `""` (online/offline) | Erkennungsweg |
| `sttProvider` | `stt_provider` | String, `openai` | Preset-ID (§8.2) |
| `apiBaseUrl` / `apiKey` / `apiModel` / `apiPrompt` (bestehend) | — | Default-Modell neu `gpt-transcribe` | Transkription |
| `llmUseOwn` | `llm_use_own` | Boolean, false | eigener LLM-Zugang |
| `llmProvider` | `llm_provider` | String, `openai` | Preset-ID |
| `llmBaseUrl` / `llmApiKey` | `llm_url` / `llm_key` | String, `""` | eigener Zugang |
| `llmModel` (bestehend) | `llm_model` | Default `gpt-4o-mini` | |
| `refineMode` | `refine_mode` | String, `off` (off/polish/beautify/summarize); Migration `llm_polish==true` → `polish` | Stufe. Der Code hieß nie `refine_level`/`smooth` — diese Zeile war falsch und folgt jetzt `Prefs.KEY_REFINE_MODE` und `RefineMode`. Das Enum kennt zusätzlich `paragraphs`, nicht zuweisbar (nur für geteilte Audios). |
| `smartFillers` / `removeFillers` / `autoCapitalize` / `trailingSpace` / `language` (bestehend) | — | — | |
| `customFillers` | `custom_fillers` | StringSet, leer | eigene Wörter |
| `disabledFillers` | `disabled_fillers` | StringSet, leer | abgewählte Standardwörter |
| `offlineModel` | `offline_model` | String, `small` (tiny/base/small/large) | aktives Modell |
| `overlaySkipped` | `overlay_skipped` | Boolean, false | „Nur Tastatur"-Pfad |
| `welcomeSeen` | `welcome_seen` | Boolean, false | W1 nur einmal |
| `a11ySkipped` / `notifSkipped` / `keyboardSkipped` | `setup_skip_*` | Boolean, false | Chip „Übersprungen" |
| `floatX` / `floatY` (bestehend) | — | — | |
| `agentEnabled` | `agent_enabled` | Boolean, **false** | Sprachauftrag ein/aus (E7) |
| `agentUrl` | `agent_url` | String, `""` | Base-URL der Bridge, ohne Pfad |
| `agentToken` | `agent_token` | String, `""` | Bearer-Token der Bridge; wie die API-Keys unverschlüsselt, `allowBackup=false` |
| `agentTutorialSeen` | `agent_tutorial_seen` | Boolean, false | T2 einmal gezeigt; `tutorial_seen` behält seine Bedeutung (T1) |

Betriebsdaten des offenen Auftrags stehen **nicht** in `whisperloom.xml`, sondern in einer eigenen
Datei `whisperloom_agent.xml` (Zustand, `request_id`, erkannter Text, Meldung) plus
`filesDir/voice_task.pcm`. Beides ist von Cloud-Backup und Geräte-Transfer ausgenommen.

### 8.2 Provider-Katalog für die Dropdowns (Auszug aus `api-providers.md §8`, Stand 2026-09-06 — Labels sind die Dropdown-Texte)

> **3.8.0:** Katalog-Stand 2026-09-30 mit ElevenLabs (Scribe) nach Mistral; aktuelle Einträge in `api/ProviderCatalog.kt` — siehe [§6.16](#616-nachtrag-380-elevenlabs-und-modelle-vom-server).

| Provider (ID) | Base-URL | STT-Modelle (Label → ID; erstes = Default) | LLM-Modelle (Label → ID; erstes = Default) | Flags |
|---|---|---|---|---|
| OpenAI (`openai`) | `https://api.openai.com/v1` | GPT Transcribe (empfohlen) → `gpt-transcribe` · GPT-4o Transcribe (Auslauf 02/2027) → `gpt-4o-transcribe` · GPT-4o mini Transcribe (Auslauf 02/2027) → `gpt-4o-mini-transcribe` · Whisper v2 (Auslauf 02/2027) → `whisper-1` | GPT-4o mini → `gpt-4o-mini` · GPT-4.1 mini → `gpt-4.1-mini` · GPT-5.6 Luna → `gpt-5.6-luna` · GPT-5.4 nano → `gpt-5.4-nano` | `gpt-transcribe`: `languages[]` statt `language`, `keywords[]`; gpt-5.x: kein `temperature`, `reasoning_effort=none`, `max_completion_tokens` |
| Groq (`groq`) | `https://api.groq.com/openai/v1` | Whisper Large v3 Turbo → `whisper-large-v3-turbo` · Whisper Large v3 → `whisper-large-v3` | GPT-OSS 20B → `openai/gpt-oss-20b` · GPT-OSS 120B → `openai/gpt-oss-120b` | LLM `reasoning_effort=low`; 25 MB |
| Mistral (`mistral`) | `https://api.mistral.ai/v1` | Voxtral Mini Transcribe 2 → `voxtral-mini-latest` | Mistral Small 4 → `mistral-small-latest` · Ministral 3 8B → `ministral-8b-latest` | `sttSendsPrompt=false`, `sttSendsResponseFormat=false`; Kontext als `context_bias` |
| Together AI (`together`) | `https://api.together.ai/v1` | Whisper Large v3 → `openai/whisper-large-v3` | — (Freitext) | 80 MB |
| DeepInfra (`deepinfra`) | `https://api.deepinfra.com/v1/openai` | Whisper Large v3 Turbo → `openai/whisper-large-v3-turbo` · Whisper Large v3 → `openai/whisper-large-v3` | — (Freitext) | `sttPath=https://api.deepinfra.com/v1/audio/transcriptions` |
| OpenRouter (`openrouter`) | `https://openrouter.ai/api/v1` | Voxtral Mini Transcribe → `mistralai/voxtral-mini-transcribe` · GPT-4o mini Transcribe → `openai/gpt-4o-mini-transcribe` · Whisper Large v3 Turbo → `openai/whisper-large-v3-turbo` | GPT-4o mini → `openai/gpt-4o-mini` · Gemini 2.5 Flash-Lite → `google/gemini-2.5-flash-lite` · Claude Haiku 4.5 → `anthropic/claude-haiku-4.5` · Mistral Small 4 → `mistralai/mistral-small-2603` | `sttSendsPrompt=false`; 60-s-Timeout |
| Anthropic (`anthropic`, nur LLM) | `https://api.anthropic.com/v1` | — | Claude Haiku 4.5 → `claude-haiku-4-5` · Claude Sonnet 5 → `claude-sonnet-5` | Hinweis `text_anthropic_note` |
| Google Gemini (`gemini`, nur LLM) | `https://generativelanguage.googleapis.com/v1beta/openai` | — | Gemini 2.5 Flash-Lite → `gemini-2.5-flash-lite` · Gemini 2.5 Flash → `gemini-2.5-flash` | Warn-Chip `text_gemini_warning`; `reasoning_effort=none` |
| DeepSeek (`deepseek`, nur LLM) | `https://api.deepseek.com` | — | DeepSeek V4 Flash → `deepseek-v4-flash` | Warn-Chip `text_deepseek_warning` |
| Eigener Server (`custom`) | frei | Freitext (Placeholder `whisper-1`) | Freitext (Placeholder `qwen3:8b`) | Key optional; `http://` nur private Hosts; Read-Timeout 600 s |

Key-URLs (B1/E5): OpenAI `https://platform.openai.com/api-keys` · Groq `https://console.groq.com/keys` · Mistral `https://console.mistral.ai/api-keys` · Together `https://api.together.ai/settings/api-keys` · DeepInfra `https://deepinfra.com/dash/api_keys` · OpenRouter `https://openrouter.ai/settings/keys` · Anthropic `https://platform.claude.com/settings/keys` · Gemini `https://aistudio.google.com/apikey` · DeepSeek `https://platform.deepseek.com/api_keys`.
Der Katalog wird als Kotlin-Objekt (`ProviderCatalog`) aus dem JSON in `api-providers.md §8` übernommen; Preise erscheinen **nur** im Hilfe-Screen (§6.9), nicht in Dropdowns.

### 8.3 Funktions-Erhalt (alt → neu)

| Bestehend | Neuer Ort |
|---|---|
| `SetupActivity` (Status API/Mikro/IME/Overlay/A11y, Buttons, Bubble-Toggle, `try_field`) | W Schritte 2a/3/4/5/6/7 · H Hero · E3 |
| `SettingsActivity` (`api_url/key/model/prompt`, Sprache, Füllwörter/Groß/Leer, `switch_llm` + `switch_smart_fillers`, `llm_model`) | E1 · E2 (Stufe ersetzt `switch_llm`) |
| `ShareTranscribeActivity` (SEND/SEND_MULTIPLE, Fortschritt Datei/Stück, Teilergebnisse, Abschnitte, Kopieren/Teilen/Retry, `plainText()`, Abbruch) | S (+ Absätze, Füllwort-Schalter, Einzel-Retry, „Einrichten"-Ausweg) |
| `FloatingMicService`/`BubbleUi` (4 Zustände, Timer, Drag/Tap, Cancel-Ziel, Position, Clipboard-Fallback, Notification) | V1/N1 — Logik identisch, Optik/Größe/Feedback neu, Notification-Tap neu |
| `WhisperLoomInputMethodService` (Status, Pegel, Halten, Tasten, Retry, Zahnrad, Subtypes) | V2 |
| `TextPolisher.FILLERS` | B3 Standardwörter (+ `disabledFillers`/`customFillers` in `PolishOptions`) |
| `RefinePrompt.build(german, smartFillers)` | erweitert um `level` (smooth/beautify/summarize) |
| `offline-v1` (`WhisperEngine`, `WhisperModel`, JNI) | E4/Schritt 2b + `ModelStore` (Download, SHA-256, `.part`) — Details `whisper-cpp.md` |
| Manifest | Launcher → `MainActivity`; `ShareTranscribeActivity` `android:icon=@mipmap/ic_share`; `SetupActivity`/`SettingsActivity` entfallen; Download-FGS `dataSync` |

### 8.4 Quellen

- Compose BOM 2026.08.00 / material3 1.4.0: https://developer.android.com/develop/ui/compose/bom/bom-mapping · https://developer.android.com/jetpack/androidx/releases/compose-material3
- Material-Icons-Library nicht mehr empfohlen; XML von fonts.google.com: https://developer.android.com/develop/ui/compose/graphics/images/material · https://fonts.google.com/icons
- M3 in Compose (Farbrollen, Typografie, kein Dynamic Color): https://developer.android.com/develop/ui/compose/designsystems/material3
- M3 Type Scale: https://m3.material.io/styles/typography/type-scale-tokens · Motion: https://m3.material.io/styles/motion/easing-and-duration/tokens-specs
- Adaptive Icons (108/66 dp, Monochrom): https://developer.android.com/develop/ui/views/launch/icon_design_adaptive
- Notification-Small-Icon (Alpha-only): https://documentation.onesignal.com/docs/en/notification-icons
- Touch-Ziele 48 dp: https://github.com/cvs-health/android-compose-accessibility-techniques/blob/main/doc/interactions/MinimumTouchTargetSize.md
- FGS-Typen/Android-15-Regeln: https://developer.android.com/develop/background-work/services/fgs/service-types · https://developer.android.com/about/versions/15/behavior-changes-15
- Provider/Modelle/Preise/Key-URLs: `api-providers.md` (u. a. https://developers.openai.com/api/docs/guides/speech-to-text, https://developers.openai.com/api/docs/pricing, https://console.groq.com/docs/speech-to-text, https://docs.mistral.ai/studio/audio/speech_to_text/offline_transcription, https://openrouter.ai/settings/keys)
- Offline-Modelle (Bytes, SHA-256, RAM): `whisper-cpp.md §5` — https://huggingface.co/ggerganov/whisper.cpp
- Self-Hosting/URL-Validierung: `self-hosted.md §5/§6`
- Kontrastrechnung: `research/contrast_final.py` (WCAG-2-Relative-Luminance), Ergebnis in §3.1
