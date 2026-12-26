package io.github.sundaram2021.tapwing

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import io.github.sundaram2021.tapwing.core.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.yield

class CalculatorAccess : AccessibilityService() {
    companion object {
        @Volatile var connected: CalculatorAccess? = null
            private set
        private val packages = listOf("com.google.android.calculator", "com.android.calculator2")
    }

    internal val clicks = ClickPermit()
    @Volatile private var generation = 0L

    override fun onServiceConnected() { connected = this }
    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit
    override fun onInterrupt() {
        clicks.revoke()
        generation++
        ListeningService.stopActive()
    }
    override fun onUnbind(intent: Intent?): Boolean {
        if (connected === this) {
            clicks.revoke()
            connected = null
            ListeningService.stopActive()
        }
        return super.onUnbind(intent)
    }

    suspend fun run(task: Calculation, allowed: () -> Boolean): String {
        val intent = packages.mapNotNull { packageManager.getLaunchIntentForPackage(it) }
            .filter { it.resolveActivityInfo(packageManager, 0)?.applicationInfo?.flags?.and(ApplicationInfo.FLAG_SYSTEM) == ApplicationInfo.FLAG_SYSTEM }
            .single()
        val pkg = checkNotNull(intent.component).packageName
        clicks.revoke()
        val ticket = ++generation
        fun valid() = allowed() && generation == ticket && connected === this
        check(valid())
        startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        return task.enter(Pad(pkg, ::valid), ::valid)
    }

    private inner class Pad(val pkg: String, val valid: () -> Boolean) : Keypad {
        private fun root() = rootInActiveWindow?.takeIf {
            it.packageName == pkg && it.isVisibleToUser && it.window?.let { w -> w.isActive && w.isFocused } == true
        }

        private fun AccessibilityNodeInfo.node(id: String) =
            findAccessibilityNodeInfosByViewId("$pkg:id/$id").filter {
                it.packageName == pkg && it.windowId == windowId && it.isVisibleToUser && !it.isPassword
            }.also { check(it.size <= 1) }.singleOrNull()

        private fun AccessibilityNodeInfo.value() = text?.toString().orEmpty()
            .replace("×", "*").replace("÷", "/").replace("−", "-").replace("\u202f", "").replace(" ", "")

        private fun snapshot(root: AccessibilityNodeInfo): Display? {
            // ExactCalculator also shows a live preview in result before equals.
            val final = if (pkg == "com.android.calculator2") {
                if (root.node("clr") != null) root.node("result") else null
            } else root.node("result_final")
            val result = final?.value()?.ifEmpty { null }
            val formula = root.node("formula")?.value()
            if (formula == null && result == null) return null
            return Display(root.windowId, formula.orEmpty(), result)
        }

        private var acquired = false

        override suspend fun display(): Display? = withContext(Dispatchers.IO) { readDisplay() }

        private fun readDisplay(): Display? {
            val window = root()
            check(!acquired || window != null)
            if (window == null) return null
            // Startup can briefly expose a splash window without a Calculator display.
            val display = snapshot(window) ?: return null
            acquired = true
            return display
        }

        override suspend fun press(expected: Display, key: Char): Boolean {
            // Drain queued interruption callbacks before resolving any node.
            val permit = clicks.prepare()
            yield()
            return withContext(Dispatchers.IO) {
                dispatchKey(expected,
                    resolve = { verifiedButton(expected, key) },
                    display = { readDisplay() },
                    authorized = {
                        root()?.windowId == expected.window && valid() && isActive && clicks.claim(permit)
                    },
                    click = { it.performAction(AccessibilityNodeInfo.ACTION_CLICK) })
            }
        }

        private fun verifiedButton(expected: Display, key: Char): AccessibilityNodeInfo? {
            val id = when (key) {
                '*' -> "op_mul"
                '/' -> "op_div"
                '+' -> "op_add"
                '-' -> "op_sub"
                '=' -> "eq"
                else -> "digit_$key"
            }
            val root = root() ?: return null
            val button = root.node(id) ?: return null
            if (root.windowId != expected.window || !button.refresh() || !button.isEnabled ||
                !button.isClickable || !button.isVisibleToUser || button.isEditable ||
                button.viewIdResourceName != "$pkg:id/$id") return null
            return button
        }
    }
}
