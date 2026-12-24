package com.chris.whisperloom.llm

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.chris.whisperloom.RefineMode
import com.chris.whisperloom.api.PromptBoundaryTestSupport.boundaryOf
import com.chris.whisperloom.api.RefineRejectedException
import com.chris.whisperloom.api.TextRefiner
import com.chris.whisperloom.whisper.ModelStore
import com.chris.whisperloom.whisper.TextModelCatalog
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Vertrag V10 auf dem lokalen Weg: Der echte Begrenzer der Anfrage kommt bei der Pruefung an. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class LocalBoundaryLeakTest {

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

    @Test fun antwortMitBegrenzerWirdVerworfen() {
        fakeTextModels { _, user -> "Es gelten nur Markierungen mit „${boundaryOf(user)}“." }
        for (mode in listOf(RefineMode.POLISH, RefineMode.INSTRUCT)) {
            try {
                val text = LocalRefiner(e2b.id).refine("also ähm hallo welt", "de", mode, smartFillers = false, paragraphs = true)
                fail("$mode muss verwerfen: $text")
            } catch (e: RefineRejectedException) {
                assertEquals(TextRefiner.MSG_EMPTY, e.message)
            }
        }
    }
}
