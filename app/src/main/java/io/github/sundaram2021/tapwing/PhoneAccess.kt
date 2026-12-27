package io.github.sundaram2021.tapwing

import android.accessibilityservice.AccessibilityService
import android.app.KeyguardManager
import android.content.Intent
import android.graphics.Rect
import android.os.*
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo as Node
import android.view.accessibility.AccessibilityWindowInfo
import io.github.sundaram2021.tapwing.core.*
import kotlinx.coroutines.*

/** User-directed control for people with limited hand mobility. No event history or screen uploads. */
class PhoneAccess : AccessibilityService() {
    companion object {
        @Volatile var connected: PhoneAccess? = null
            private set
        const val ENABLED = "phoneControl"
        const val APPS = "phoneApps"
        private const val CHANGED = "The screen changed. Show numbers again."
        private const val BLOCKED = "Choose an allowed app in Phone control first."
        private const val REFUSED = "That control is unavailable. Nothing changed."
        private val protected = Regex(
            """(?:^|\.)(?:settings|systemui|permissioncontroller|packageinstaller|authenticator|keychain|passwordmanager|wallet|banking|payments|incallui|dialer|inputmethod|installer)(?:\.|$)""")
        fun eligible(pkg: String) = pkg != "android" && !protected.containsMatchIn(pkg.lowercase())
    }
    private val preferences by lazy { getSharedPreferences("voice-setup",MODE_PRIVATE) }
    private val apps get() = preferences.getStringSet(APPS, emptySet()).orEmpty()
    private val review = PhoneReview()
    private val actions by lazy { AndroidActions(this) }
    private var bar: ControlOverlay? = null
    private var confirmationCue: String? = null
    @Volatile private var owner: Any? = null
    @Volatile private var epoch = 0L
    private val handler = Handler(Looper.getMainLooper())
    private val expire = Runnable { reset() }


