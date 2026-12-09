package com.chris.whisperloom.ui.home

import com.chris.whisperloom.Engine
import com.chris.whisperloom.OfflineRefineRule
import com.chris.whisperloom.RefineDecision
import com.chris.whisperloom.RefineMode
import com.chris.whisperloom.api.RefineBlock
import com.chris.whisperloom.ui.components.Tone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Home-Statuslogik (UX-Spec §2.1): Sperre, Banner-Prioritaet, Status-Farben, Tastatur-Zeile. */
class HomeStatusTest {

    @Test fun heroSperreMikrofonVorOverlayVorBedienungshilfe() {
        assertEquals(HomeStatus.Blocked.NONE, HomeStatus.blocked(micGranted = true, canDrawOverlays = true, a11yRunning = true))
        assertEquals(HomeStatus.Blocked.MIC, HomeStatus.blocked(micGranted = false, canDrawOverlays = false, a11yRunning = false))
        assertEquals(HomeStatus.Blocked.OVERLAY, HomeStatus.blocked(micGranted = true, canDrawOverlays = false, a11yRunning = false))
        // Ohne Bedienungshilfe erscheint der Knopf nie (UX-Spec §6.22): Starten fuehrt erst zum Einschalten.
        assertEquals(HomeStatus.Blocked.A11Y, HomeStatus.blocked(micGranted = true, canDrawOverlays = true, a11yRunning = false))
        // Pause fuer andere Apps: pausiert statt fehlt; die Pflichtrechte gehen weiter vor, laufend zaehlt die Pause nicht.
        assertEquals(HomeStatus.Blocked.PAUSED, HomeStatus.blocked(true, true, a11yRunning = false, kassePaused = true))
        assertEquals(HomeStatus.Blocked.MIC, HomeStatus.blocked(false, true, a11yRunning = false, kassePaused = true))
        assertEquals(HomeStatus.Blocked.NONE, HomeStatus.blocked(true, true, a11yRunning = true, kassePaused = true))
    }

    @Test fun einrichtungStartetKnopfNurOhneSperre() {
        assertTrue(HomeStatus.startsAfterSetup(false, micGranted = true, canDrawOverlays = true, a11yRunning = true))
        // Bedienungshilfe uebersprungen: kein Mikrofon-Dienst mit nie sichtbarem Knopf.
        assertFalse(HomeStatus.startsAfterSetup(false, micGranted = true, canDrawOverlays = true, a11yRunning = false))
        assertFalse(HomeStatus.startsAfterSetup(true, micGranted = true, canDrawOverlays = true, a11yRunning = true))
        assertFalse(HomeStatus.startsAfterSetup(false, micGranted = true, canDrawOverlays = false, a11yRunning = true))
    }

    @Test fun bannerZeigtNurDenErstenOffenenPunkt() {
        assertEquals(HomeStatus.Banner.NONE, HomeStatus.banner(true, Engine.ONLINE, false))
        assertEquals(HomeStatus.Banner.A11Y, HomeStatus.banner(false, Engine.OFFLINE, false))
        assertEquals(HomeStatus.Banner.PAUSED, HomeStatus.banner(false, Engine.OFFLINE, false, kassePaused = true))
        assertEquals(HomeStatus.Banner.MODEL, HomeStatus.banner(true, Engine.OFFLINE, false, kassePaused = true))
        // Kein Benachrichtigungs-Banner mehr (Schritt 6 entfernt): alles bereit = kein Banner.
        assertEquals(HomeStatus.Banner.NONE, HomeStatus.banner(true, Engine.OFFLINE, true))
    }

    @Test fun bannerTextmodellNachModell() {
        assertEquals(HomeStatus.Banner.TEXT_MODEL, HomeStatus.banner(true, Engine.OFFLINE, true, textModelMissing = true))
        assertEquals(HomeStatus.Banner.MODEL, HomeStatus.banner(true, Engine.OFFLINE, false, textModelMissing = true))
        assertEquals(HomeStatus.Banner.A11Y, HomeStatus.banner(false, Engine.OFFLINE, true, textModelMissing = true))
        assertEquals(HomeStatus.Banner.NONE, HomeStatus.banner(true, Engine.OFFLINE, true, textModelMissing = false))
    }

