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
    private val controls = IntentFilter(action)
    private var registered = false
    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (!host.isInPictureInPictureMode) return
            if (intent.action == action) stop()
        }
    }

    private fun control(name: String, label: String, icon: Int): RemoteAction {
        val intent = PendingIntent.getBroadcast(host, 0, Intent(name).setPackage(host.packageName),
            PendingIntent.FLAG_IMMUTABLE)
        return RemoteAction(Icon.createWithResource(host, icon), label, label, intent)
    }

    private fun params(): PictureInPictureParams {
        return PictureInPictureParams.Builder()
            .setAspectRatio(Rational(2, 1))
            .setActions(listOf(control(action, "Stop", R.drawable.ic_stop)))
            .build()
    }

    fun enter(): Boolean {
        if (!host.packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)) return false
        return try {
            host.enterPictureInPictureMode(params())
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
            host.registerReceiver(receiver, controls, Context.RECEIVER_NOT_EXPORTED)
        } else registerLegacyReceiver()
        registered = active
    }

    // API 26–32 have no NOT_EXPORTED flag. Limit the sender by signing certificate.
    @android.annotation.SuppressLint("UnspecifiedRegisterReceiverFlag")
    private fun registerLegacyReceiver() {
        host.registerReceiver(receiver, controls, "${host.packageName}.PIP_CONTROL", null)
    }
}
