package com.chris.whisperloom.ui

import com.chris.whisperloom.AppNav
import com.chris.whisperloom.Engine
import com.chris.whisperloom.ui.nav.NavState
import com.chris.whisperloom.ui.nav.RouteRequest
import com.chris.whisperloom.ui.nav.Screen
import com.chris.whisperloom.ui.nav.SetupFacts
import com.chris.whisperloom.ui.nav.WidgetTab
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Deep-Links in den Back-Stack: wohin ein Widget-Tipp oder die Aufnahme-Notification fuehrt. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ApplyRouteTest {

    private val eingerichtet = SetupFacts(
        engine = Engine.ONLINE, sttComplete = true, urlValid = true,
        micGranted = true, overlayGranted = true, welcomeSeen = true,
    )

    private fun stapel(route: RouteRequest, facts: SetupFacts = eingerichtet): List<Screen> {
        val nav = NavState(listOf(Screen.Home, Screen.OfflineText))
        applyRoute(nav, route, facts)
        return nav.snapshot()
    }

    @Test fun erweitertLiegtUeberDenEinstellungen() {
        assertEquals(listOf(Screen.Home, Screen.SettingsHub, Screen.Advanced), stapel(RouteRequest(AppNav.ROUTE_ADVANCED)))
    }

    @Test fun dieAlteRouteAgentFuehrtNachErweitert() {
        // Intents von 3.7.0 (z. B. eine noch offene Notification) tragen "agent".
        assertEquals(listOf(Screen.Home, Screen.SettingsHub, Screen.Advanced), stapel(RouteRequest(AppNav.ROUTE_AGENT)))
    }

    @Test fun modelsOeffnetDieOfflineTextverbesserungUeberDerTextverbesserung() {
        // Tastatur-Hinweis "Offline ohne Textmodell": Zurueck fuehrt in die Textverbesserung (Neuaufbau).
        assertEquals(
            listOf(Screen.Home, Screen.SettingsHub, Screen.Refine, Screen.OfflineText),
            stapel(RouteRequest(AppNav.ROUTE_MODELS)),
        )
    }

    @Test fun kiZugangLiegtUeberDerTextverbesserung() {
        // Tastatur-Hinweis "KI-Zugang fehlt" (bis 3.8.6 nur der Hub, bis 3.9.1 direkt ueber dem Hub).
        assertEquals(
            listOf(Screen.Home, Screen.SettingsHub, Screen.Refine, Screen.LlmAccess),
            stapel(RouteRequest(AppNav.ROUTE_LLM_ACCESS)),
        )
    }

    @Test fun textverbesserungLiegtUeberDenEinstellungen() {
        // Hinweis im Sprachnachrichten-Fenster.
        assertEquals(listOf(Screen.Home, Screen.SettingsHub, Screen.Refine), stapel(RouteRequest(AppNav.ROUTE_REFINE)))
    }

    @Test fun modesOeffnetDieSeiteModiUeberDenEinstellungen() {
        // „Bearbeiten …“ in der Liste der eigenen Modi der Tastatur (WA-KB-SLOTS).
        assertEquals(listOf(Screen.Home, Screen.SettingsHub, Screen.Modes), stapel(RouteRequest(AppNav.ROUTE_MODES)))
    }

    @Test fun eineUnbekannteRouteLaesstDenStapelInRuhe() {
        // Die Activity ist exportiert: was sie nicht kennt, aendert nichts.
        assertEquals(listOf(Screen.Home, Screen.OfflineText), stapel(RouteRequest("unbekannt")))
    }

    @Test fun widgetsOeffnetDenTabProWidgets() {
        assertEquals(
            listOf(Screen.Home, Screen.SettingsHub, Screen.Widgets(WidgetTab.PRO)),
            stapel(RouteRequest(AppNav.ROUTE_WIDGETS)),
        )
    }

    @Test fun mitProfilOeffnetSichDessenEditor() {
        assertEquals(
            listOf(Screen.Home, Screen.SettingsHub, Screen.Widgets(WidgetTab.PRO, "p1")),
            stapel(RouteRequest(AppNav.ROUTE_WIDGETS, profileId = "p1")),
        )
    }

    @Test fun untenLiegtWieImmerDerStartScreen() {
        // Noch nicht eingerichtet: Zurueck fuehrt in den Assistenten, nicht nach Home.
        assertEquals(
            listOf(Screen.Setup(Screen.Setup.WELCOME), Screen.SettingsHub, Screen.Widgets(WidgetTab.PRO)),
            stapel(RouteRequest(AppNav.ROUTE_WIDGETS), SetupFacts()),
        )
    }
}
