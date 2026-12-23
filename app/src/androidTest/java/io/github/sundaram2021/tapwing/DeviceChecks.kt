package io.github.sundaram2021.tapwing

import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Bundle
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.TextView
import io.github.sundaram2021.tapwing.auth.Vault
import io.github.sundaram2021.tapwing.capture.Frames
import org.json.JSONObject
import java.io.File
import io.github.sundaram2021.tapwing.core.*
import java.util.Random
import kotlin.math.roundToInt

/** Run on a clean test emulator. No accounts, recording, external apps, or network access. */
class DeviceChecks : Instrumentation() {
    override fun onCreate(arguments: Bundle?) {
        super.onCreate(arguments)
        argumentsForPreview = arguments?.getString("preview") == "true"
        start()
    }

    private fun View.items(): List<View> = listOf(this) + if (this is ViewGroup) {
        (0 until childCount).flatMap { getChildAt(it).items() }
    } else emptyList()

    @android.annotation.TargetApi(29)
    private fun clickDialog(label: String) {
        val timeout = SystemClock.elapsedRealtime() + 30000
        while (SystemClock.elapsedRealtime() < timeout) {
            var clicked = false
            runOnMainSync {
                val control = android.view.inspector.WindowInspector.getGlobalWindowViews()
                    .asReversed().flatMap { it.items() }.filterIsInstance<TextView>()
                    .firstOrNull { it.isShown && it.text.toString().equals(label,true) }
                    ?: return@runOnMainSync
                // AlertDialog list rows are labels. The parent ListView owns their click.
                val list = control.parent as? android.widget.ListView
                clicked = if (list != null) {
                    val pos = list.getPositionForView(control)
                    pos >= 0 && list.performItemClick(control,pos,list.getItemIdAtPosition(pos))
                } else control.performClick()
            }
            if (clicked) {
                waitForIdleSync()
                return
            }
            SystemClock.sleep(200)
        }
        error("Missing dialog action $label")
    }

