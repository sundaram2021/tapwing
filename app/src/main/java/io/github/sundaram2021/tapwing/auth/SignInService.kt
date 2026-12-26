package io.github.sundaram2021.tapwing.auth

import android.app.*
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import io.github.sundaram2021.tapwing.R

/** Keep Android from freezing the loopback listener while the browser is foregrounded. */
class SignInService : Service() {
    private val timer = Handler(Looper.getMainLooper())

    override fun onBind(intent: Intent?) = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val channel = NotificationChannel("sign_in", "ChatGPT sign-in", NotificationManager.IMPORTANCE_LOW)
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        val note = Notification.Builder(this, channel.id)
            .setSmallIcon(R.drawable.ic_tile)
            .setContentTitle("Signing in with ChatGPT")
            .setContentText("Return to Tapwing to check progress or stop.")
            .setOngoing(true)
            .build()
        try {
            startForeground(43, note)
            timer.postDelayed({ stopSelf(startId) }, 175_000)
        } catch (_: IllegalStateException) {
            stopSelf(startId)
        }
        return START_NOT_STICKY
    }

    override fun onTimeout(startId: Int) = stopSelf(startId)
    override fun onTimeout(startId: Int, fgsType: Int) = stopSelf(startId)

    override fun onDestroy() {
        timer.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    companion object {
        private var owner: Any? = null

        // Called on main. A canceled attempt must not stop a newer retry.
        fun begin(context: Context): () -> Unit {
            val app = context.applicationContext
            val intent = Intent(app, SignInService::class.java)
            val attempt = Any()
            app.startForegroundService(intent)
            owner = attempt
            return {
                if (owner === attempt) {
                    owner = null
                    app.stopService(intent)
                }
            }
        }
    }
}
