package com.chris.whisperloom.ime

import android.content.Context
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import androidx.test.core.app.ApplicationProvider
import com.chris.whisperloom.CustomMode
import com.chris.whisperloom.CustomModes
import com.chris.whisperloom.R
import com.chris.whisperloom.RefineMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Die Modus-Leiste als View: „Aus“ + 4 Plätze + „Eigene“ (WA-KB-SLOTS), Rechnung aus [RefineSlots]. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class RefineBarTest {

    private val ctx: Context = ApplicationProvider.getApplicationContext()
    private val brief = CustomMode("brief", "Brief", "Schreib einen Brief")

    private class Fixture(val root: View) {
        val row: ViewGroup = root.findViewById(R.id.refine_row)
        val bar = RefineBar(row) { true }
        val picks = mutableListOf<RefineBar.Pick>()
        fun key(id: Int): Button = root.findViewById(id)
        val slots get() = listOf(R.id.refine_slot_1, R.id.refine_slot_2, R.id.refine_slot_3, R.id.refine_slot_4)

        init {
            bar.bind { picks += it }
        }
    }

    private fun fixture() = Fixture(LayoutInflater.from(ctx).inflate(R.layout.keyboard_view, null))

    private fun layout(
        stage: RefineMode = RefineMode.OFF,
        modes: List<CustomMode> = emptyList(),
        keys: List<String> = CustomModes.DEFAULT_SLOTS,
        active: CustomMode? = null,
        pro: Boolean = true,
        llm: Boolean = true,
    ) = RefineSlots.layout(CustomModes.slots(keys, modes), modes, stage, active, pro, llm)

    @Test fun eingeklapptIstDieZeileWeg() {
        val f = fixture()
        assertFalse(f.bar.isShown)
        assertEquals(View.GONE, f.row.visibility)
        assertEquals(View.GONE, f.root.findViewById<View>(R.id.refine_custom_panel).visibility)
    }

    @Test fun ausklappenZeigtAusUndDieVierStandardPlaetze() {
        val f = fixture()
        f.bar.show(layout(), emptyList())
        assertTrue(f.bar.isShown)
        assertEquals(listOf("Aus", "Glätten", "Schöner", "Prompt", "Anweisung"),
            (listOf(R.id.refine_off) + f.slots).map { f.key(it).text.toString() })
        assertEquals("Eigene ohne eigene Modi sichtbar", View.GONE, f.key(R.id.refine_custom).visibility)
    }

    @Test fun langeKurzformenSchrumpfenStattAbgeschnittenZuWerden() {
        // Emulator 1080 px: „Anweisung“ stand als „Anwei…“ in der Leiste.
        val f = fixture()
        for (id in listOf(R.id.refine_off, R.id.refine_custom) + f.slots) {
            assertEquals(
                androidx.core.widget.TextViewCompat.AUTO_SIZE_TEXT_TYPE_UNIFORM,
                androidx.core.widget.TextViewCompat.getAutoSizeTextType(f.key(id)),
            )
        }
    }

    @Test fun genauDerGewaehltePlatzIstMarkiert() {
        val f = fixture()
        f.bar.show(layout(stage = RefineMode.BEAUTIFY), emptyList())
        assertTrue(f.key(R.id.refine_slot_2).isSelected)
        assertEquals(1, (listOf(R.id.refine_off, R.id.refine_custom) + f.slots).count { f.key(it).isSelected })
    }

    @Test fun jederPlatzMeldetSeineWahl() {
        val f = fixture()
        f.bar.show(layout(modes = listOf(brief), keys = listOf("polish", "custom:brief", "summarize", "instruct")), listOf(brief))
        for (id in listOf(R.id.refine_off) + f.slots + R.id.refine_custom) f.key(id).performClick()
        assertEquals(
            listOf(
                RefineBar.Pick.Stage(RefineMode.OFF),
                RefineBar.Pick.Stage(RefineMode.POLISH),
                RefineBar.Pick.Custom(brief),
                RefineBar.Pick.Stage(RefineMode.SUMMARIZE),
                RefineBar.Pick.Stage(RefineMode.INSTRUCT),
                RefineBar.Pick.NextCustom,
            ),
            f.picks,
        )
    }

    @Test fun jederPlatzSagtWozuErGehoert() {
        val f = fixture()
        f.bar.show(layout(), emptyList())
        for (id in listOf(R.id.refine_off) + f.slots) {
            val key = f.key(id)
            assertTrue("Beschreibung nennt den Platz nicht: ${key.contentDescription}", key.contentDescription.contains(key.text))
            assertTrue(key.contentDescription.contains("Textverbesserung"))
        }
    }

    @Test fun ohneKiZugangSindDieKiPlaetzeGesperrtAusNie() {
        val f = fixture()
        f.bar.show(layout(llm = false), emptyList())
        assertNull("Aus gesperrt", f.key(R.id.refine_off).compoundDrawablesRelative[1])
        for (id in f.slots) {
            val key = f.key(id)
            assertTrue("gesperrter Platz muss antippbar bleiben", key.isEnabled)
            assertNotNull("ohne Schloss: ${key.text}", key.compoundDrawablesRelative[1])
        }
        f.key(R.id.refine_slot_1).performClick()
        assertEquals(listOf(RefineBar.Pick.Locked(RefineSlots.Lock.LLM)), f.picks)
    }

    @Test fun ohneFreischaltungSindPromptAnweisungUndEigeneGesperrt() {
        val f = fixture()
        f.bar.show(layout(modes = listOf(brief), pro = false), listOf(brief))
        assertNull(f.key(R.id.refine_slot_1).compoundDrawablesRelative[1])
        for (id in listOf(R.id.refine_slot_3, R.id.refine_slot_4, R.id.refine_custom)) {
            assertNotNull(f.key(id).compoundDrawablesRelative[1])
            f.key(id).performClick()
        }
        f.key(R.id.refine_custom).performLongClick()
        assertEquals(List(4) { RefineBar.Pick.Locked(RefineSlots.Lock.PRO) }, f.picks)
        assertFalse("Liste trotz Sperre", f.bar.isListShown)
    }

    @Test fun langesDrueckenZeigtDieListeMitBearbeiten() {
        val f = fixture()
        val modes = listOf(brief, CustomMode("mail", "Mail", "x"))
        f.bar.show(layout(modes = modes), modes)
        f.key(R.id.refine_custom).performLongClick()
        assertTrue(f.bar.isListShown)
        val list = f.root.findViewById<ViewGroup>(R.id.refine_custom_list)
        assertEquals(2, list.childCount)
        // Emulator: Namen standen oben in der Zeile statt mittig.
        val gravity = (list.getChildAt(0) as Button).gravity
        assertEquals(android.view.Gravity.CENTER_VERTICAL, gravity and android.view.Gravity.VERTICAL_GRAVITY_MASK)
        list.getChildAt(1).performClick()
        assertEquals(listOf<RefineBar.Pick>(RefineBar.Pick.Custom(modes[1])), f.picks)
        assertFalse("Liste nach der Wahl offen", f.bar.isListShown)

        f.key(R.id.refine_custom).performLongClick()
        f.key(R.id.refine_custom_edit).performClick()
        assertEquals(RefineBar.Pick.Edit, f.picks.last())
    }

    @Test fun einklappenVerbirgtZeileUndListe() {
        val f = fixture()
        f.bar.show(layout(modes = listOf(brief)), listOf(brief))
        f.key(R.id.refine_custom).performLongClick()
        f.bar.hide()
        assertFalse(f.bar.isShown)
        assertFalse(f.bar.isListShown)
    }

    // --- Rechnung (RefineSlots) ----------------------------------------------------------------------

    @Test fun eigenerModusAufEinemPlatzMarkiertDiesenPlatz() {
        val l = layout(modes = listOf(brief), keys = listOf("polish", "custom:brief", "prompt", "instruct"), active = brief)
        assertEquals(2, l.selected)
        assertNull("„Eigene“ nennt den Modus, obwohl er auf einem Platz liegt", l.keys[RefineSlots.CUSTOM_KEY].custom)
    }

    @Test fun ohneFreischaltungGiltDieStufeStattDesEigenenModus() {
        val l = layout(stage = RefineMode.POLISH, modes = listOf(brief), active = brief, pro = false)
        assertEquals(1, l.selected)
    }

    @Test fun naechsterEigenerModusLaeuftImKreis() {
        val modes = listOf(brief, CustomMode("mail", "Mail", "x"))
        assertEquals(brief, RefineSlots.nextCustom(modes, null, last = null))
        assertEquals(modes[1], RefineSlots.nextCustom(modes, brief, last = brief))
        assertEquals(brief, RefineSlots.nextCustom(modes, modes[1], last = modes[1]))
        assertNull(RefineSlots.nextCustom(emptyList(), null, last = null))
    }
}
