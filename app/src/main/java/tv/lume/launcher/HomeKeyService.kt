package tv.lume.launcher

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.os.SystemClock
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent

/**
 * For Google TV, which sends the Home button to its own launcher whatever the default home app is.
 * On other devices choosing Lume as the home app is enough, and this stays off.
 *
 * It is told about the Home key and about the stock launcher coming to the front; its configuration
 * asks for no other app's events and no access to what is on screen. Approach from Flix Launcher (MIT).
 */
class HomeKeyService : AccessibilityService() {
    private var lastOpened = 0L

    override fun onServiceConnected() {
        current = this
        Prefs(this).homeServiceWanted = true
    }

    override fun onKeyEvent(event: KeyEvent): Boolean {
        if (event.keyCode != KeyEvent.KEYCODE_HOME) return false
        if (event.action == KeyEvent.ACTION_UP) open()
        return true
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event?.className?.toString() == STOCK_HOME) open()
    }

    private fun open() {
        // One press can bring several window changes with it.
        val now = SystemClock.uptimeMillis()
        if (now - lastOpened < 700) return
        lastOpened = now
        startActivity(Intent(this, HomeActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP))
    }

    override fun onUnbind(intent: Intent?): Boolean {
        if (current === this) current = null
        // Switched off in Settings, as opposed to dropped for an update: leave it off.
        if (!HomeButton.isListed(this)) Prefs(this).homeServiceWanted = false
        return super.onUnbind(intent)
    }

    override fun onInterrupt() {}

    companion object {
        @Volatile private var current: HomeKeyService? = null
        val running get() = current != null
        private const val STOCK_HOME = "com.google.android.apps.tv.launcherx.home.HomeActivity"
    }
}
