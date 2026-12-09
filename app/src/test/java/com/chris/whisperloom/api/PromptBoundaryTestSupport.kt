package com.chris.whisperloom.api

/**
 * Tests, die gesendete Anfragen mit dem erwarteten Prompt vergleichen: der Zufalls-Begrenzer (Vertrag V5) ist je
 * Anfrage neu, also liest der Test ihn aus der Anfrage ([boundaryOf]) oder vergleicht die Markierungen ohne ihn ([plain]).
 */
object PromptBoundaryTestSupport {
    private val TAGGED =
        Regex("(</?(?:diktat|dictation|anweisung|auftrag|task))-([a-z0-9]{${PromptMarkers.BOUNDARY_LENGTH}})>")

    /** Der Begrenzer der ersten Markierung im Text. */
    fun boundaryOf(text: String): String = TAGGED.find(text)?.groupValues?.get(2) ?: error("kein Begrenzer in: $text")

    /** Text mit Markierungen ohne Begrenzer (`<diktat-k3f…>` → `<diktat>`). */
    fun plain(text: String): String = TAGGED.replace(text, "\$1>")
}
