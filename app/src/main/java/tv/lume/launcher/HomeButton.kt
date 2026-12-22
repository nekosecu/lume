package tv.lume.launcher

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.Settings

/** Where the Home button goes, and how to point it here. */
object HomeButton {
    private const val STOCK = "com.google.android.apps.tv.launcherx"

    private fun component(context: Context) = ComponentName(context, HomeKeyService::class.java)

    /** The stock Google TV launcher is present and switched on, so Home goes there unless the service catches it. */
    fun needsService(context: Context): Boolean =
        runCatching { context.packageManager.getApplicationInfo(STOCK, 0).enabled }.getOrDefault(false)

    fun isDefaultHome(context: Context): Boolean = context.packageManager
        .resolveActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), PackageManager.MATCH_DEFAULT_ONLY)
        ?.activityInfo?.packageName == context.packageName

    fun works(context: Context) = HomeKeyService.running || isDefaultHome(context) && !needsService(context)

    fun isListed(context: Context): Boolean =
        Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES).orEmpty()
            .split(':').any { ComponentName.unflattenFromString(it) == component(context) }

    fun describe(context: Context) = when {
        works(context) -> context.getString(R.string.home_button_ok)
        needsService(context) -> context.getString(R.string.home_button_google)
        else -> context.getString(R.string.home_button_other)
    }

    /** The settings screen that fixes it. */
    fun fix(context: Context): List<Intent> =
        if (needsService(context)) listOf(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS), Intent(Settings.ACTION_SETTINGS))
        else listOf(Intent(Settings.ACTION_HOME_SETTINGS), Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS), Intent(Settings.ACTION_SETTINGS))

    /**
     * Android can drop the service when the app is updated. With the permission granted over adb it is
     * switched back on, but only if it was on before and the user didn't turn it off.
     */
    fun restore(context: Context) {
        if (HomeKeyService.running || !Prefs(context).homeServiceWanted || !needsService(context)) return
        if (context.checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS) != PackageManager.PERMISSION_GRANTED) return
        runCatching {
            val key = Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            val listed = Settings.Secure.getString(context.contentResolver, key).orEmpty().split(':').filter { it.isNotBlank() }
            val me = component(context)
            if (listed.any { ComponentName.unflattenFromString(it) == me }) return
            Settings.Secure.putString(context.contentResolver, key, (listed + me.flattenToString()).joinToString(":"))
            Settings.Secure.putInt(context.contentResolver, Settings.Secure.ACCESSIBILITY_ENABLED, 1)
        }
    }
}
