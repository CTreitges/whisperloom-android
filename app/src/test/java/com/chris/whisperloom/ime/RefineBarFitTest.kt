package com.chris.whisperloom.ime

import android.app.Activity
import android.content.Context
import android.util.TypedValue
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
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * WA-FIXES K2: Auf 1080 px bei 420 dpi (Emulator wl35, Screenshot WA-KB-SLOTS-09) stand der gesperrte Platz
 * „Anweisung“ als „Anwei…“ in der Leiste mit sechs Plätzen.
 *
 * Robolectric misst Text im Standard-Grafikmodus LEGACY nicht mit echter Schrift (ein Zeichen = 1 px), eine
 * Kürzung mit „…“ tritt dort nie auf und `getEllipsisCount` bliebe immer 0. NATIVE scheitert auf Linux aarch64
 * (robolectric.properties). Der Test prüft daher die Geometrie, die die echte Leiste legt: die Breite, die der
 * Beschriftung nach Rand und Schloss bleibt, gegen die Breite von „Anweisung“ in der kleinsten Auto-Size-Stufe
 * (10 sp). Breite aus den Vorschubwerten von Roboto (Einheiten je em 2048): A 1336, n 1130, w 1540, e 1058,
 * i 496, s 1032, u 1127, n 1130, g 1146 = 9995 ≈ 4,88 em; mit Reserve für Roboto Medium 4,95 em.
 * Gegenprobe Screenshot: „Anwei…“ ≈ 3,4 em = 89 px, passt zu den 96 px, die neben dem Schloss blieben.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h914dp-420dpi")
class RefineBarFitTest {

    private val ctx: Context = ApplicationProvider.getApplicationContext()
    private val brief = CustomMode("brief", "Brief", "Schreib einen Brief")

    private fun px(value: Float, unit: Int) = TypedValue.applyDimension(unit, value, ctx.resources.displayMetrics)

    /** Leiste wie im Screenshot: „Glätten“ gewählt, ohne Freischaltung Prompt, Anweisung und Eigene gesperrt. */
    private fun lockedInstructKey(): Button {
        val root = LayoutInflater.from(ctx).inflate(R.layout.keyboard_view, null)
        val bar = RefineBar(root.findViewById<ViewGroup>(R.id.refine_row)) { true }
        val modes = listOf(brief)
        val layout = RefineSlots.layout(
            CustomModes.slots(CustomModes.DEFAULT_SLOTS, modes), modes, RefineMode.POLISH, null, false, true,
        )
        bar.show(layout, modes)
        // Im Fenster wie die echte Tastatur: erst dann loest Android die relativen Drawables (Schloss) auf und
        // rechnet ihre Breite in compoundPaddingLeft ein; ohne Fenster kostete das Schloss vorn scheinbar keine Breite.
        Robolectric.buildActivity(Activity::class.java).setup().get().setContentView(root)
        root.measure(
            View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
        )
        root.layout(0, 0, root.measuredWidth, root.measuredHeight)
        val visible = root.findViewById<ViewGroup>(R.id.refine_row).let { row ->
            (0 until row.childCount).map { row.getChildAt(it) }.count { it.visibility == View.VISIBLE }
        }
        assertEquals("sechs Plätze wie im Screenshot", 6, visible)
        return root.findViewById<Button>(R.id.refine_slot_4).also {
            assertEquals("Anweisung", it.text.toString())
            assertTrue("Anweisung nicht gesperrt", it.compoundDrawablesRelative.any { d -> d != null })
        }
    }

    @Test fun gesperrteAnweisungPasstAuf1080PxGanzInDieTaste() {
        assertEquals(2.625f, ctx.resources.displayMetrics.density)
        val key = lockedInstructKey()
        val textWidth = key.width - key.compoundPaddingLeft - key.compoundPaddingRight
        val needed = 4.95f * px(10f, TypedValue.COMPLEX_UNIT_SP)
        assertTrue(
            "„Anweisung“ braucht bei 10 sp %.0f px, neben Rand und Schloss bleiben %d px (Taste %d px)"
                .format(needed, textWidth, key.width),
            textWidth >= needed,
        )
    }

    @Test fun schlossUndBeschriftungPassenUebereinanderInDieTaste() {
        val key = lockedInstructKey()
        val textHeight = key.height - key.compoundPaddingTop - key.compoundPaddingBottom
        // Zeilenhoehe von Roboto mit Schriftpolster (top..bottom) ≈ 1,33 em, bei der groessten Stufe 14 sp.
        val needed = 1.33f * px(14f, TypedValue.COMPLEX_UNIT_SP)
        assertTrue("Zeile braucht %.0f px, Platz %d px".format(needed, textHeight), textHeight >= needed)
    }
}
