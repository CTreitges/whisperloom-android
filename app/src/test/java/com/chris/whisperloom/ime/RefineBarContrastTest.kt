package com.chris.whisperloom.ime

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.graphics.drawable.StateListDrawable
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import androidx.core.graphics.ColorUtils
import androidx.test.core.app.ApplicationProvider
import com.chris.whisperloom.CustomModes
import com.chris.whisperloom.R
import com.chris.whisperloom.RefineMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * WA-FIXES K1: Jeder Platz der Modus-Leiste hat in jeder Kombination aus gewählt × gesperrt mindestens 4,5:1
 * Kontrast (WCAG 1.4.3) zwischen Beschriftung bzw. Schloss und Tastenfläche. Gelesen wird, was die echte
 * [RefineBar] setzt: `currentTextColor`, die Farbliste des Schlosses im Zustand der Taste und die Füllung aus
 * `refine_key_bg` im Zustand der Taste. Die App ist fest dunkel (kein values-night), daher keine Tag-/Nacht-Achse.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class RefineBarContrastTest {

    private val ctx: Context = ApplicationProvider.getApplicationContext()

    /** Zeigt die Leiste mit „Glätten“ gewählt; [llm] = false sperrt alle KI-Plätze (auch den gewählten). */
    private fun bar(llm: Boolean): View {
        val root = LayoutInflater.from(ctx).inflate(R.layout.keyboard_view, null)
        val bar = RefineBar(root.findViewById<ViewGroup>(R.id.refine_row)) { true }
        val layout = RefineSlots.layout(
            CustomModes.slots(CustomModes.DEFAULT_SLOTS, emptyList()), emptyList(), RefineMode.POLISH, null, true, llm,
        )
        bar.show(layout, emptyList())
        return root
    }

    /** Füllfarbe, die `refine_key_bg` (Ripple → Selector → Shape) im aktuellen Zustand der Taste zeigt. */
    private fun background(key: Button): Int {
        val ripple = key.background as RippleDrawable
        val shape = (ripple.getDrawable(0) as StateListDrawable).current as GradientDrawable
        val fill = shape.color!!
        return fill.getColorForState(key.drawableState, fill.defaultColor)
    }

    private fun lockShown(key: Button) = key.compoundDrawablesRelative.any { it != null }

    private fun assertReadable(what: String, fg: Int, bg: Int) {
        assertEquals("$what: Vordergrund nicht deckend", 255, Color.alpha(fg))
        val ratio = ColorUtils.calculateContrast(fg, bg)
        assertTrue("$what: Kontrast %.2f:1 < 4,5:1 (%08X auf %08X)".format(ratio, fg, bg), ratio >= 4.5)
    }

    private fun check(key: Button, selected: Boolean, locked: Boolean) {
        // Vorbedingung: die Kombination liegt wirklich vor, sonst prueft der Test nichts.
        assertEquals("${key.text}: gewählt", selected, key.isSelected)
        assertEquals("${key.text}: gesperrt", locked, lockShown(key))
        val what = "${key.text} (gewählt=$selected, gesperrt=$locked)"
        val bg = background(key)
        assertReadable("Text $what", key.currentTextColor, bg)
        if (locked) {
            val tint = key.compoundDrawableTintList
            assertNotNull("Schloss $what ohne Farbliste", tint)
            assertReadable("Schloss $what", tint!!.getColorForState(key.drawableState, tint.defaultColor), bg)
        }
    }

    @Test fun gewaehltUndGesperrtBleibtLesbar() {
        // Vorher: loom_onSurfaceVariant auf loom_primaryContainer = 4,35:1.
        val root = bar(llm = false)
        check(root.findViewById(R.id.refine_slot_1), selected = true, locked = true)
    }

    @Test fun gesperrtUngewaehltBleibtLesbar() {
        val root = bar(llm = false)
        check(root.findViewById(R.id.refine_slot_2), selected = false, locked = true)
    }

    @Test fun offeneLeisteIstGewaehltUndUngewaehltLesbar() {
        val root = bar(llm = true)
        check(root.findViewById(R.id.refine_slot_1), selected = true, locked = false)
        check(root.findViewById(R.id.refine_slot_2), selected = false, locked = false)
    }

    @Test fun wechselVonGesperrtZuOffenStelltDieNormaleFarbeWiederHer() {
        val root = LayoutInflater.from(ctx).inflate(R.layout.keyboard_view, null)
        val bar = RefineBar(root.findViewById<ViewGroup>(R.id.refine_row)) { true }
        val slots = CustomModes.slots(CustomModes.DEFAULT_SLOTS, emptyList())
        bar.show(RefineSlots.layout(slots, emptyList(), RefineMode.POLISH, null, true, false), emptyList())
        bar.show(RefineSlots.layout(slots, emptyList(), RefineMode.POLISH, null, true, true), emptyList())
        val key = root.findViewById<Button>(R.id.refine_slot_1)
        check(key, selected = true, locked = false)
        assertEquals(ctx.getColor(R.color.loom_onPrimaryContainer), key.currentTextColor)
        assertEquals("Polster des Schlosses bleibt stehen", 0, key.paddingTop)
    }
}