    private fun roundTrip() {
        val editor = startActivitySync(Intent(targetContext,SelectionProbeActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as SelectionProbeActivity
        val monitor = addMonitor(SelectionActivity::class.java.name, null, false)
        runOnMainSync { editor.sendSelection() }
        val target = checkNotNull(waitForMonitorWithTimeout(monitor,30000))
        waitForIdleSync()
        fun tap(label: String) {
            var found = false
            runOnMainSync {
                val match = target.window.decorView.items().filterIsInstance<TextView>()
                    .firstOrNull { it.text.toString() == label && it.isShown }
                found = match?.performClick() == true
            }
            check(found) { "Missing control $label" }
            waitForIdleSync()
        }
        // The selection resembles an app command. Opening the selection must never execute it.
        tap("Edit on device")
        clickDialog("Clean up spaces")
        tap("Replace selection")
        check(editor.returned.count == 1L)
        clickDialog("Replace")
        check(editor.returned.await(30,java.util.concurrent.TimeUnit.SECONDS))
        check(editor.replacement == "open Camera")
        runOnMainSync { editor.finish() }
    }

    override fun onStart() {
        val results = Bundle()
        try {
            val intent = Intent(targetContext, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
            val activity = startActivitySync(intent)
            waitForIdleSync()
            val root = activity.window.decorView
            val checks = runCatching {
                val failures = mutableListOf<String>()
                runOnMainSync {
                    runCatching {
                        fun find(title: String) = root.items().filterIsInstance<TextView>().first { it.text.toString() == title }
                        check(find("Quick actions").isShown)
                        check(find("Hands-free mode").isShown)
                        check(root.items().none { it is ScreenPreview })
                        check(root.items().filterIsInstance<TextView>().none { it.text.toString() == "Current task" })
                        val editor = root.items().filterIsInstance<EditText>().single()
                        find("5 min timer").performClick()
                        check(find("Set a timer for 5 min").isShown)
                        val approval = find("Review in Android")
                        check(approval.isShown)
                        editor.setText("different task")
                        check(!approval.isShown)
                        find("Clear").performClick()
                        editor.setText("alarm 7:20 am")
                        root.items().first { it.contentDescription == "Send command" }.performClick()
                        check(find("Set alarm for 07:20").isShown)
                        find("Clear").performClick()
                        check(editor.text.isEmpty())
                    }.exceptionOrNull()?.let { failures.add(it.stackTraceToString()) }
                }
                check(failures.isEmpty()) { failures.first() }
                val commands = listOf("open Camera","Wi-Fi settings","timer 3 minutes","alarm 8:05 am","maps New York")
                repeat(100) { Commands.parse(commands[it % commands.size]) }
                val samples = LongArray(1000) {
                    val before = SystemClock.elapsedRealtimeNanos()
                    checkNotNull(Commands.parse(commands[it % commands.size]))
                    SystemClock.elapsedRealtimeNanos() - before
                }.sorted()
                results.putString("parser_us", "median=${samples[500]/1000} p95=${samples[949]/1000}")
                val limit = FrameBudget.forDevice(true,Link.CONSTRAINED)
                val image = Bitmap.createBitmap(576,300, Bitmap.Config.RGB_565)
                val random = Random(0L)
                val row = IntArray(image.width)
                for (y in 0 until image.height) {
                    for (i in row.indices) row[i] = random.nextInt() or 0xff000000.toInt()
                    image.setPixels(row,0,row.size,0,y,row.size,1)
                }
                val bytes = Frames.encode(image,limit)
                image.recycle()
                check(bytes.size <= limit.maxBytes)
                results.putInt("constrained_jpeg_bytes",bytes.size)
                results.putString("heap_mib",(Runtime.getRuntime().maxMemory()/1048576).toString())
                val vault = Vault(targetContext, testOnly = true)
                try {
                    val registered = vault.registration()
                    val id = registered.getString("host")
                    val updated = JSONObject().put("host",id).put("access","test-marker-do-not-store-unencrypted")
                    vault.saveIfCurrent(registered,updated)
                    check(Vault(targetContext,true).read().getString("access") == updated.getString("access"))
                    val disk = File(targetContext.noBackupFilesDir,"test-connection").readBytes()
                    check(!String(disk).contains(updated.getString("access")))
                    check(runCatching { vault.saveIfCurrent(registered, updated) }.isFailure)
                } finally {
                    vault.forget()
                }
                check(vault.read().length() == 0)
                results.putString("keystore","PASS")
                // Optional snapshot of an empty, newly constructed view with synthetic content only.
                if (argumentsForPreview) runOnMainSync {
                    val sample = Home(activity).root
                    val width = (360 * activity.resources.displayMetrics.density).roundToInt()
                    val height = (740 * activity.resources.displayMetrics.density).roundToInt()
                    sample.setPadding(36,18,36,20)
                    sample.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                        View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
                    sample.layout(0,0,width,height)
                    val preview = Bitmap.createBitmap(width,height,Bitmap.Config.ARGB_8888)
                    sample.draw(Canvas(preview))
                    targetContext.openFileOutput("synthetic.png",0).use { preview.compress(Bitmap.CompressFormat.PNG,100,it) }
                    preview.recycle()
                }
            }
            runOnMainSync { activity.finish() }
            checks.getOrThrow()
            if (android.os.Build.VERSION.SDK_INT >= 29) {
                roundTrip()
                results.putString("selection","PASS")
            } else results.putString("selection","SKIPPED - requires API 29")
            results.putString("status","PASS")
            finish(Activity.RESULT_OK,results)
        } catch (error: Throwable) {
            results.putString("status","FAIL")
            results.putString("error",error.stackTraceToString().take(2000))
            finish(Activity.RESULT_CANCELED,results)
        }
    }

    private var argumentsForPreview = false
}
