package io.github.sundaram2021.tapwing

import android.content.Intent
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityNodeInfo as Node
import android.view.accessibility.AccessibilityWindowInfo
import android.widget.TextView
import io.github.sundaram2021.tapwing.core.*
import kotlinx.coroutines.*
import kotlin.math.roundToInt

/**
 * A single user-directed operation. No screen content is passed to the model.
 * Package, window and node identity are rechecked at dispatch. Never retry a mutation.
 */
internal class LiveScreen(
    private val service: PhoneAccess,
    private val cursor: ControlOverlay,
    private val actions: AndroidActions,
    private val enabled: () -> Boolean,
    private val approved: (String) -> Boolean
) {
    private companion object {
        const val YOUTUBE = "com.google.android.youtube"
        const val GOOGLE = "com.google.android.googlequicksearchbox"
        const val CHANGED = "The screen changed. I stopped."
        const val DENIED = "This app or control is protected or excluded."
        val names = setOf("search","search youtube","search google","search videos","search books",
            "खोजें","खोज","सर्च","youtube पर खोजें","सर्च करें")
        val fieldIds = setOf("search_edit_text","search_box","search_src_text","search_field","search_input","search_text_field")
        val ad = Regex("""\b(?:ads?|sponsored|shorts|promotion|buy|shop|subscribe|advertisement|download|install|playlist)\b""",RegexOption.IGNORE_CASE)
        val videoMark = Regex("""\b(?:views?|watch later|minutes?|seconds?|video)\b|वीडियो|व्यू""",RegexOption.IGNORE_CASE)
    }

    private class Halt(val reason: String) : RuntimeException()
    private fun requireLive() { if (!enabled()) throw Halt("Voice control was interrupted.") }
    private fun requireApp(pkg: String) {
        requireLive()
        if (!approved(pkg)) throw Halt(DENIED)
    }
    private var lastWindow = -1
    private val wm = service.getSystemService(WindowManager::class.java)
    private fun dp(n: Int) = (service.resources.displayMetrics.density * n).roundToInt()
    private val validator = PhoneReview()

    /** A temporary launcher with the installed app's real icon and a single activation listener. */
    private suspend fun open(app: String): String {
        requireLive()
        val intent = withContext(Dispatchers.IO) {
            val known = when (app) {
                "YouTube" -> YOUTUBE
                "Google" -> GOOGLE
                else -> null
            }
            known?.let { service.packageManager.getLaunchIntentForPackage(it) } ?: actions.intent(Command.Open(app))
        }
            ?: throw Halt("I couldn't find one app named $app.")
        val pm = service.packageManager
        val target = intent.component ?: intent.resolveActivity(pm) ?: throw Halt("I couldn't resolve $app.")
        val pkg = target.packageName
        if (app == "YouTube" && pkg != YOUTUBE || app == "Google" && pkg != GOOGLE)
            throw Halt("I couldn't verify the requested app.")
        requireApp(pkg)
        val icon = withContext(Dispatchers.IO) { runCatching { pm.getActivityIcon(target) }.getOrNull() }
            ?: throw Halt("I couldn't load the app icon.")
        requireLive()
        val chip = TextView(service).apply {
            text = app
            contentDescription = "Open $app"
            textSize = 16f
            setTextColor(0xff162445.toInt())
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12),dp(10),dp(20),dp(10))
            isSingleLine = true
            ellipsize = android.text.TextUtils.TruncateAt.END
            maxWidth = dp(276)
            background = GradientDrawable().apply {
                setColor(0xfff5f9ff.toInt())
                setStroke(dp(2),0xff5388f5.toInt())
                cornerRadius = dp(36).toFloat()
            }
            icon.setBounds(0,0,dp(44),dp(44))
            setCompoundDrawables(icon,null,null,null)
            compoundDrawablePadding = dp(11)
            setOnClickListener {
                requireLive()
                requireApp(pkg)
                service.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
        }
        val layout = WindowManager.LayoutParams(-2,-2,WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_SECURE,android.graphics.PixelFormat.TRANSLUCENT).apply {
            gravity = Gravity.CENTER
            title = "Tapwing launcher"
        }
        val previous = visibleRoot()?.takeIf { it.packageName?.toString() == pkg }?.windowId
        try {
            wm.addView(chip,layout)
            await(900,"Launcher unavailable.") { chip.takeIf { it.isShown && it.width > 0 } }
            val pos = IntArray(2)
            chip.getLocationOnScreen(pos)
            val targetIcon = Control("Open",null,pos[0]+dp(12),pos[1]+dp(10),pos[0]+dp(56),pos[1]+dp(54))
            point(targetIcon)
            val now = IntArray(2)
            chip.getLocationOnScreen(now)
            if (!chip.isShown || !pos.contentEquals(now) || !chip.performClick()) throw Halt(CHANGED)
        } finally {
            if (chip.parent != null) runCatching { wm.removeViewImmediate(chip) }
        }
        val launched = SystemClock.uptimeMillis()
        await(4800,"Android didn't bring $app to the front.") {
            visibleRoot()?.takeIf { it.packageName?.toString() == pkg &&
                (it.windowId != previous || SystemClock.uptimeMillis() - launched >= 420) }
        }
        return pkg
    }

    private suspend fun <T:Any> await(ms: Long, failure: String, probe: suspend () -> T?): T {
        val start = SystemClock.uptimeMillis()
        do {
            currentCoroutineContext().ensureActive()
            requireLive()
            probe()?.let { return it }
            delay(if (SystemClock.uptimeMillis() - start < 300) 32 else 85)
        } while (SystemClock.uptimeMillis() - start < ms)
        throw Halt(failure)
    }

    private suspend fun point(control: Control) {
        requireLive()
        if (!cursor.reach(control,hold = true)) throw Halt("The pointer couldn't reach the target.")
        currentCoroutineContext().ensureActive()
        requireLive()
    }

    private fun visibleRoot(): Node? {
        val node = service.rootInActiveWindow ?: return null
        val window = node.window ?: return null
        return node.takeIf { window.type == AccessibilityWindowInfo.TYPE_APPLICATION &&
            window.isActive && window.isFocused }
    }

    private fun root(pkg: String): Node? {
        requireApp(pkg)
        if (Build.VERSION.SDK_INT >= 33) service.clearCache()
        val root = visibleRoot() ?: return null
        if (root.packageName?.toString() != pkg) throw Halt(CHANGED)
        return root
    }

    private fun Node.safe(pkg: String) = windowId == lastWindow && packageName?.toString() == pkg &&
        !isPrivateControl()
    private fun Node.bounds() = Rect().also { getBoundsInScreen(it) }
    private fun Node.key() = viewIdResourceName?.substringAfterLast('/').orEmpty()
    private fun Node.label() = (if (isEditable) hintText ?: contentDescription else contentDescription ?: text)
        ?.toString()?.trim().orEmpty()
    private fun Node.empty() = isShowingHintText || text.isNullOrEmpty()
    private fun Node.ordinaryInput(): Boolean {
        val fieldType = inputType
        val normal = (fieldType and android.text.InputType.TYPE_MASK_CLASS) == android.text.InputType.TYPE_CLASS_TEXT
        return (normal || fieldType == 0) && (fieldType and android.text.InputType.TYPE_MASK_VARIATION) !in setOf(
            android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD,android.text.InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD,
            android.text.InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD) &&
            validator.permitted(label().ifBlank { "Text field" })
    }
    private fun Node.editor() = isEditable && ordinaryInput() && (label().lowercase() in names ||
        label().startsWith("Search ",true) || key() in fieldIds)
    private fun Node.searchButton() = !isEditable && isClickable && !isCheckable &&
        (label().lowercase() in names || label().startsWith("Search ",true) &&
            key() in setOf("search","search_button","action_search","menu_search") && validator.permitted(label()))
    private fun Node.control(): Control {
        val b = bounds()
        if (b.isEmpty) throw Halt(CHANGED)
        return Control(label(),viewIdResourceName,b.left,b.top,b.right,b.bottom,isEditable,isEditable && empty())
    }

    // Limit inspection to the current app. Stop before reading password or sensitive content.
    private suspend fun scan(pkg: String): List<Node> = withContext(Dispatchers.IO) {
        val parent = root(pkg) ?: return@withContext emptyList()
        lastWindow = parent.windowId
        val queue = java.util.ArrayDeque<Node>()
        val found = ArrayList<Node>()
        queue.add(parent)
        var count = 0
        while (queue.isNotEmpty()) {
            ensureActive()
            if (++count > 512) throw Halt("This screen has too many controls.")
            if (count % 20 == 0) requireApp(pkg)
            val node = queue.removeFirst()
            if (!node.safe(pkg)) throw Halt("I stopped at a protected screen.")
            if (node.isVisibleToUser && node.isEnabled && !node.bounds().isEmpty) found.add(node)
            if (node.childCount > 512 - count - queue.size) throw Halt("This screen has too many controls.")
            for (i in 0 until node.childCount) node.getChild(i)?.let { queue.add(it) }
        }
        found
    }

    private fun checkNode(pkg: String,node: Node) {
        requireApp(pkg)
        if (!node.refresh() || !node.safe(pkg) || !node.isEnabled || !node.isVisibleToUser)
            throw Halt("The control is no longer available.")
        if (visibleRoot()?.windowId != node.windowId) throw Halt("The active window changed.")
    }

    private fun checkNode(pkg: String,node: Node,control: Control) {
        checkNode(pkg,node)
        if (node.control() != control) throw Halt("The target changed before the click.")
    }

    // Android can move a field while the app or IME settles. Reposition the pointer
    // on that same node only. Never reselect by label, retry a click or replay a write.
    private suspend fun follow(pkg: String,node: Node,initial: Control,first: Boolean = true): Control {
        var anchor = initial
        repeat(3) { attempt ->
            if (first || attempt > 0) point(anchor)
            checkNode(pkg,node)
            val now = node.control()
            if (now == anchor) return now
            if (now.name != anchor.name || now.id != anchor.id || now.editor != anchor.editor ||
                now.empty != anchor.empty) throw Halt("The target or its contents changed.")
            anchor = now
        }
        throw Halt("The control is still moving.")
    }

    private suspend fun tap(pkg: String,node: Node) {
        follow(pkg,node,node.control())
        if (node.isCheckable || !node.isClickable || !node.performAction(Node.ACTION_CLICK))
            throw Halt("This control didn't accept the tap.")
    }

    private suspend fun type(pkg: String,node: Node,query: String) {
        if (query.length !in 1..300 || !PhoneCommand.safeText(query) || !node.isFocused ||
            !node.isEditable || !node.empty()) throw Halt("I need an empty, focused field.")
        var anchor = node.control()
        val glyphs = java.text.BreakIterator.getCharacterInstance().apply { setText(query) }
        var previous = ""
        val step = (query.length + 5) / 6
        // A bounded number of real field updates. Leave any user edits untouched.
        while (previous != query) {
            currentCoroutineContext().ensureActive()
            val until = glyphs.following((previous.length + step - 1).coerceAtMost(query.lastIndex))
            val part = if (until < 0) query else query.substring(0,until)
            anchor = follow(pkg,node,anchor.copy(empty = previous.isEmpty()),previous.isEmpty())
            if (!node.isFocused || !node.isEditable || !node.ordinaryInput())
                throw Halt("The active field changed while typing.")
            if (previous.isNotEmpty() && node.text?.toString() != previous)
                throw Halt("The draft changed while typing.")
            val args = Bundle().apply { putCharSequence(Node.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,part) }
            if (!node.performAction(Node.ACTION_SET_TEXT,args)) throw Halt("This field didn't accept typing.")
            previous = part
            delay(26)
            if (!node.refresh() || !node.safe(pkg) || node.text?.toString() != previous)
                throw Halt("Typing interrupted. I left the draft in place.")
        }
    }

    private fun one(nodes: List<Node>): Node? {
        if (nodes.size > 1) throw Halt("More than one match. Say “show numbers”.")
        return nodes.singleOrNull()
    }

    private suspend fun search(request: LiveRequest.Search) {
        val pkg = request.app?.let { open(it) }
            ?: visibleRoot()?.packageName?.toString() ?: throw Halt("I can't see an active app.")
        requireApp(pkg)
        val entry = await(4200,"I couldn't identify a Search button or field.") {
            val nodes = scan(pkg)
            one(nodes.filter { it.editor() }) ?: one(nodes.filter { it.searchButton() })
        }
        if (!entry.isEditable) {
            tap(pkg,entry)
        } else if (!entry.isFocused) {
            if (!entry.empty()) throw Halt("The search field already contains text.")
            if (entry.isClickable) tap(pkg,entry)
            else {
                val target = entry.control()
                point(target)
                checkNode(pkg,entry,target)
                if (!entry.performAction(Node.ACTION_FOCUS)) throw Halt("I couldn't focus Search.")
            }
        }
        val field = await(3200,"The search field didn't open.") {
            one(scan(pkg).filter { it.editor() && it.isFocused })
        }
        if (!field.empty()) throw Halt("The search field already contains text.")
        val window = field.windowId
        type(pkg,field,request.query)
        val draft = "The query is in place. I couldn't verify a Search action."
        val nodes = scan(pkg)
        val editor = one(nodes.filter { it.editor() && it.isFocused }) ?: throw Halt(draft)
        if (lastWindow != window || editor != field || editor.text?.toString() != request.query) throw Halt(draft)
        val button = one(nodes.filter { it.searchButton() })
        val target = editor.control()
        fun verifyDraft() {
            checkNode(pkg,editor,target)
            if (!editor.isFocused || !editor.isEditable || editor.text?.toString() != request.query) throw Halt(draft)
        }
        val beforeResults = nodes.filter { it.isClickable }.map { it.label() }.toSet()
        if (button != null) {
            val key = follow(pkg,button,button.control())
            verifyDraft()
            checkNode(pkg,button,key)
            if (!button.searchButton() || !button.performAction(Node.ACTION_CLICK)) throw Halt(draft)
        } else {
            // The unnamed Enter action can also mean Send. Restrict it to known search editors.
            if (Build.VERSION.SDK_INT < 30) throw Halt(draft)
            val ime = Node.AccessibilityAction.ACTION_IME_ENTER.id
            fun searchIme(): Boolean {
                val action = editor.actionList.singleOrNull { it.id == ime } ?: return false
                val label = action.label?.toString()?.trim().orEmpty()
                return if (label.isEmpty()) editor.key() in fieldIds && editor.label().startsWith("Search",true)
                    else label.lowercase() in names
            }
            if (!searchIme()) throw Halt(draft)
            point(target)
            verifyDraft()
            if (!searchIme() || !editor.performAction(ime)) throw Halt(draft)
        }
        val waiting = "Search was pressed. I couldn't verify a results screen."
        val results = await(5200,waiting) {
            val screen = scan(pkg)
            val newItems = screen.filter { it.isClickable && it.label().isNotBlank() && it.label() !in beforeResults }
            val matching = screen.any {
                val title = it.contentDescription?.toString()?.trim().orEmpty()
                it.text?.toString().equals(request.query,true) || title.equals(request.query,true) ||
                    title.equals("Search for " + request.query,true)
            }
            val transitioned = screen.none { it.editor() && it.isFocused } || button != null &&
                screen.none { it.searchButton() && it.control() == button.control() }
            screen.takeIf { matching && newItems.isNotEmpty() && transitioned }
        }
        if (request.playFirst) {
            if (pkg != YOUTUBE) throw Halt("Playback is available in YouTube.")
            val first = results.filter { it.isClickable && !it.isCheckable && !it.isEditable &&
                it.label().length in 4..500 && videoMark.containsMatchIn(it.label()) &&
                !ad.containsMatchIn(it.label()) && it.bounds().width() > service.resources.displayMetrics.widthPixels / 2 }
                .minByOrNull { it.bounds().top } ?: throw Halt("I couldn't identify a video result.")
            tap(pkg,first)
            await(3900,"I couldn't verify video playback.") {
                scan(pkg).firstOrNull { it.label().equals("Pause",true) || it.label() == "रोकें" }
            }
        }
    }

    private data class Hit(val label: Node, val control: Node)

    /** Some frameworks expose a text child inside a tappable tab or list row. */
    private fun targets(nodes: List<Node>, step: ScreenRoute.Tap): List<Hit> {
        val result = linkedMapOf<Node,Hit>()
        val visible = nodes.toHashSet()
        for (label in nodes) {
            if (!label.label().equals(step.label,true)) continue
            var target = label
            var depth = 0
            while (!target.isClickable && !target.isEditable && !(step.hold && target.isLongClickable)) {
                if (++depth > 3) break
                val parent = target.parent ?: break
                if (parent !in visible || parent.isScrollable) break
                val title = parent.label()
                if (title.isNotBlank() && !title.equals(step.label,true)) break
                target = parent
            }
            if (target.isCheckable && step.hold) continue
            val supported = when {
                step.hold -> target.isLongClickable
                else -> target.isClickable || target.isEditable
            }
            if (supported) result[target] = Hit(label,target)
        }
        return result.values.toList()
    }

    private fun safeTarget(hit: Hit, step: ScreenRoute.Tap) {
        val title = hit.control.label()
        if (!hit.label.label().equals(step.label,true) || title.isNotBlank() && !title.equals(step.label,true))
            throw Halt(CHANGED)
        if (step.label !in ScreenRoute.consequential && !validator.permitted(step.label)) throw Halt(DENIED)
        if (hit.control.isEditable && !hit.control.ordinaryInput()) throw Halt(DENIED)
    }

    private suspend fun press(pkg: String, step: ScreenRoute.Tap, pending: GuardedTap?,
                              stage: (GuardedTap) -> Unit): String? {
        if (pending != null && (pending.app != pkg || !pending.valid(step.label))) throw Halt(CHANGED)
        val (nodes,hit) = await(if (pending == null) 3000L else 0L,"Which control? Say “show numbers” or “show grid”.") {
            val tree = scan(pkg)
            val matches = targets(tree,step)
            if (matches.size > 1) throw Halt("I see multiple matches. Say “show numbers”.")
            matches.singleOrNull()?.let { tree to it }
        }
        safeTarget(hit,step)
        val node = hit.control
        val guarded = step.label in ScreenRoute.consequential || node.isCheckable || pending != null
        val anchor = node.control().copy(name = hit.label.label())
        if (guarded && pending == null) {
            if (step.hold || node.isEditable) throw Halt(DENIED)
            val snapshot = GuardedTap.fingerprint(nodes)
            point(anchor)
            checkNode(pkg,node)
            val current = scan(pkg)
            if (node.windowId != lastWindow || snapshot != GuardedTap.fingerprint(current) ||
                targets(current,step).singleOrNull() != hit) throw Halt(CHANGED)
            requireApp(pkg)
            stage(GuardedTap(pkg,node.windowId,anchor,node,snapshot,SystemClock.elapsedRealtime()+15000))
            return "Review “" + anchor.name + "” on screen. Say “confirm " + step.label + "” within 15 seconds or “cancel”."
        }
        if (guarded && (pending == null || pending.window != lastWindow || pending.target != anchor ||
                pending.node != node || pending.snapshot != GuardedTap.fingerprint(nodes))) throw Halt(CHANGED)
        // A newly launched activity may still be sliding into place. Only follow the same
        // node on an ordinary tap. An approval must keep its original geometry exactly.
        val before = if (guarded) node.control().also { point(anchor) } else follow(pkg,node,node.control())
        val fresh = scan(pkg)
        if (lastWindow != node.windowId || targets(fresh,step).singleOrNull() != hit) throw Halt(CHANGED)
        if (guarded && (pending == null || !pending.valid(step.label) ||
                pending.snapshot != GuardedTap.fingerprint(fresh))) throw Halt(CHANGED)
        checkNode(pkg,hit.label)
        checkNode(pkg,node,before)
        safeTarget(hit,step)
        if (node.isCheckable && !guarded) throw Halt(CHANGED)
        val action = when {
            step.hold -> Node.ACTION_LONG_CLICK
            node.isEditable && !node.isFocused && node.actionList.any { it.id == Node.ACTION_FOCUS } -> Node.ACTION_FOCUS
            else -> Node.ACTION_CLICK
        }
        requireApp(pkg)
        if (node.actionList.none { it.id == action } || !node.performAction(action))
            throw Halt("The app did not accept that action.")
        return null
    }

    private suspend fun scroll(pkg: String, step: ScreenRoute.Scroll) {
        val (action,direction) = when (step.direction) {
            "left" -> Node.AccessibilityAction.ACTION_SCROLL_LEFT.id to -2
            "right" -> Node.AccessibilityAction.ACTION_SCROLL_RIGHT.id to 2
            "up" -> Node.AccessibilityAction.ACTION_SCROLL_UP.id to -1
            else -> Node.AccessibilityAction.ACTION_SCROLL_DOWN.id to 1
        }
        val region = await(2000,"I can't find one scrollable area in that direction.") {
            val regions = scan(pkg).filter { it.isScrollable }
            val direct = regions.filter { n -> n.actionList.any { it.id == action } }
            if (direct.size > 1) throw Halt("There are multiple scrollable areas.")
            direct.singleOrNull()?.let { it to action } ?: if (direction == 1 || direction == -1) {
                val id = if (direction == 1) Node.ACTION_SCROLL_FORWARD else Node.ACTION_SCROLL_BACKWARD
                one(regions.filter { n -> n.actionList.any { it.id == id } })?.let { it to id }
            } else null
        }
        val (node,id) = region
        val anchor = node.control()
        if (!cursor.reach(anchor,direction,true)) throw Halt(CHANGED)
        checkNode(pkg,node,anchor)
        if (!node.isScrollable || node.actionList.none { it.id == id } || !node.performAction(id))
            throw Halt("Can't scroll further.")
    }

    /** A tap on a tab can take focus from an editor. Focus only the one unambiguous
     * empty plain-text field, and keep the same node and window through the edit. */
    private suspend fun enterDraft(pkg: String, text: String) {
        val field = await(2300,"Which text field? Say its label first.") {
            val editors = scan(pkg).filter { it.isEditable }
            one(editors.filter { it.isFocused }) ?: one(editors)
        }
        if (!field.ordinaryInput() || !field.empty() || field.inputType == 0)
            throw Halt("I need an empty, ordinary text field.")
        if (!field.isFocused) {
            follow(pkg,field,field.control())
            val focus = if (field.actionList.any { it.id == Node.ACTION_FOCUS }) Node.ACTION_FOCUS
                else if (field.isClickable) Node.ACTION_CLICK else throw Halt("Tap the field by name first.")
            if (!field.empty() || !field.ordinaryInput() || !field.performAction(focus))
                throw Halt("I couldn't focus this field.")
            await(1400,"The field didn't receive focus.") {
                val fresh = scan(pkg)
                if (field.windowId != lastWindow) throw Halt(CHANGED)
                fresh.singleOrNull { it == field && it.isEditable && it.isFocused }
            }
            checkNode(pkg,field)
        }
        type(pkg,field,text)
    }

    suspend fun followRoute(route: ScreenRoute, pending: GuardedTap?, stage: (GuardedTap) -> Unit): String? {
        return try {
            withTimeout(18000) {
                val pkg = route.app?.let { open(it) } ?: visibleRoot()?.packageName?.toString() ?: throw Halt(CHANGED)
                requireApp(pkg)
                for ((index,step) in route.steps.withIndex()) {
                    currentCoroutineContext().ensureActive()
                    requireApp(pkg)
                    val before = if (index < route.steps.lastIndex) GuardedTap.fingerprint(scan(pkg)) else null
                    when (step) {
                        is ScreenRoute.Approve -> {
                            if (pending == null || !pending.valid(step.label)) throw Halt("No current approval. Name the control again.")
                            return@withTimeout press(pkg,ScreenRoute.Tap(step.label),pending,stage)
                        }
                        is ScreenRoute.Tap -> press(pkg,step,null,stage)?.let { return@withTimeout it }
                        is ScreenRoute.Scroll -> scroll(pkg,step)
                        is ScreenRoute.Edit -> enterDraft(pkg,step.text)
                    }
                    if (before != null) {
                        await(2200,"The screen didn't change. I stopped before the next step.") {
                            scan(pkg).takeIf { it.isNotEmpty() && GuardedTap.fingerprint(it) != before }
                        }
                    }
                }
                null
            }
        } catch (e: Halt) { e.reason }
        catch (_: TimeoutCancellationException) { "The screen took too long. I stopped." }
        catch (e: CancellationException) { throw e }
        catch (_: RuntimeException) { "I couldn't continue on this screen." }
        finally { cursor.hide() }
    }

    private suspend fun dictate(text: String) {
        val pkg = visibleRoot()?.packageName?.toString() ?: throw Halt(CHANGED)
        val field = one(scan(pkg).filter { it.isEditable && it.isFocused })
            ?: throw Halt("Focus an empty text field first.")
        if (!field.ordinaryInput() || !field.empty() || field.inputType == 0)
            throw Halt("I need an empty, non-sensitive text field.")
        type(pkg,field,text)
    }

    /** A null result means all the requested observable steps were verified. */
    suspend fun run(app: String?, request: LiveRequest.Search?, text: String?): String? {
        return try {
            withTimeout(19000) {
                when {
                    request != null -> search(request)
                    text != null -> dictate(text)
                    else -> open(requireNotNull(app))
                }
            }
            null
        } catch (e: Halt) {
            e.reason
        } catch (_: TimeoutCancellationException) {
            "The app took too long. I stopped."
        } catch (e: CancellationException) {
            throw e
        } catch (_: RuntimeException) {
            "I couldn't continue on this screen."
        } finally { cursor.hide() }
    }
}
