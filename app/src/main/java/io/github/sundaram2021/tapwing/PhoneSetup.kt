package io.github.sundaram2021.tapwing

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.widget.Toast
import kotlinx.coroutines.*

/** Android grants the service broad access. Also require an explicit, local per-app choice. */
internal class PhoneSetup(private val activity: Activity, private val scope: CoroutineScope) {
    private val prefs = activity.getSharedPreferences("voice-setup",Context.MODE_PRIVATE)
    private var loading: Job? = null

    fun open(start: () -> Unit) {
        val active = prefs.getBoolean(PhoneAccess.ENABLED,false)
        val count = prefs.getStringSet(PhoneAccess.APPS,emptySet()).orEmpty().size
        val available = PhoneAccess.connected != null
        val message = if (active) {
            "Allowed apps · $count\n" +
                (if (available) "Accessibility is on. Start floating voice and allow listening in other apps. Drag the mic to move it. Tap the mic to pause or resume. Tap × to stop." else
                    "Enable Tapwing Phone control under Android Accessibility, then return here.") +
                "\n\nTry “Open YouTube and search for cats” or “Show numbers”."
        } else {
            "Start a movable microphone for hands-free tapping and typing. Choose apps, enable Tapwing Phone control in Accessibility, then return and tap Floating voice.\n\n" +
                "Android gives this service broad access to read and interact with your screen. During hands-free sessions, navigation and opening apps work across your phone. Only apps you select can be read, scrolled, tapped or typed in.\n\n" +
                "Routine navigation, searches and typing into an empty field can run immediately. Visible control labels stay on this phone. No screenshots. Anyone nearby can give commands. Avoid banking and private apps."
        }
        AlertDialog.Builder(activity).setTitle("Phone control").setMessage(message)
            .setPositiveButton(if (!active) "Choose apps" else if (!available) "Accessibility" else "Start floating voice") { _,_ ->
                if (!active) choose() else if (!available) settings() else start()
            }.apply {
                if (active) {
                    setNeutralButton("Choose apps") { _,_ -> choose() }
                    setNegativeButton("Turn off") { _,_ ->
                        prefs.edit().remove(PhoneAccess.APPS).remove(PhoneAccess.ENABLED).apply()
                        Toast.makeText(activity,"Off. You can also disable the service in Accessibility.",Toast.LENGTH_LONG).show()
                    }
                } else setNegativeButton("Cancel",null)
            }.show()
    }

    private fun settings() {
        runCatching { activity.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
            .onFailure { Toast.makeText(activity,"Open Android Accessibility settings.",Toast.LENGTH_LONG).show() }
    }

    private fun choose() {
        if (loading?.isActive == true) return
        loading = scope.launch {
            val apps = withContext(Dispatchers.IO) {
                val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
                val pm = activity.packageManager
                @Suppress("DEPRECATION")
                pm.queryIntentActivities(intent,0).filter {
                    it.activityInfo.exported && it.activityInfo.packageName != activity.packageName &&
                        PhoneAccess.eligible(it.activityInfo.packageName)
                }.distinctBy { it.activityInfo.packageName }.map {
                    it.activityInfo.packageName to it.loadLabel(pm).toString().filter { ch ->
                        !ch.isISOControl() && Character.getType(ch) != Character.FORMAT.toInt()
                    }.take(50)
                }.sortedBy { it.second.lowercase() }
            }
            if (activity.isDestroyed || activity.isFinishing || !activity.window.decorView.isShown) return@launch
            val saved = prefs.getStringSet(PhoneAccess.APPS,emptySet()).orEmpty()
            val selected = BooleanArray(apps.size) { apps[it].first in saved }
            AlertDialog.Builder(activity).setTitle("Allow screen controls in")
                .setMultiChoiceItems(apps.map { "${it.second}\n${it.first}" }.toTypedArray(),selected) { _,i,on ->
                    selected[i] = on
                }.setNegativeButton("Cancel",null)
                .setPositiveButton("Save") { _,_ ->
                    val packages = apps.indices.filter { selected[it] }.map { apps[it].first }.toSet()
                    prefs.edit().putStringSet(PhoneAccess.APPS,packages).putBoolean(PhoneAccess.ENABLED,true).apply()
                    if (PhoneAccess.connected == null) settings()
                    else Toast.makeText(activity,"Ready. Start hands-free to use controls.",Toast.LENGTH_LONG).show()
                }.show()
        }
    }
}
