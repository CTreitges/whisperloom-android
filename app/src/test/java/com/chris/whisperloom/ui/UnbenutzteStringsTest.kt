package com.chris.whisperloom.ui

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Jeder Text in values/strings.xml wird im App-Code oder in einer Ressource benutzt (Kompass 01a25beb-4555:
 * nach dem Umbau zu 4.0 lagen 20 tote Texte herum, etwa der alte Benachrichtigungskanal des Knopfs).
 * Gezaehlt werden R.string.x, R.plurals.x, R.array.x und @string/x in src/main (ohne values*).
 */
class UnbenutzteStringsTest {

    /** Bildtexte, die AnleitungsTexteTest je Illustration verlangt, auch wenn die Illustration (noch) ungenutzt ist. */
    private val ausnahmen = setOf("tutorial_img_button")

    @Test fun jederTextWirdBenutzt() {
        // Gradle startet Unit-Tests im Modul app/, die IDE teils im Repo-Wurzelverzeichnis (wie ManifestBackupTest).
        val main = listOf(File("src/main"), File("app/src/main")).first { File(it, "res/values/strings.xml").isFile }
        val xml = File(main, "res/values/strings.xml").readText()
        val namen = Regex("""<(?:string|plurals|string-array) name="([^"]+)"""").findAll(xml).map { it.groupValues[1] }.toList()
        val code = main.walkTopDown()
            .filter { it.isFile && it.extension in setOf("kt", "java", "xml") && !it.parentFile.name.startsWith("values") }
            .joinToString("\n") { it.readText() }
        val benutzt = Regex("""R\.(?:string|plurals|array)\.(\w+)|@(?:string|array)/(\w+)""").findAll(code)
            .map { m -> m.groupValues[1].ifEmpty { m.groupValues[2] } }.toSet()
        val tot = namen.filter { it !in benutzt && it !in ausnahmen }
        assertEquals(emptyList<String>(), tot)
    }
}
