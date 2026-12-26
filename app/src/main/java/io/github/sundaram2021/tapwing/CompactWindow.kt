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
class CompactWindow(private val host: Activity, private val stop: () -> Unit,
                    private val pause: () -> Unit, private val review: () -> Unit) {
    private val action = "${host.packageName}.STOP_PIP"
    private val toggle = "${host.packageName}.PAUSE_PIP"
    private val snapshot = "${host.packageName}.REVIEW_PIP"
    private val controls = IntentFilter(action).apply { addAction(toggle); addAction(snapshot) }
    private var registered = false
    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (!host.isInPictureInPictureMode) return
            when (intent.action) {
                action -> stop()
                toggle -> pause()
                snapshot -> review()
            }
        }
    }

    private fun control(name: String, label: String, icon: Int): RemoteAction {
        val intent = PendingIntent.getBroadcast(host, 0, Intent(name).setPackage(host.packageName),
            PendingIntent.FLAG_IMMUTABLE)
        return RemoteAction(Icon.createWithResource(host, icon), label, label, intent)
    }

    private fun params(state: SessionState): PictureInPictureParams {
        val actions = mutableListOf<RemoteAction>()
        if (state.screenSharing) {
            if (!state.paused) actions += control(snapshot, "Review frame", R.drawable.ic_photo)
            actions += if (state.paused) control(toggle, "Resume", android.R.drawable.ic_media_play)
                else control(toggle, "Pause", android.R.drawable.ic_media_pause)
        }
        actions += control(action, "Stop", R.drawable.ic_stop)
        return PictureInPictureParams.Builder()
            .setAspectRatio(Rational(2, 1))
            .setActions(actions)
            .build()
    }

    fun refresh(state: SessionState) {
        if (registered) host.setPictureInPictureParams(params(state))
    }

    fun enter(state: SessionState): Boolean {
        if (!host.packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)) return false
        return try {
            host.enterPictureInPictureMode(params(state))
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
