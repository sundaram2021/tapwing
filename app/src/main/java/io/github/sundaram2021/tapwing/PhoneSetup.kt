package io.github.sundaram2021.tapwing

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.widget.Toast
import io.github.sundaram2021.tapwing.core.AppAccess
import kotlinx.coroutines.*

internal class PhoneSetup(private val activity: Activity, private val scope: CoroutineScope) {
    private val prefs = activity.getSharedPreferences("voice-setup",Context.MODE_PRIVATE)
    private var loading: Job? = null

    fun open(start: () -> Unit) {
        val active = prefs.getBoolean(PhoneAccess.ENABLED,false)
        val all = active && prefs.getBoolean(PhoneAccess.ALL,false)
        val available = PhoneAccess.connected != null
        val count = prefs.getStringSet(PhoneAccess.EXCLUDED,emptySet()).orEmpty().size
        val message = if (all) {
            "Ordinary apps · $count excluded\n\n" +
                (if (available) "Drag the mic to move it. Tap to pause or resume. Say Stop or tap × to finish."
                else "Turn on Tapwing Phone control in Android Accessibility and return here.")
        } else {
            (if (active) "Your previous app choices stay in effect until you agree.\n\n" else "") +
            "Use voice to control ordinary apps, including apps you install later. During your session Android Accessibility lets Tapwing read visible controls, open apps, tap, scroll and type at your request.\n\n" +
            "Screen labels stay on this phone. Anyone nearby can give commands. Tapwing blocks known sensitive apps and fields, but cannot recognize every private screen. Exclude private apps before starting.\n\n" +
            "You can change exclusions or turn control off here. Say Stop or tap × to end a session."
        }
        AlertDialog.Builder(activity).setTitle("Phone control").setMessage(message)
            .setPositiveButton(when { !all -> "Allow ordinary apps"; !available -> "Accessibility"; else -> "Start voice" }) { _,_ ->
                if (!all) {
                    ListeningService.stopActive()
                    prefs.edit().remove(PhoneAccess.APPS).putBoolean(PhoneAccess.ALL,true)
                        .putBoolean(PhoneAccess.ENABLED,true).apply()
                }
                if (!available) settings() else if (all) start()
                else Toast.makeText(activity,"Ready. Tap Floating voice to start.",Toast.LENGTH_SHORT).show()
            }.setNeutralButton("Exclude apps") { _,_ -> exclusions { open(start) } }
            .setNegativeButton(if (active) "Turn off" else "Cancel") { _,_ ->
                if (active) {
                    prefs.edit().remove(PhoneAccess.APPS).remove(PhoneAccess.ALL).remove(PhoneAccess.ENABLED).apply()
                    ListeningService.stopActive()
                    Toast.makeText(activity,"Off. You can also disable the service in Accessibility.",Toast.LENGTH_LONG).show()
                }
            }.show()
    }

    private fun settings() {
        runCatching { activity.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
            .onFailure { Toast.makeText(activity,"Open Android Accessibility settings.",Toast.LENGTH_LONG).show() }
    }

    private fun exclusions(back: () -> Unit) {
        if (loading?.isActive == true) return
        loading = scope.launch {
            val apps = withContext(Dispatchers.IO) {
                val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
                val pm = activity.packageManager
                @Suppress("DEPRECATION")
                pm.queryIntentActivities(intent,0).filter {
                    it.activityInfo.exported && it.activityInfo.packageName != activity.packageName
                }.distinctBy { it.activityInfo.packageName }.mapNotNull {
                    val pkg = it.activityInfo.packageName
                    val label = it.loadLabel(pm).toString().filter { ch ->
                        !ch.isISOControl() && Character.getType(ch) != Character.FORMAT.toInt()
                    }.take(50)
                    if (AppAccess.ordinary(pkg,label)) pkg to label else null
                }.sortedBy { it.second.lowercase() }
            }
            if (activity.isDestroyed || activity.isFinishing || !activity.window.decorView.isShown) return@launch
            val saved = prefs.getStringSet(PhoneAccess.EXCLUDED,emptySet()).orEmpty()
            val selected = BooleanArray(apps.size) { apps[it].first in saved }
            AlertDialog.Builder(activity).setTitle("Don’t control these apps")
                .setMultiChoiceItems(apps.map { it.second + "\n" + it.first }.toTypedArray(),selected) { _,i,on ->
                    selected[i] = on
                }.setNegativeButton("Cancel") { _,_ -> back() }
                .setPositiveButton("Save") { _,_ ->
                    val excluded = saved.toMutableSet()
                    apps.forEachIndexed { i, app -> if (selected[i]) excluded.add(app.first) else excluded.remove(app.first) }
                    prefs.edit().putStringSet(PhoneAccess.EXCLUDED,excluded).apply()
                    ListeningService.stopActive()
                    back()
                }.show()
        }
    }
}
