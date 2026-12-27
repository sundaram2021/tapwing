package io.github.sundaram2021.tapwing

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.AlarmClock
import android.provider.CalendarContract
import android.provider.MediaStore
import android.provider.Settings
import io.github.sundaram2021.tapwing.core.Command
import io.github.sundaram2021.tapwing.core.AppNames

/** Only resolves local capabilities. The Activity owns the final launch and consent boundary. */
class AndroidActions(private val context: Context) {
    fun intent(command: Command): Intent? = when (command) {
        is Command.Settings -> Intent(when (command.page) {
            "Bluetooth" -> Settings.ACTION_BLUETOOTH_SETTINGS
            "Wi-Fi" -> Settings.ACTION_WIFI_SETTINGS
            "display" -> Settings.ACTION_DISPLAY_SETTINGS
            "battery" -> Settings.ACTION_BATTERY_SAVER_SETTINGS
            "accessibility" -> Settings.ACTION_ACCESSIBILITY_SETTINGS
            "sound" -> Settings.ACTION_SOUND_SETTINGS
            else -> Settings.ACTION_SETTINGS
        })
        is Command.Dial -> Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", command.number, null))
        is Command.Message -> Intent(Intent.ACTION_SENDTO, Uri.fromParts("smsto", command.number, null))
            .putExtra("sms_body", command.body)
        is Command.Search -> Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com/search")
            .buildUpon().appendQueryParameter("q", command.text).build())
        is Command.Maps -> Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=" + Uri.encode(command.query)))
        is Command.Event -> Intent(Intent.ACTION_INSERT, CalendarContract.Events.CONTENT_URI)
            .putExtra(CalendarContract.Events.TITLE, command.title)
        is Command.Timer -> Intent(AlarmClock.ACTION_SET_TIMER)
            .putExtra(AlarmClock.EXTRA_LENGTH, command.seconds)
            .putExtra(AlarmClock.EXTRA_SKIP_UI, false)
        is Command.Alarm -> Intent(AlarmClock.ACTION_SET_ALARM)
            .putExtra(AlarmClock.EXTRA_HOUR, command.hour)
            .putExtra(AlarmClock.EXTRA_MINUTES, command.minute)
            .putExtra(AlarmClock.EXTRA_SKIP_UI, false)
        is Command.Open -> launch(command.app)
    }

    // Ask Android for the current launcher list on every request. Only cache the costly label
    // loads, never a launch decision. Recheck a matching label before returning an intent.
    private data class LabelKey(val component: ComponentName, val source: String?, val label: Int)
    private var labels = emptyMap<LabelKey, String>()
    private var configuration: android.content.res.Configuration? = null
    private var expires = 0L

    @Synchronized private fun launch(app: String): Intent? {
        if (app.equals("camera", true)) return Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA)
        if (app.equals("calendar", true)) return Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_CALENDAR)
        val pm = context.packageManager
        if (app.equals("calculator", true)) {
            val shortcut = Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_CALCULATOR)
            if (shortcut.resolveActivity(pm) != null) return shortcut

            // Android 8's Calculator advertises APP_CALCULATOR on its launcher without DEFAULT.
            val calculator = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_CALCULATOR)
                .addCategory(Intent.CATEGORY_LAUNCHER)
            @Suppress("DEPRECATION")
            val candidates = pm.queryIntentActivities(calculator, 0).map { it.activityInfo }
                .filter { it.exported && it.packageName != context.packageName }
            if (candidates.isNotEmpty()) {
                val target = candidates.singleOrNull() ?: return null
                return Intent.makeMainActivity(ComponentName(target.packageName, target.name))
            }
        }
        val query = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val config = context.resources.configuration
        val now = android.os.SystemClock.elapsedRealtime()
        if (configuration != config || now >= expires) {
            configuration = android.content.res.Configuration(config)
            labels = emptyMap()
            expires = now + 60_000
        }
        val updated = HashMap<LabelKey,String>()
        var match: ComponentName? = null
        @Suppress("DEPRECATION")
        val candidates = pm.queryIntentActivities(query, 0)
        for (candidate in candidates) {
            val info = candidate.activityInfo
            if (!info.exported || info.packageName == context.packageName) continue
            val key = LabelKey(ComponentName(info.packageName,info.name), info.applicationInfo.sourceDir, candidate.labelRes)
            val old = labels[key]
            val label = if (old == null || AppNames.matches(old,app)) candidate.loadLabel(pm).toString() else old
            updated[key] = label
            if (!AppNames.matches(label,app)) continue
            if (match != null && match != key.component) return null
            match = key.component
        }
        labels = updated
        return Intent.makeMainActivity(match ?: return null)
    }
}