    @Test fun offlineZeileNachRegelZugangUndModell() {
        val r = OfflineRefineRule.entries
        fun zeile(rule: OfflineRefineRule, own: Boolean, local: Boolean) = HomeStatus.offlineRefine(rule, own, local)
        assertEquals(HomeStatus.OfflineRefine.LOCAL, zeile(OfflineRefineRule.LOCAL, own = true, local = true))
        assertEquals(HomeStatus.OfflineRefine.MISSING, zeile(OfflineRefineRule.LOCAL, own = true, local = false))
        assertEquals(HomeStatus.OfflineRefine.ONLINE_LOCAL, zeile(OfflineRefineRule.ONLINE_LOCAL, own = true, local = true))
        assertEquals(HomeStatus.OfflineRefine.LOCAL, zeile(OfflineRefineRule.ONLINE_LOCAL, own = false, local = true))
        // Ohne Modell fehlt es auch mit eigenem Zugang: ohne Netz gaebe es keinen Ausweg (Spec §0.4) —
        // mit Netz geht der Text aber online, also nicht "Text ohne KI".
        assertEquals(HomeStatus.OfflineRefine.ONLINE_MISSING, zeile(OfflineRefineRule.ONLINE_LOCAL, own = true, local = false))
        assertEquals(HomeStatus.OfflineRefine.MISSING, zeile(OfflineRefineRule.ONLINE_LOCAL, own = false, local = false))
        assertEquals(HomeStatus.OfflineRefine.ONLINE, zeile(OfflineRefineRule.SKIP, own = true, local = false))
        assertEquals(HomeStatus.OfflineRefine.SKIPPED, zeile(OfflineRefineRule.SKIP, own = false, local = true))
        // Nur das fehlende Modell warnt.
        r.forEach { rule ->
            listOf(true, false).forEach { own ->
                listOf(true, false).forEach { local ->
                    val state = zeile(rule, own, local)
                    val tone = HomeStatus.offlineRefineTone(state)
                    val missing = state == HomeStatus.OfflineRefine.MISSING || state == HomeStatus.OfflineRefine.ONLINE_MISSING
                    assertEquals("$rule/$own/$local", if (missing) Tone.WARNING else Tone.NEUTRAL, tone)
                    assertEquals(
                        "Warnung genau wie localModelMissing ($rule/$local)",
                        RefineDecision.localModelMissing(Engine.OFFLINE, RefineMode.POLISH, RefineMode.OFF, rule, local),
                        missing,
                    )
                }
            }
        }
    }

    @Test fun statusFarben() {
        assertEquals(Tone.SUCCESS, HomeStatus.recognitionTone(Engine.ONLINE, false))
        assertEquals(Tone.ERROR, HomeStatus.recognitionTone(Engine.OFFLINE, false))
        assertEquals(Tone.SUCCESS, HomeStatus.recognitionTone(Engine.OFFLINE, true))
        assertEquals(Tone.ERROR, HomeStatus.recognitionTone(null, true))
        assertEquals(Tone.SUCCESS, HomeStatus.permissionsTone(true, true, true))
        assertEquals(Tone.WARNING, HomeStatus.permissionsTone(true, true, false))
        assertEquals(Tone.ERROR, HomeStatus.permissionsTone(true, false, true))
    }

    @Test fun tastaturZeile() {
        // Die Zeile "Offline-Modelle" gibt es seit dem Neuaufbau nicht mehr (ihr Wert steht in der Spracherkennung).
        assertEquals(HomeStatus.Keyboard.ACTIVE, HomeStatus.keyboard(true, true))
        assertEquals(HomeStatus.Keyboard.ENABLED, HomeStatus.keyboard(true, false))
        assertEquals(HomeStatus.Keyboard.OFF, HomeStatus.keyboard(false, true))
    }

    @Test fun textZeileWarntNurBeiGewaehlterStufeOhneMoeglichenChat() {
        assertEquals(Tone.WARNING, HomeStatus.refineTone(RefineMode.POLISH, RefineBlock.NO_CHAT))
        assertEquals(Tone.WARNING, HomeStatus.refineTone(RefineMode.SUMMARIZE, RefineBlock.NO_MODEL))
        assertEquals(Tone.WARNING, HomeStatus.refineTone(RefineMode.POLISH, RefineBlock.OFFLINE))
        assertEquals(Tone.NEUTRAL, HomeStatus.refineTone(RefineMode.POLISH, null))
        // Stufe "Aus": nichts zu verbessern, also auch nichts zu warnen.
        assertEquals(Tone.NEUTRAL, HomeStatus.refineTone(RefineMode.OFF, RefineBlock.NO_CHAT))
    }
}
