package com.chris.whisperloom

import java.util.regex.Pattern

/**
 * Optionen fuer die Nachbearbeitung ("polish") eines rohen Whisper-Transkripts.
 * Rein datengetrieben, damit [TextPolisher] frei von Android-Abhaengigkeiten und
 * auf der JVM unit-testbar bleibt.
 */
data class PolishOptions(
    val removeFillers: Boolean = true,
    val autoCapitalize: Boolean = true,
    /** "auto" | "de" | "en" | ... — steuert die Fuellwort-Liste. */
    val language: String = "auto",
    /** Eigene Fuellwoerter des Nutzers, zusaetzlich zur Sprachliste (ganze Woerter). */
    val customFillers: Collection<String> = emptyList(),
    /** Woerter der eingebauten Sprachliste, die stehen bleiben sollen (klein geschrieben). */
    val disabledFillers: Set<String> = emptySet(),
    /**
     * Zeilenumbrueche behalten statt alles auf eine Zeile zu ziehen — fuer Text, den
     * das Sprachmodell bewusst in Absaetze oder Stichpunkte gegliedert hat.
     */
    val keepLineBreaks: Boolean = false,
)

/**
 * Entscheidet, was die Regex-Nachbearbeitung noch tun soll. Rein (ohne Android),
 * damit JVM-unit-testbar.
 */
object PolishPlan {

    /**
     * Wortgetreu: nur Whitespace und Leerzeichen vor Satzzeichen normalisieren. Fuer
     * FREMDE Sprachnachrichten — da will man hoeren, was gesagt wurde, nicht eine
     * aufgeraeumte Fassung davon.
     */
    fun verbatim(language: String) = PolishOptions(
        removeFillers = false,
        autoCapitalize = false,
        language = language,
    )

    /** Wortgetreu, aber ohne Fuellwoerter — die zweite Fassung der Share-Ansicht. */
    fun cleaned(
        language: String,
        customFillers: Collection<String> = emptyList(),
        disabledFillers: Set<String> = emptySet(),
    ) = PolishOptions(
        removeFillers = true,
        autoCapitalize = false,
        language = language,
        customFillers = customFillers,
        disabledFillers = disabledFillers,
    )

    /**
     * Nachbearbeitung nach der Textverbesserung. Die Fuellwort-Liste (eingebaut und eigene Woerter)
     * ist das Sicherheitsnetz: sie laeuft nach jeder KI-Stufe, auch wenn die KI selbst ueber
     * Fuellwoerter entscheidet (Glaetten · Ohne Fuellwoerter, Lesbar). Bei "Glaetten" laesst der
     * Prompt jedes "ähm" stehen (Claude-Vergleich: 36 von 36 Antworten), und kleine Modelle uebersehen
     * auch dort viele, wo sie streichen duerfen (gemma3:4b, Korpus 2026-10-05). Die Liste enthaelt nur
     * eindeutige Fuellsilben — nach der KI kann sie kaum Schaden anrichten.
     *
     * Ausnahme "Prompt": Fuellwoerter und Gross-Schreibung erledigt dort das Modell (steht im
     * System-Prompt), und diktiertes Material zwischen `<text>`-Tags soll unveraendert bleiben —
     * die Satzanfang-Regel machte sonst aus `</text>` nach einem Punkt `</Text>`.
     *
     * Ist die Textverbesserung gescheitert, uebergibt der Aufrufer [RefineMode.OFF]: der
     * Rohtext wurde von niemandem bearbeitet und braucht die vollen Regeln.
     */
    fun options(
        removeFillers: Boolean,
        autoCapitalize: Boolean,
        language: String,
        refineMode: RefineMode,
        customFillers: Collection<String> = emptyList(),
        disabledFillers: Set<String> = emptySet(),
        paragraphs: Boolean = true,
    ): PolishOptions {
        val refined = refineMode != RefineMode.OFF
        // "Nach Anweisung" und eigene Modi schreiben einen neuen Text: wie "Prompt" ohne Fuellwort-Regeln danach.
        val prompt = refineMode == RefineMode.PROMPT || refineMode == RefineMode.INSTRUCT
        return PolishOptions(
            removeFillers = removeFillers && !prompt,
            autoCapitalize = autoCapitalize && !prompt,
            language = language,
            customFillers = customFillers,
            disabledFillers = disabledFillers,
            // Das Sprachmodell setzt Absaetze/Stichpunkte bewusst — nicht plattziehen. Ohne Absaetze
            // (Schalter der Stufe, Zusammenfassen als Fliesstext) werden Umbrueche, die das Modell
            // trotzdem liefert, hier zuverlaessig zu einem Fliesstext zusammengezogen. Die Stufe
            // "Prompt" ist ausgenommen: ihre Gliederung ist der Zweck, nicht Beiwerk.
            keepLineBreaks = refined && (paragraphs || prompt),
        )
    }

