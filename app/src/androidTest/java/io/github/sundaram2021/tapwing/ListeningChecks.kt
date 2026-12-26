package io.github.sundaram2021.tapwing

import android.app.Activity
import android.app.Notification
import android.app.NotificationManager
import android.content.Intent
import android.os.Bundle
import android.os.ResultReceiver
import android.os.SystemClock
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/** Isolated emulator only. Exercise the real service but never open a microphone. */
internal fun checkListeningNotification(activity: Activity) {
    check(android.os.Build.MODEL.contains("sdk") && ListeningService.available(activity))
    val manager = activity.getSystemService(NotificationManager::class.java)
    val events = LinkedBlockingQueue<Pair<Int,Bundle?>>()
    val owner = object : ResultReceiver(null) {
        override fun onReceiveResult(code: Int, data: Bundle?) {
            events.offer(code to data)
        }
    }
    fun notification() = manager.activeNotifications.singleOrNull { it.id == 43 }?.notification
    fun awaitTitle(title: String): Notification {
        val end = SystemClock.elapsedRealtime() + 5000
        do {
            val note = notification()
            if (note != null && note.extras.getCharSequence(Notification.EXTRA_TITLE) == title) {
                check(note.actions.single().title == "Stop")
                return note
            }
            SystemClock.sleep(50)
        } while (SystemClock.elapsedRealtime() < end)
        error("Missing notification: $title")
    }
    val service = Intent(activity,ListeningService::class.java).putExtra(ListeningService.CALLBACK,owner)
    check(notification() == null)
    try {
        for (ready in listOf(false,true)) {
            activity.startForegroundService(service)
            val started = checkNotNull(events.poll(5,TimeUnit.SECONDS))
            check(started.first == ListeningService.STARTED)
            @Suppress("DEPRECATION")
            val signal = checkNotNull(started.second?.getParcelable<ResultReceiver>(ListeningService.CALLBACK))
            var note = awaitTitle("Tapwing • Starting voice")
            if (ready) {
                signal.send(ListeningService.READY,null)
                note = awaitTitle("Tapwing • Hands-free session")
                repeat(2) {
                    SystemClock.sleep(1000)
                    signal.send(ListeningService.WAITING,null)
                    awaitTitle("Tapwing • Between voice requests")
                    signal.send(ListeningService.STARTING,null)
                    awaitTitle("Tapwing • Starting voice")
                    signal.send(ListeningService.READY,null)
                    note = awaitTitle("Tapwing • Hands-free session")
                }
            }
            note.actions.single().actionIntent.send()
            check(events.poll(5,TimeUnit.SECONDS)?.first == ListeningService.ENDED)
            signal.send(ListeningService.READY,null)
            SystemClock.sleep(500)
            check(notification() == null)
        }
    } finally {
        activity.stopService(service)
        activity.runOnUiThread { activity.finish() }
    }
}
