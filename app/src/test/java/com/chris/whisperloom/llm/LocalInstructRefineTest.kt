package com.chris.whisperloom.llm

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.chris.whisperloom.RefineMode
import com.chris.whisperloom.api.PromptBoundaryTestSupport.boundaryOf
import com.chris.whisperloom.api.TextRefiner
import com.chris.whisperloom.whisper.ModelStore
import com.chris.whisperloom.whisper.TextModelCatalog
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** "Nach Anweisung" mit dem lokalen Textmodell: dieselbe Nacharbeit wie online ([TextRefiner.cleanFree]). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class LocalInstructRefineTest {

    private val ctx: Context = ApplicationProvider.getApplicationContext()
    private val original = LocalTextEngine.factory
    private val e2b = TextModelCatalog.GEMMA4_E2B

    @Before fun aufbau() {
        LocalTextEngine.init(ctx)
        installSparse(ctx, e2b)
    }

    @After fun abbau() {
        resetTextEngine(original)
        ModelStore(ctx).dir.deleteRecursively()
    }

    private fun refine() =
        LocalRefiner(e2b.id).refine("also ähm hallo welt", "de", RefineMode.INSTRUCT, smartFillers = false, paragraphs = true)

    @Test fun vorredeUndBlockOhneBegrenzerFallenWeg() {
        fakeTextModels { _, _ -> "Hier ist der geglättete Text:\n<diktat>\nAlso, hallo Welt.\n</diktat>" }
        assertEquals("Also, hallo Welt.", refine())
    }

    /** Todo 01a25beb-222b: auch lokal kommt der Begrenzer der Anfrage bei finish() an. */
    @Test fun nimmtDenBegrenzerDerAnfrage() {
        fakeTextModels { _, user -> boundaryOf(user).let { "<anweisung-$it>\nval x: List<Task>\n</anweisung-$it>" } }
        assertEquals("val x: List<Task>", refine())
    }

    /** Hinter der Vorrede steht mehr als ein Block: Das ist Inhalt und bleibt. */
    @Test fun blockMitRestBleibtStehen() {
        val antwort = "Hier ist der Text:\n<diktat>\nHallo.\n</diktat>\n<p>Welt</p>"
        assertEquals(antwort, TextRefiner.finish("hallo", RefineMode.INSTRUCT, antwort))
    }
}
