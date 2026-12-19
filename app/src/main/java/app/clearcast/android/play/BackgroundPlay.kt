package app.clearcast.android.play

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import app.clearcast.android.ClearcastApp
import app.clearcast.android.MainActivity
import app.clearcast.android.R
import app.clearcast.android.Words
import app.clearcast.android.ui.Feedback
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * Whether Android lets Clearcast keep playing off screen.
 *
 * MuditaOS runs MediaTek's DuraSpeed, which marks apps "Restricted" in Android's battery settings (Mudita's own
 * players are on its allow list), and doesn't always lift it again. A restricted app's player loses its
 * foreground status as soon as the app leaves the screen: Android stops the service a minute later and kills the
 * app for using CPU in the background some 10 to 15 minutes after that, so playback stops. No app can lift it;
 * the listener can. Android's battery page for the app (Unrestricted) crashes on MuditaOS 1.6, and its App info
 * has no Battery row, so there it's the Battery optimization list: choosing Don't optimize lifts Restricted too,
 * but only as a change (Optimize, then Don't optimize, if Clearcast was already there). Android's one-tap
 * "always run in background" question doesn't lift it, so Clearcast doesn't ask it.
 */
object BackgroundPlay {
    val blocked = MutableStateFlow(false)
    /** Sent to Android's settings; says how it went on return. */
    private var sentToSettings = false

    val mudita get() = Build.MANUFACTURER.equals("Mudita", ignoreCase = true)

    fun check(ctx: Context): Boolean {
        val b = Build.VERSION.SDK_INT >= 28 && ctx.getSystemService(ActivityManager::class.java).isBackgroundRestricted
        blocked.value = b
        return b
    }

    /** Already set to Don't optimize: choosing it again changes nothing, so it takes Optimize first. */
    fun unoptimized(ctx: Context) = ctx.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(ctx.packageName)

    /**
     * Android's battery page for Clearcast, or on MuditaOS the Battery optimization list. Opened from the app's
     * screen, it goes on Clearcast's own stack, so Back returns here and not to a Settings page left open before.
     */
    fun open(ctx: Context) {
        val pkg = Uri.parse("package:" + ctx.packageName)
        val intents = buildList {
            if (!mudita) add(Intent("android.settings.VIEW_ADVANCED_POWER_USAGE_DETAIL", pkg))
            add(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
            add(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pkg))
        }
        val fromScreen = ctx is android.app.Activity
        sentToSettings = intents.any { i ->
            runCatching { ctx.startActivity(if (fromScreen) i else i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess
        }
    }

    /** Playing from the app while blocked: the bar says so, with Allow (the steps), at most once a day. */
    fun offer(ctx: Context) {
        if (!check(ctx)) return
        val settings = ClearcastApp.settings
        val now = System.currentTimeMillis()
        if (now - settings.backgroundOfferedAt < 24 * 3600_000L) return
        settings.backgroundOfferedAt = now
        Feedback.show(Words.of(R.string.settings_background_offer), seconds = 12, actionLabel = Words.of(R.string.settings_background_allow)) {
            ctx.startActivity(Intent(ctx, MainActivity::class.java).putExtra(MainActivity.OPEN, MainActivity.OPEN_BACKGROUND)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }

    /** Back on screen: re-reads the setting, and after Android's settings says whether it worked. */
    fun onAppResumed(ctx: Context) {
        val b = check(ctx)
        if (!sentToSettings) return
        sentToSettings = false
        Feedback.show(Words.of(if (b) R.string.settings_background_still_blocked else R.string.settings_background_now_on))
    }
}