    /** Klein geschrieben, getrimmt, ohne Leeres und Duplikate — so werden Fuellwoerter gespeichert. */
    fun normalizeFillers(words: Iterable<String>): Set<String> =
        words.map { it.trim().lowercase() }.filter { it.isNotEmpty() }.toSet()

    /** "Ähm, halt,sozusagen" -> {"ähm", "halt", "sozusagen"} — fuer die Texteingabe im UI. */
    fun parseFillers(raw: String): Set<String> = normalizeFillers(raw.split(',', '\n', ';'))
}

/**
 * Wandelt rohe Whisper-Ausgabe in sauberen Text um: Whitespace normalisieren,
 * Fuellwoerter entfernen, Leerzeichen vor Satzzeichen fixen, Saetze gross schreiben.
 *
 * Bewusst konservativ: nur eindeutige Disfluenzen ("aehm", "um") werden entfernt,
 * keine echten Woerter — sonst zerstoert man legitime Eingaben.
 */
object TextPolisher {

    // Nur eindeutige Fuellsilben. Echte Woerter wie "like"/"halt" bleiben drin,
    // weil sie im Fliesstext meist gewollt sind (false-positive-Vermeidung).
    private val FILLERS: Map<String, List<String>> = mapOf(
        "de" to listOf("ähm", "äh", "öhm", "ähem", "hmm", "öh"),
        "en" to listOf("um", "uh", "uhm", "erm", "hmm"),
        "es" to listOf("eh", "este", "mmm"),
        "fr" to listOf("euh", "hmm"),
        "it" to listOf("ehm", "mmm"),
    )

    private val MULTI_WS = Pattern.compile("\\s+")
    private val MANY_BLANK_LINES = Pattern.compile("\\n{3,}")
    // Ein Punkt direkt vor Buchstabe oder Ziffer ist kein Satzzeichen, sondern Teil des
    // naechsten Worts (".log", ".env", ".5") — dort bleibt das Leerzeichen davor stehen.
    private val SPACE_BEFORE_PUNCT = Pattern.compile("\\s+([,;:!?…]|\\.(?![\\p{L}\\p{N}]))")
    private val COMMA_BEFORE_END = Pattern.compile(",\\s*(?=[.!?…])")

    fun polish(raw: String, options: PolishOptions = PolishOptions()): String {
        var text = OutputText.clean(raw).trim() // Netz fuer alle Wege: geteilte Audios, alte Rohtexte, Markieren-Menue
        if (text.isEmpty()) return ""

        text = normalizeWhitespace(text, options.keepLineBreaks)

        if (options.removeFillers) {
            val fillers = builtinFillers(options.language).filter { it !in options.disabledFillers } +
                options.customFillers
            for (filler in fillers) {
                if (filler.isBlank()) continue
                // (?<!\p{L}) ... (?!\p{L}) = ganze-Wort-Grenze, unicode-tauglich (ae, oe...).
                // Optionales folgendes Komma mitnehmen, damit keine ", ," Reste bleiben.
                val p = Pattern.compile(
                    "(?<!\\p{L})" + Pattern.quote(filler.trim()) + "(?!\\p{L}),?",
                    Pattern.CASE_INSENSITIVE or Pattern.UNICODE_CASE,
                )
                text = removeFiller(text, p)
            }
            // "gut, ähm." -> "gut, ." -> "gut." — ein Komma direkt vor dem Satzende ist nie gewollt.
            text = COMMA_BEFORE_END.matcher(text).replaceAll("")
            text = normalizeWhitespace(text, options.keepLineBreaks)
        }

        text = SPACE_BEFORE_PUNCT.matcher(text).replaceAll("$1")
        text = normalizeWhitespace(text, options.keepLineBreaks)

        if (options.autoCapitalize) {
            text = capitalizeSentences(text)
        }
        return text
    }