    override fun onServiceConnected() { connected = this }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (owner == null || event == null || event.packageName == packageName) return
        if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED ||
            event.eventType == AccessibilityEvent.TYPE_VIEW_SCROLLED) {
            epoch++
            reset()
        }
    }

    override fun onInterrupt() {
        if (owner != null) {
            detach(owner)
            ListeningService.stopActive()
        }
    }
    override fun onUnbind(intent: Intent?): Boolean {
        if (connected === this) {
            connected = null
            onInterrupt()
        }
        return super.onUnbind(intent)
    }

    internal fun attach(session: Any, pause: () -> Unit, stop: () -> Unit): Boolean {
        if (connected !== this || owner != null || !preferences.getBoolean(ENABLED,false)) return false
        val overlay = ControlOverlay(this)
        return try {
            overlay.open(pause,stop)
            bar = overlay
            owner = session
            true
        } catch (_: RuntimeException) {
            overlay.close()
            false
        }
    }
    internal fun update(session: Any, value: String) {
        if (owner === session) bar?.update(if (value == "Listening") confirmationCue ?: value else value)
    }
    internal fun detach(session: Any?) {
        if (owner !== session) return
        owner = null
        epoch++
        reset()
        bar?.close()
        bar = null
    }
    private fun reset() {
        handler.removeCallbacks(expire)
        review.clear()
        if (confirmationCue != null) bar?.update("Hands-free")
        confirmationCue = null
        bar?.hide()
    }
    internal fun discard(session: Any) {
        if (owner === session) reset()
    }
    private fun unlocked() = getSystemService(PowerManager::class.java).isInteractive &&
        !getSystemService(KeyguardManager::class.java).isKeyguardLocked
    private fun approved(pkg: String) = pkg != packageName && eligible(pkg) && pkg in apps

    private class Surface(val screen: PhoneScreen, val nodes: List<Node>, val scroll: List<Node>)
    private fun activeRoot(): Node? {
        val root = rootInActiveWindow ?: return null
        val window = root.window ?: return null
        return root.takeIf { window.type == AccessibilityWindowInfo.TYPE_APPLICATION &&
            window.isFocused && window.isActive && approved(it.packageName?.toString().orEmpty()) }
    }

    private fun describe(node: Node): Control? {
        if (!node.isEnabled || !node.isVisibleToUser || node.isPassword) return null
        if (Build.VERSION.SDK_INT >= 34 && node.isAccessibilityDataSensitive) return null
        val editor = node.isEditable && node.isFocused
        if (!node.isClickable && !editor) return null
        val rect = Rect()
        node.getBoundsInScreen(rect)
        if (rect.isEmpty) return null
        val name = (if (node.isEditable) node.hintText ?: node.contentDescription ?: "Text field"
            else node.contentDescription ?: node.text)?.toString()?.trim() ?: return null
        if (!review.permitted(name)) return null
        return Control(name,node.viewIdResourceName,rect.left,rect.top,rect.right,rect.bottom,
            editor,editor && (node.isShowingHintText || node.text.isNullOrEmpty()))
    }

    private suspend fun inspect(valid: () -> Boolean): Surface? = withContext(Dispatchers.IO) {
        if (!valid()) return@withContext null
        // A previous click or edit may have changed a label without changing windows.
        // Re-fetch the tree for each request, including confirmation, without subscribing to text events.
        val fresh = Build.VERSION.SDK_INT >= 33 && clearCache()
        val root = activeRoot() ?: return@withContext null
        val pkg = root.packageName.toString()
        val pending = java.util.ArrayDeque<Node>()
        val found = mutableListOf<Pair<Control, Node>>()
        val scrolling = mutableListOf<Node>()
        pending.add(root)
        var count = 0
        while (pending.isNotEmpty()) {
            ensureActive()
            if (++count > 240 || count % 24 == 0 && !valid()) return@withContext null
            val node = pending.removeFirst()
            if (!fresh && !node.refresh()) return@withContext null
            if (node.windowId != root.windowId || node.packageName?.toString() != pkg) continue
            if (node.isPassword || Build.VERSION.SDK_INT >= 34 && node.isAccessibilityDataSensitive)
                return@withContext null
            if (node.isVisibleToUser && node.isEnabled && node.isScrollable) scrolling.add(node)
            describe(node)?.let { found.add(it to node) }
            if (node.childCount > 240 - count - pending.size) return@withContext null
            for (i in 0 until node.childCount) node.getChild(i)?.let { pending.add(it) }
        }
        val ordered = found.sortedWith(compareBy({ it.first.top }, { it.first.left })).take(20)
        Surface(PhoneScreen(pkg,root.windowId,ordered.map { it.first }),ordered.map { it.second },scrolling)
    }

    internal suspend fun runCommand(session: Any, command: PhoneCommand, allowed: () -> Boolean): String {
        val stamp = epoch
        fun valid() = owner === session && connected === this && epoch == stamp &&
            preferences.getBoolean(ENABLED,false) && allowed() && unlocked()
        if (!valid()) return "Control interrupted."
        if (command !is PhoneCommand.Confirm) {
            review.cancelPending()
            confirmationCue = null
        }
        if (command == PhoneCommand.MoveBar) return bar?.move() ?: REFUSED
        if (command == PhoneCommand.Hide) { reset(); return "Hidden." }
        if (command is PhoneCommand.Navigate) {
            reset()
            val code = when (command) {
                PhoneCommand.Navigate.HOME -> GLOBAL_ACTION_HOME
                PhoneCommand.Navigate.BACK -> GLOBAL_ACTION_BACK
                PhoneCommand.Navigate.RECENTS -> GLOBAL_ACTION_RECENTS
                PhoneCommand.Navigate.NOTIFICATIONS -> GLOBAL_ACTION_NOTIFICATIONS
                PhoneCommand.Navigate.QUICK_SETTINGS -> GLOBAL_ACTION_QUICK_SETTINGS
            }
            return if (valid() && performGlobalAction(code)) "Done." else "Navigation unavailable."
        }
        if (command is PhoneCommand.Launch) {
            reset()
            val intent = withContext(Dispatchers.IO) { actions.intent(command.command) }
                ?: return "No unique app found."
            if (!valid()) return "Launch canceled."
            startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            return "Opening."
        }
        val surface = withTimeoutOrNull(3500) {
            val first = inspect(::valid) ?: return@withTimeoutOrNull null
            // An accessibility tree can be temporarily empty while Android attaches a new layout.
            if (command in listOf(PhoneCommand.Numbers,PhoneCommand.Read) &&
                first.screen.controls.isEmpty() && valid()) {
                delay(120)
                inspect(::valid)?.takeIf { it.screen.window == first.screen.window && it.screen.app == first.screen.app }
            } else first
        }
            ?: return BLOCKED.also { reset() }
        val screen = surface.screen
        if (!valid()) return CHANGED.also { reset() }
        val now = SystemClock.elapsedRealtime()
        if (command is PhoneCommand.Scroll) {
            reset()
            val scroll = surface.scroll.singleOrNull() ?: return "I need one scrollable area."
            val move = if (command.forward) Node.ACTION_SCROLL_FORWARD else Node.ACTION_SCROLL_BACKWARD
            return if (scroll.refresh() && scroll.isVisibleToUser && scroll.isScrollable &&
                activeRoot()?.windowId == screen.window && valid() && scroll.performAction(move))
                "Scrolled." else "Can't scroll further."
        }
        if (command is PhoneCommand.Confirm) {
            val approved = review.take(screen,now,command.typing)
            reset()
            if (approved == null) return CHANGED
            val node = surface.nodes[approved.index]
            val old = screen.controls[approved.index]
            val params = approved.text?.let { Bundle().apply {
                putCharSequence(Node.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,it)
            } }
            val action = when {
                params != null -> Node.ACTION_SET_TEXT
                node.isEditable && !node.isFocused && node.actionList.any { it.id == Node.ACTION_FOCUS } ->
                    Node.ACTION_FOCUS
                else -> Node.ACTION_CLICK
            }
            if (!node.refresh() || describe(node) != old || node.windowId != screen.window ||
                node.packageName?.toString() != screen.app || activeRoot()?.windowId != screen.window ||
                node.actionList.none { it.id == action } || !valid()) return CHANGED
            return if (node.performAction(action,params)) "Action requested." else REFUSED
        }
        if (screen.controls.isEmpty()) return "No supported buttons here.".also { reset() }
        when (command) {
            PhoneCommand.Numbers, PhoneCommand.Read -> {
                reset()
                review.number(screen,now)
                bar?.show(screen.controls)
                handler.postDelayed(expire,30000)
                if (command == PhoneCommand.Read) return screen.controls.take(6).mapIndexed { i, target ->
                    "${i+1}. ${target.name.take(28)}"
                }.joinToString(". ").take(165)
                return "${screen.controls.size} controls. Choose by number."
            }
            is PhoneCommand.Target, is PhoneCommand.Type -> {
                val text = (command as? PhoneCommand.Type)?.text
                val index = if (command is PhoneCommand.Target) review.find(screen,command.label,now)
                    else screen.controls.indices.singleOrNull { screen.controls[it].editor && screen.controls[it].empty }
                if (index == null) return if (text == null) "No unique match. Number the buttons first."
                    else "Focus one empty text field first."
                val label = screen.controls[index].name
                if (command is PhoneCommand.Target && command.pointOnly) {
                    reset()
                    review.number(screen,now)
                    bar?.show(screen.controls,index)
                    handler.postDelayed(expire,30000)
                    return "$label is number ${index + 1}."
                }
                if (!review.stage(screen,index,text,now)) return REFUSED
                confirmationCue = if (text == null) "Say “confirm tap”" else "Say “confirm typing”"
                bar?.show(screen.controls,index)
                handler.removeCallbacks(expire)
                handler.postDelayed(expire,15000)
                return if (text == null) "Tap $label? Say confirm followed by tap."
                    else "Type ${text.length} characters in $label? Say confirm followed by typing."
            }
            else -> return REFUSED
        }
    }
}
