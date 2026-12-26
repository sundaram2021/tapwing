package io.github.sundaram2021.tapwing

import android.app.Activity
import android.app.PendingIntent
import android.app.PictureInPictureParams
import android.app.RemoteAction
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.drawable.Icon
import android.os.Build
import android.util.Rational

/** System PiP keeps the other task interactive without an overlay permission. */
class CompactWindow(private val host: Activity, private val stop: () -> Unit) {
    private val action = "${host.packageName}.STOP_PIP"
    private var registered = false
    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == action && host.isInPictureInPictureMode) stop()
        }
    }

    fun enter(): Boolean {
        if (!host.packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)) return false
        val intent = PendingIntent.getBroadcast(host, 0, Intent(action).setPackage(host.packageName),
            PendingIntent.FLAG_IMMUTABLE)
        val control = RemoteAction(Icon.createWithResource(host, R.drawable.ic_stop), "Stop", "Stop task", intent)
        val params = PictureInPictureParams.Builder()
            .setAspectRatio(Rational(2, 1))
            .setActions(listOf(control))
            .build()
        return try {
            host.enterPictureInPictureMode(params)
        } catch (_: IllegalStateException) {
            false
        } catch (_: SecurityException) {
            false
        }
    }

    fun observe(active: Boolean) {
        if (registered == active) return
        if (!active) {
            host.unregisterReceiver(receiver)
        } else if (Build.VERSION.SDK_INT >= 33) {
            host.registerReceiver(receiver, IntentFilter(action), Context.RECEIVER_NOT_EXPORTED)
        } else registerLegacyReceiver()
        registered = active
    }

    // API 26–32 have no NOT_EXPORTED flag. Limit the sender by signing certificate.
    @android.annotation.SuppressLint("UnspecifiedRegisterReceiverFlag")
    private fun registerLegacyReceiver() {
        host.registerReceiver(receiver, IntentFilter(action), "${host.packageName}.PIP_CONTROL", null)
    }
}
