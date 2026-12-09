package com.chris.whisperloom.overlay

import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowWindowManagerImpl

/**
 * WindowManager wie auf dem Geraet nach dem Neu-Binden der Bedienungshilfe (K3): Android lehnt Fenster vom Typ
 * TYPE_ACCESSIBILITY_OVERLAY mit BadTokenException ab, solange [rejectA11yOverlay] gilt — das Token der
 * Bedienungshilfe ist dann schon verworfen (Emulator-Beleg WA-ALTFIELD-REPRO logs/06-crash-addbubble.log).
 */
@Implements(className = "android.view.WindowManagerImpl", isInAndroidSdk = false)
class ShadowRejectingWindowManager : ShadowWindowManagerImpl() {

    @Implementation
    override fun addView(view: View, layoutParams: ViewGroup.LayoutParams) {
        val type = (layoutParams as? WindowManager.LayoutParams)?.type
        if (rejectA11yOverlay && type == WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY) {
            throw WindowManager.BadTokenException("Unable to add window -- token null is not valid")
        }
        super.addView(view, layoutParams)
    }

    companion object {
        @JvmStatic var rejectA11yOverlay = false
    }
}
