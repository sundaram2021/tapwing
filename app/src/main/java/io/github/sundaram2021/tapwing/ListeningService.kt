package io.github.sundaram2021.tapwing

import android.Manifest
import android.app.*
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.*

/** A visible, session-scoped microphone lease. Never restored after process death. */
class ListeningService : Service() {
    private val handler = Handler(Looper.getMainLooper())
    private var owner: ResultReceiver? = null
    private var handsFree: HandsFree? = null
    private val monitor = object : Runnable {
        override fun run() {
            if (available(this@ListeningService) && (handsFree?.floatingActive != true ||
                    BuildConfig.SCREEN_CONTROL || android.provider.Settings.canDrawOverlays(this@ListeningService))) handler.postDelayed(this, 500)
            else finish(PAUSED)
        }
    }

    override fun onBind(intent: Intent?) = null

    @Suppress("DEPRECATION")
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == STOP) {
            if (BuildConfig.SCREEN_CONTROL) CalculatorAccess.connected?.clicks?.revoke()
            finish()
            return START_NOT_STICKY
        }
        val receiver = intent?.getParcelableExtra<ResultReceiver>(CALLBACK)
        if (receiver == null || owner != null) {
            receiver?.send(ENDED,null)
            if (owner == null) stopSelf()
            return START_NOT_STICKY
        }
        owner = receiver
        try {
            val manager = getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(NotificationChannel(CHANNEL,"Hands-free",NotificationManager.IMPORTANCE_LOW))
            check(available(this))
            val stop = PendingIntent.getService(this,0,Intent(this,ListeningService::class.java).setAction(STOP),
                PendingIntent.FLAG_IMMUTABLE)
            val open = PendingIntent.getActivity(this,0,Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),PendingIntent.FLAG_IMMUTABLE)
            val builder = Notification.Builder(this,CHANNEL)
                .setSmallIcon(R.drawable.ic_voice).setOngoing(true).setContentIntent(open)
                .setOnlyAlertOnce(true)
                .setDeleteIntent(stop)
                .addAction(Notification.Action.Builder(null,"Stop",stop).build())
                .apply {
                    if (Build.VERSION.SDK_INT >= 31) setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
                }
            fun notification(state: Int): Notification {
                val (title, detail) = when (state) {
                    SUSPENDED -> "Voice paused" to "Tap the floating mic to resume. Stop ends the session."
                    READY -> "Hands-free session" to "May use the microphone between tasks. Tap for status."
                    WAITING -> "Between voice requests" to "Microphone may restart. Tap to return."
                    else -> "Starting voice" to "Waiting for speech recognition. Tap to return."
                }
                return builder.setContentTitle("Tapwing • $title").setContentText(detail).build()
            }
            var state = STARTING
            val initial = notification(state)
            if (Build.VERSION.SDK_INT >= 30) startForeground(43,initial,ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
            else startForeground(43,initial)
            val readiness = object : ResultReceiver(handler) {
                override fun onReceiveResult(resultCode: Int, resultData: Bundle?) {
                    if (owner !== receiver || resultCode == state) return
                    if (!available(this@ListeningService)) return finish(PAUSED)
                    state = resultCode
                    try { manager.notify(43,notification(state)) } catch (_: RuntimeException) { finish() }
                }
            }
            active = this
            receiver.send(STARTED,Bundle().apply { putParcelable(CALLBACK,readiness) })
            handler.post(monitor)
        } catch (_: RuntimeException) {
            finish()
        }
        return START_NOT_STICKY
    }

    fun begin(session: HandsFree) {
        if (active !== this || handsFree != null) {
            if (handsFree !== session) session.close()
            return
        }
        handsFree = session
        session.start()
    }

    internal val floatingActive get() = handsFree?.floatingActive == true
    internal fun resumeBubble() = handsFree?.resumeBubble()

    private fun release() {
        if (active === this) active = null
        handsFree?.close()
        handsFree = null
    }

    private fun finish(result: Int = ENDED) {
        release()
        handler.removeCallbacks(monitor)
        owner?.send(result,null)
        owner = null
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        release()
        handler.removeCallbacks(monitor)
        owner?.send(ENDED,null)
        owner = null
        super.onDestroy()
    }

    override fun onTaskRemoved(rootIntent: Intent?) = finish()

    companion object {
        var active: ListeningService? = null
            private set
        fun stopActive() { active?.finish() }

        const val CALLBACK = "callback"
        const val STARTED = 1
        const val ENDED = 2
        const val READY = 3
        const val STARTING = 4
        const val WAITING = 5
        const val PAUSED = 6
        const val SUSPENDED = 7
        private const val CHANNEL = "listening"
        private const val STOP = "stop"
        @Suppress("DEPRECATION")
        private fun micAllowed(context: Context): Boolean {
            if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) return false
            if (context.getSystemService(android.media.AudioManager::class.java).isMicrophoneMute) return false
            val mode = context.getSystemService(AppOpsManager::class.java).checkOpNoThrow(
                AppOpsManager.OPSTR_RECORD_AUDIO, android.os.Process.myUid(), context.packageName)
            return mode == AppOpsManager.MODE_ALLOWED || mode == AppOpsManager.MODE_DEFAULT
        }

        internal fun voiceAccess(context: Context) =
            context.getSystemService(PowerManager::class.java).isInteractive &&
                !context.getSystemService(KeyguardManager::class.java).isKeyguardLocked && micAllowed(context)

        internal fun notificationsAvailable(context: Context): Boolean {
            val notifications = context.getSystemService(NotificationManager::class.java)
            return notifications.areNotificationsEnabled() &&
                notifications.getNotificationChannel(CHANNEL)?.importance != NotificationManager.IMPORTANCE_NONE
        }

        fun available(context: Context) = voiceAccess(context) && notificationsAvailable(context)
    }
}
