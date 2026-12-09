package com.chris.whisperloom.a11y

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.widget.Toast
import com.chris.whisperloom.Prefs
import com.chris.whisperloom.R

/**
 * Schnelleinstellungs-Kachel "WhisperLoom" (WA-KASSE-BUILD, [KassePause]): aktiv = Bedienungshilfe laeuft, Tipp
 * pausiert sie samt Knopf. Pausiert fuehrt ein Tipp in die Bedienungshilfen-Einstellung zum Wiedereinschalten; nie
 * eingeschaltet in die App (dort kommt vorher der Hinweis mit Zustimmung). Die Kachel liest nichts aus anderen Apps.
 */
class PauseTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        updateTile()
    }

    override fun onClick() {
        super.onClick()
        when (KassePause.tileAction(TextInserterAccessibilityService.isRunning(), Prefs(this).kassePaused)) {
            KassePause.TileAction.PAUSE -> {
                TextInserterAccessibilityService.pause()
                Toast.makeText(this, R.string.kasse_paused_toast, Toast.LENGTH_LONG).show()
                updateTile()
            }
            KassePause.TileAction.OPEN_A11Y_SETTINGS ->
                openAndCollapse(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            KassePause.TileAction.OPEN_APP ->
                packageManager.getLaunchIntentForPackage(packageName)?.let(::openAndCollapse)
        }
    }

    /** Anzeige wie der Tipp ([KassePause.tileAction]): aktiv, pausiert oder aus (nie eingeschaltet bzw. in den Einstellungen aus). */
    private fun updateTile() {
        val tile = qsTile ?: return
        val action = KassePause.tileAction(TextInserterAccessibilityService.isRunning(), Prefs(this).kassePaused)
        tile.state = if (action == KassePause.TileAction.PAUSE) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.label = getString(R.string.kasse_tile_label)
        val sub = getString(
            when (action) {
                KassePause.TileAction.PAUSE -> R.string.kasse_tile_active
                KassePause.TileAction.OPEN_A11Y_SETTINGS -> R.string.kasse_tile_paused
                KassePause.TileAction.OPEN_APP -> R.string.hst_tile_off
            },
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) tile.subtitle = sub
        tile.contentDescription = "${tile.label}, $sub"
        tile.updateTile()
    }

    companion object {
        /**
         * Kachel neu zeichnen lassen, wenn sich der Zustand ausserhalb der Kachel aendert (Kurzbefehl, Einstellungen,
         * Schalter in der App). Ohne das zeigte sie im Emulator nach dem Wiedereinschalten kurz noch "Pausiert".
         */
        fun refresh(context: Context) {
            runCatching { requestListeningState(context, ComponentName(context, PauseTileService::class.java)) }
        }
    }

    // Unter API 34 gibt es nur die Intent-Variante; ab 34 nimmt der Zweig unten die PendingIntent-Variante.
    @SuppressLint("StartActivityAndCollapseDeprecated")
    private fun openAndCollapse(intent: Intent) {
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startActivityAndCollapse(PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_IMMUTABLE))
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(intent)
        }
    }
}
