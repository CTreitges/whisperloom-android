package com.chris.whisperloom.overlay

import android.app.Application
import android.content.Context
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ServiceController
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSettings

/**
 * Laufstatus des schwebenden Knopfs am echten Dienst. Seit WA-BTN-SETTING bindet die Bedienungshilfe
 * den Dienst, solange die Einstellung an ist: kein Vordergrunddienst, keine Benachrichtigung, kein
 * Neustart aus dem Hintergrund (vorher START_NOT_STICKY, CTR-205). [FloatingMicService.running] folgt dem Dienst,
 * damit Home umschaltet, wenn die Bedienungshilfe ihn loest (CTR-197).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class FloatingMicStatusTest {

    private val app: Application = ApplicationProvider.getApplicationContext()
    private var controller: ServiceController<FloatingMicService>? = null

    @Before fun aufbau() {
        app.getSharedPreferences("whisperloom", Context.MODE_PRIVATE).edit().clear().commit()
        ShadowSettings.setCanDrawOverlays(true)
    }

    @After fun abbau() {
        controller?.destroy()
    }

    private fun startService(): FloatingMicService {
        val c = Robolectric.buildService(FloatingMicService::class.java).create()
        controller = c
        return c.get()
    }

    @Test fun laufstatusFolgtDemDienst() {
        assertFalse(FloatingMicService.isRunning)
        startService()
        assertTrue(FloatingMicService.isRunning)
        controller!!.destroy() // wie unbindService der Bedienungshilfe
        controller = null
        assertFalse(FloatingMicService.isRunning)
    }

    @Test fun dienstIstGebundenOhneVordergrund() {
        val service = startService()
        assertNotNull("bindbar fuer die Bedienungshilfe", service.onBind(Intent(app, FloatingMicService::class.java)))
        assertNull("kein startForeground, keine Dauer-Benachrichtigung", shadowOf(service).lastForegroundNotification)
    }
}