    /**
     * Jeden Treffer von [filler] durch ein Leerzeichen ersetzen. Stand ein Treffer gross am Satzanfang
     * (Textanfang oder nach . ! ? und Leerraum), uebernimmt das Folgewort die Gross-Schreibung: aus
     * "2021. Ähm, dann" wird "2021. Dann". Die Satzanfang-Regel ([capitalizeSentences]) koennte das
     * nicht — hinter einer Zahl oder Abkuerzung setzt sie bewusst keinen Satzanfang.
     */
    private fun removeFiller(text: String, filler: Pattern): String {
        val m = filler.matcher(text)
        val sb = StringBuilder(text.length)
        var last = 0
        var capitalize = false
        while (m.find()) {
            capitalize = appendCapitalized(sb, text, last, m.start(), capitalize)
            if (text[m.start()].isUpperCase() && startsSentence(text, m.start())) capitalize = true
            sb.append(' ')
            last = m.end()
        }
        appendCapitalized(sb, text, last, text.length, capitalize)
        return sb.toString()
    }

    /** text[from, to) anhaengen, mit [capitalize] das erste Wortzeichen gross. @return ob es noch aussteht */
    private fun appendCapitalized(sb: StringBuilder, text: String, from: Int, to: Int, capitalize: Boolean): Boolean {
        var pending = capitalize
        for (i in from until to) {
            val ch = text[i]
            if (pending && ch.isLetterOrDigit()) {
                sb.append(ch.uppercaseChar())
                pending = false
            } else {
                sb.append(ch)
            }
        }
        return pending
    }

    /** Beginnt bei [index] ein Satz? Am Textanfang oder nach . ! ? mit Leerraum dazwischen. */
    private fun startsSentence(text: String, index: Int): Boolean {
        val before = text.substring(0, index).trimEnd()
        return before.isEmpty() || (before.length < index && before.last() in ".!?")
    }

    /** Alles auf eine Zeile — oder je Zeile normalisieren und hoechstens eine Leerzeile lassen. */
    private fun normalizeWhitespace(text: String, keepLineBreaks: Boolean): String {
        if (!keepLineBreaks) return MULTI_WS.matcher(text).replaceAll(" ").trim()
        val lines = text.split('\n').joinToString("\n") { MULTI_WS.matcher(it).replaceAll(" ").trim() }
        return MANY_BLANK_LINES.matcher(lines).replaceAll("\n\n").trim()
    }

    // Im auto-Modus NUR sprachuebergreifend eindeutige Disfluenzen — niemals Woerter,
    // die in irgendeiner Sprache echt sind (z.B. dt. "um", span. "este"). Sonst wuerde
    // der auto-Modus legitime Eingaben loeschen.
    private val AUTO_FILLERS = listOf(
        "ähm", "äh", "öhm", "ähem", "öh", "uh", "uhm", "erm", "euh", "ehm", "hmm", "mmm",
    )

    /** Eingebaute Liste je Sprache (klein geschrieben) — fuer das Bearbeiten-Sheet im UI. */
    fun builtinFillers(language: String): List<String> {
        if (language == "auto") return AUTO_FILLERS
        return FILLERS[language] ?: emptyList()
    }

    /**
     * Erster Buchstabe + jeder Satzanfang gross. Ein Satz endet erst mit . ! ? UND folgendem
     * Leerraum; Zeichen dazwischen, die weder Buchstabe noch Ziffer sind (Anfuehrungszeichen,
     * Klammern, Emojis, Sternchen), aendern daran nichts. Sonst wuerde aus "config.yaml"
     * "config.Yaml" und aus "Python 3.13 gegenueber" "3.13 Gegenueber". Beginnt ein Satz mit
     * einer Ziffer, bleibt das folgende Wort, wie es ist ("- 12 people"). Ein Punkt nach einer
     * Abkuerzung oder Ordnungszahl beendet keinen Satz ("z. B. ein", "ca. fünf", "vom 1. bis") —
     * dieselbe Regel wie beim Absatz-Teilen ([Paragrapher.endsWithAbbreviation]).
     */
    private fun capitalizeSentences(text: String): String {
        val sb = StringBuilder(text.length)
        var capitalizeNext = true
        var sentenceEnd = false
        var wordStart = 0
        for (ch in text) {
            if (capitalizeNext && ch.isLetterOrDigit()) {
                sb.append(ch.uppercaseChar())
                capitalizeNext = false
            } else {
                sb.append(ch)
            }
            when {
                ch == '.' -> sentenceEnd = !Paragrapher.endsWithAbbreviation(sb.substring(wordStart))
                ch == '!' || ch == '?' -> sentenceEnd = true
                ch.isLetterOrDigit() -> sentenceEnd = false
                ch.isWhitespace() -> {
                    if (sentenceEnd) capitalizeNext = true
                    sentenceEnd = false
                    wordStart = sb.length
                }
            }
        }
        return sb.toString()
    }
}
