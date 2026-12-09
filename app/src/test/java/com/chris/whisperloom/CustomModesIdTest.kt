package com.chris.whisperloom

import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** FOLGE-SLOTS-DELETED: Form der neuen IDs und das Freiräumen der Plätze als reine Logik ([CustomModes]). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class CustomModesIdTest {

    @Test fun neueIdHaeltDasFormatAuchBeiLangenNamen() {
        val id = CustomModes.newId("Ä".repeat(40) + " sehr langer Name !!!", emptyList())
        assertTrue(id, CustomModes.isValidId(id))
        assertTrue(id, id.startsWith("aeae"))
        val leer = CustomModes.newId("!!!", emptyList())
        assertTrue(leer, CustomModes.isValidId(leer) && leer.startsWith("modus-"))
        val kurz = CustomModes.newId("Brief", emptyList())
        assertTrue(kurz, Regex("brief-[0-9a-f]{8}").matches(kurz))
    }

    @Test fun belegteIdWirdUebersprungen() {
        val draws = ArrayDeque(listOf("aaaaaaaa", "bbbbbbbb"))
        assertEquals("brief-bbbbbbbb", CustomModes.newId("Brief", listOf("brief-aaaaaaaa")) { draws.removeFirst() })
    }

    @Test fun zweiNeueModiGleichenNamensBekommenVerschiedeneIds() {
        val a = CustomModes.newId("Brief", emptyList())
        val b = CustomModes.newId("Brief", listOf(a))
        assertTrue("$a / $b", a != b)
    }

    @Test fun freeRemovedSlotsLeertNurPlaetzeOhneModus() {
        val text = JSONArray(listOf("custom:weg", "custom:da", "kuenftig", "instruct")).toString()
        val freed = CustomModes.freeRemovedSlots(text, listOf(CustomMode("da", "Da", "x")))
        // Platz 1 frei (Standard), Platz 2 bleibt, ein unbekannter Schlüssel einer neueren Version bleibt roh stehen.
        assertEquals(JSONArray(listOf("polish", "custom:da", "kuenftig", "instruct")).toString(), freed)
    }

    @Test fun freeRemovedSlotsOhneAenderungGibtNull() {
        val modes = listOf(CustomMode("da", "Da", "x"))
        assertNull(CustomModes.freeRemovedSlots(JSONArray(listOf("polish", "custom:da", "prompt", "instruct")).toString(), modes))
        assertNull(CustomModes.freeRemovedSlots("", modes))
        assertNull(CustomModes.freeRemovedSlots("kein json", modes))
        assertNull(CustomModes.freeRemovedSlots("[\"custom:weg\"]", modes))
    }
}
