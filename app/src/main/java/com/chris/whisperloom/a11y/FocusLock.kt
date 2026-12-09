package com.chris.whisperloom.a11y

/**
 * Sperre am Diktat-Ende (EXTRA-FOKUS-DIKTAT): weder einfuegen noch Zwischenablage noch Verlauf.
 * [PASSWORD] = der Fokus steht wirklich in einem Passwortfeld (UX-Spec §6.22). [UNCLEAR_HOST] = das Diktat begann
 * am unbekannten Feld (K2) und endet an einem Wirt, hinter dem ein Passwort liegen kann. [NONE] = frei.
 */
enum class FocusLock { NONE, PASSWORD, UNCLEAR_HOST }
