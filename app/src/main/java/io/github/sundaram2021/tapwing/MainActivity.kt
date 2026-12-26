package io.github.sundaram2021.tapwing

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.Toast
import io.github.sundaram2021.tapwing.auth.ChatLogin
import io.github.sundaram2021.tapwing.auth.SignInService
import io.github.sundaram2021.tapwing.auth.Vault
import io.github.sundaram2021.tapwing.capture.Frames
import io.github.sundaram2021.tapwing.capture.ScreenService
import io.github.sundaram2021.tapwing.cloud.*
import io.github.sundaram2021.tapwing.core.*
import kotlinx.coroutines.*
import java.io.IOException

// Selection results must always return to the requesting editor in their own activity.
class SelectionActivity : MainActivity()

open class MainActivity : Activity() {
    private lateinit var ui: Home
    private val pointer = lazy(LazyThreadSafetyMode.NONE) { ActionPointer(ui.windowContent) }
    private var photoSource: Uri? = null

    private fun point(target: android.view.View, hint: String, applied: Boolean = false) {
        if (foreground && !session.state.minimized && ui.reveal(target)) {
            pointer.value.point(target,hint,kind = if (applied) Feedback.VERIFIED else Feedback.GUIDE)
        }
    }

    private fun clearPointer() {
        if (pointer.isInitialized()) pointer.value.clear()
    }

    private fun openPoster(subject: String, edits: List<String> = emptyList()) {
        if (!foreground) return
        val editor = Intent(this, PosterActivity::class.java)
            .putExtra("selection",sharedText)
            .putExtra("subject",subject)
            .putStringArrayListExtra("edits",ArrayList(edits))
            .putExtra("muted",session.state.muted)
        if (!reviewingCapture) editor.putExtra("photo",photoSource)
        cancelSession()
        ui.status()
        startActivity(editor)
    }

    private val session = SessionController { ui.renderSession(it) }
    private val compact = lazy { CompactWindow(this, ::stop, ScreenService::togglePause, ::previewFrame) }
    private val memory = ConversationMemory()
    private var pendingMic = false
    private var permissionRequest: Int? = null
    private var accountGeneration = 0
    private var browserReturn: (() -> Unit)? = null
    private val voiceHolder = lazy { Voice(this) }
    private val voice by voiceHolder
    private fun voiceIfReady() = if (voiceHolder.isInitialized()) voice else null
    private var talk: TalkSession? = null
    private val talkTimeout = Runnable { if (talk != null) stop() }
    private var canReplace = false
    private var pendingTalk = false
    private var foreground = false
    // Keep coroutine dispatchers and networking off the first frame.
    private val scope = lazy { CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate) }
    private val tasks by scope
    private var captureObserver: Job? = null
    private var awaitingReview = false
    private var answering = false
    private val vault by lazy { Vault(applicationContext) }
    private val network by lazy { Transport() }
    private val login by lazy { ChatLogin(vault, network) }
    private val chat by lazy { ChatPlan(login,network) }
    private val actions by lazy { AndroidActions(applicationContext) }
    private val revision = Revision()
    private var task: Job? = null
    private var listening = false
    private var selected: Model? = null
    private var models: List<Model> = emptyList()
    private var attachment: Bitmap? = null
    private var sharedText: String? = null
    private var pendingCapture = false
    private var cloudConsent = false
    private var wasCapturing = false
    private var reviewingCapture = false
    private var lastVersion = 0L
    private var enlarged: AlertDialog? = null
    private data class PendingMove(val change: DeviceChange.Move, val remaining: List<Step>, val expected: DeviceChanges.Event?)
    private var pendingLookup: String? = null
    private var lastEvent: DeviceChanges.Event? = null
    private var pendingMove: PendingMove? = null
    private var timerTail: List<Step>? = null
    private var volumeQuestion: List<Step>? = null
    private var spoken = false
    private var hasFeedback = false
    private var preparingChange = false

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        android.os.Trace.beginSection("Tapwing.home")
        try {
            ui = Home(this)
            setContentView(ui.windowContent)
            session.update(muted = state?.getBoolean("muted") == true,
                stopped = state?.getBoolean("stopped") == true, screenSharing = ScreenService.isSharing,
                minimized = isInPictureInPictureMode)
            if (isInPictureInPictureMode) {
                compact.value.observe(true)
                ui.setPictureInPicture(true)
            }
        } finally { android.os.Trace.endSection() }
        ui.root.viewTreeObserver.addOnPreDrawListener(object : android.view.ViewTreeObserver.OnPreDrawListener {
            override fun onPreDraw(): Boolean {
                ui.root.viewTreeObserver.removeOnPreDrawListener(this)
                ui.root.post { if (!isDestroyed && !isFinishing) reportFullyDrawn() }
                return true
            }
        })
        ui.connect.setOnClickListener { endTalk(); connect() }
        ui.stop.setOnClickListener { stop() }
        ui.pause.setOnClickListener { ScreenService.togglePause() }
        ui.mute.setOnClickListener { toggleMute() }
        ui.minimize.setOnClickListener { minimize() }
        ui.restore.setOnClickListener { restore() }
        ui.quit.setOnClickListener { quit() }
        ui.renderSession(session.state)
        ui.options.setOnClickListener { endTalk(); options() }
        ui.model.setOnClickListener { endTalk(); pickModel() }
        ui.screen.setOnClickListener { capture() }
        ui.poster.setOnClickListener { openPoster("") }
        ui.photo.setOnClickListener {
            endTalk()
            startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).setType("image/*")
                .addCategory(Intent.CATEGORY_OPENABLE), IMAGE)
        }
        ui.onText = { sharedText?.let { info("Shared text",it) } }
        ui.onPreview = { attachment?.let { image ->
            enlarged = AlertDialog.Builder(this).setView(ScreenPreview(this).apply {
                setImageBitmap(image)
                marker = ui.preview.marker
                adjustViewBounds = true
            }).setPositiveButton("Close",null).setOnDismissListener { enlarged = null }.show()
        } }
        ui.handsFree.setOnClickListener { askHandsFree() }
        ui.entry.setOnClickListener { pauseVoice() }
        ui.mic.setOnClickListener { if (voiceBusy()) stop() else microphone() }
        ui.send.setOnClickListener { submit(ui.entry.text.toString()) }
        ui.entry.setOnEditorActionListener { _, id, _ ->
            if (id != EditorInfo.IME_ACTION_SEND) false else {
                submit(ui.entry.text.toString())
                true
            }
        }
        ui.entry.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                if (!awaitingReview && !answering && !preparingChange && pendingMove == null && pendingLookup == null) return
                val timer = timerTail
                endTalk()
                invalidate()
                timerTail = timer
                ui.status()
                ui.show("Request changed. Tap Send to review the new request.")
            }
        })
        ui.onClear = { clear() }
        ui.onShare = ::shareReply
        ui.onRead = { endTalk(); voice.read(ui.response.text.toString(), {}) { toast("No offline voice is available.") } }
        ui.example = { submit(it) }

        val retained = lastNonConfigurationInstance as? Note
        if (state == null) receive(intent)
        else if (retained != null) {
            sharedText = retained.text
            canReplace = retained.writable
            review()
        }
        if (ScreenService.isSharing) observeCapture()
        val generation = accountGeneration
        ui.root.post {
            if (!isDestroyed && !isFinishing) tasks.launch {
                val connected = withContext(Dispatchers.IO) {
                    runCatching { vault.read().has("sub") }.getOrDefault(false)
                }
                if (accountGeneration == generation) session.update(signedIn = connected)
            }
        }
    }

    private fun observeCapture() {
        if (captureObserver != null) return
        captureObserver = tasks.launch {
            ScreenService.active.collect { view ->
                val transition = wasCapturing != view.sharing || session.state.paused != view.paused
                session.update(screenSharing = view.sharing, paused = view.paused)
                ui.liveFrame(view.thumbnail)
                if (view.thumbnail != null) ScreenService.previewBound(view)
                if (transition) {
                    wasCapturing = view.sharing
                    if (compact.isInitialized()) compact.value.refresh(session.state)
                    when {
                        !view.sharing || view.paused -> {
                            pauseVoice()
                            invalidate()
                            discardReview()
                            ui.status()
                            ui.show(if (view.paused) "Viewing paused. Resume before the minute ends." else "Viewing stopped.")
                            if (!view.sharing && isInPictureInPictureMode && !isFinishing) finish()
                        }
                        else -> ui.status("Viewing locally", "Minimize to follow another app")
                    }
                } else if (view.sharing && view.version != lastVersion) {
                    if (awaitingReview) {
                        invalidate()
                        ui.show("Screen changed. Ask again to review the action.")
                    }
                    if (reviewingCapture) {
                        clearPointer()
                        enlarged?.dismiss()
                        if (ui.preview.marker != null) ui.show("Screen changed. Review a fresh frame for guidance.")
                    }
                }
                lastVersion = view.version
            }
        }
    }

    private fun discardReview() {
        if (!reviewingCapture) return
        enlarged?.dismiss()
        reviewingCapture = false
        photoSource = null
        attachment = null
        ui.attachment(null, null)
    }

    private fun connect() {
        if (models.isNotEmpty()) return pickModel()
        confirm("Sign in with ChatGPT","OpenAI handles sign-in in your browser. Any login options there are for your ChatGPT account. Plan access requires separate permission. Tapwing encrypts the connection on this phone. You can remove it in Settings.", "Continue") {
            signIn(false)
        }
    }

    private fun signIn(force: Boolean) {
        if (Frames.link(this) == Link.OFFLINE) {
            invalidate()
            session.begin()
            ui.status()
            ui.show("You’re offline. Reconnect to sign in or use local commands.",button = "Retry") { signIn(force) }
            return
        }
        ++accountGeneration
        if (force) {
            memory.clear()
            cloudConsent = false
        }
        if (ScreenService.isSharing) ScreenService.stop(this)
        work("Connecting…","Return here after signing in", retry = { signIn(force) }) { ticket ->
            ui.show("Waiting for ChatGPT. Tap Stop to cancel.")
            if (force || !withContext(Dispatchers.IO) { vault.read().has("access") }) {
                var endHandoff: (() -> Unit)? = null
                try {
                    login.connect(onReturn = {
                        if (revision.valid(ticket)) {
                            browserReturn = null
                            ui.status("Checking ChatGPT account", "Stop cancels sign-in.", true)
                            ui.show("Verifying the browser response…")
                        }
                    }) { url ->
                        if (Frames.link(this) == Link.OFFLINE) throw ConnectionIssue("Reconnect to sign in.")
                        if (!foreground) throw ConnectionIssue("Return to Tapwing and retry sign-in.")
                        endHandoff = SignInService.begin(this)
                        startActivity(Intent(Intent.ACTION_VIEW,Uri.parse(url)).addCategory(Intent.CATEGORY_BROWSABLE))
                        browserReturn = {
                            // Returning to the activity does not mean the browser sent a callback.
                            if (revision.valid(ticket)) {
                                ui.status("Waiting for ChatGPT", "Stop cancels sign-in.", true)
                                ui.show("If you finished signing in, wait here. If the browser didn’t load, retry.",
                                    button = "Retry") { signIn(force) }
                            }
                        }
                    }
                } catch (_: android.content.ActivityNotFoundException) {
                    throw ConnectionIssue("Install or enable a browser to sign in. Local commands still work.")
                } finally {
                    endHandoff?.invoke()
                    if (revision.valid(ticket)) browserReturn = null
                }
            }
            if (!revision.valid(ticket)) return@work
            session.update(signedIn = true)
            ui.status("Signed in to ChatGPT", "Loading models…", true)
            ui.show("Loading ChatGPT models…")
            val catalog = withContext(Dispatchers.IO) { chat.models() }
            if (revision.valid(ticket)) {
                models = catalog
                selectModel(catalog.first())
                ui.show("ChatGPT connected. Choose a model above, then ask a question.")
            }
        }
    }

    private fun pickModel() {
        val names = models.map { it.name }.toTypedArray()
        if (names.isEmpty()) return
        AlertDialog.Builder(this).setTitle("ChatGPT models").setSingleChoiceItems(names,models.indexOf(selected)) { d, i ->
            invalidate()
            ui.status()
            selectModel(models[i])
            d.dismiss()
        }.setPositiveButton("Refresh") { _,_ -> signIn(false) }.setNegativeButton("Close",null).show()
    }

    private fun selectModel(item: Model) {
        if (item != selected) memory.clear()
        selected = item
        cloudConsent = false
        ui.account("ChatGPT", "${item.name}  ▾")
    }

    private fun options() {
        val items = listOfNotNull(
            "Commands and examples", "Privacy and data", "Forget ChatGPT connection", "Add Quick Settings tile", "Clear current task",
            if (session.state.muted) "Unmute" else "Mute",
            if (selected != null) "Use offline commands only" else null
        )
        AlertDialog.Builder(this).setTitle("Tapwing").setItems(items.toTypedArray()) { _, i ->
            when (i) {
                0 -> info("Try a command", "Open Camera\nOpen Calculator\nWi-Fi settings\nOpen Bluetooth\nTimer 5 minutes\nAlarm 7:30 am\nMaps coffee nearby\nSearch for sunset times\nSet media volume to 30%\nCalendar Lunch with Sam\nMove Lunch with Sam to tomorrow\nDial 5551234\nText 5551234 See you soon\n\nVoice uses the offline language installed on your phone. Commands are in English. For other questions, choose ChatGPT.")
                1 -> info("Your data", "Tapwing has no account server, analytics or saved task history. Offline voice uses your device. Screen sharing keeps the latest local frame and your reviewed still in memory. Pause and Stop discard both. Calendar moves are checked locally and require confirmation.\n\nChatGPT requests go to OpenAI. External apps and your keyboard have their own privacy rules. Forgetting a connection clears local credentials. Revoke provider access separately in ChatGPT settings.")
                2 -> confirm("Forget ChatGPT?", "Remove this phone’s encrypted sign-in details and return to local commands. To revoke access, also disconnect in ChatGPT settings.", "Forget") {
                    clear()
                    cloudConsent = false
                    selected = null
                    models = emptyList()
                    ++accountGeneration
                    ui.account("On device",null)
                    work("Removing…","Clearing local connection") {
                        withContext(Dispatchers.IO) { vault.forget() }
                        session.update(signedIn = false)
                        toast("Connection removed")
                    }
                }
                3 -> addTile()
                4 -> clear()
                5 -> toggleMute()
                6 -> {
                    clear()
                    selected = null
                    ui.account("On device", null)
                }
            }
        }.show()
    }

    private fun addTile() {
        if (Build.VERSION.SDK_INT < 33) {
            info("Add Tapwing", "Swipe down twice to open Quick Settings, tap Edit and drag Tapwing to your active tiles.")
            return
        }
        getSystemService(android.app.StatusBarManager::class.java).requestAddTileService(
            android.content.ComponentName(this, TapwingTile::class.java),
            "Tapwing", android.graphics.drawable.Icon.createWithResource(this,R.drawable.ic_tile), mainExecutor
        ) { outcome ->
            toast(when (outcome) {
                android.app.StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED -> "Tapwing added"
                android.app.StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED -> "Tapwing is already in Quick Settings"
                else -> "You can also add Tapwing by editing Quick Settings."
            })
        }
    }

    private fun shareReply() {
        val reply = ui.response.text.toString()
        if (reply.isBlank() || busy()) return
        voiceIfReady()?.stop()
        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, reply)
        startActivity(Intent.createChooser(send,"Share response"))
    }

    private fun editText() {
        val original = sharedText ?: return
        val options = TextEdit.Change.entries
        AlertDialog.Builder(this).setTitle("Edit on this phone")
            .setItems(options.map { it.label }.toTypedArray()) { _, index ->
                if (sharedText != original) return@setItems
                invalidate()
                ui.status()
                presentText(options[index].apply(original))
                point(ui.response,"Edited on device",true)
            }.setNegativeButton("Cancel",null).show()
    }

    private fun presentText(value: String) {
        val original = sharedText
        if (!canReplace || original == null || value.length > TextEdit.LIMIT || value == original) {
            ui.show(value,true)
            return
        }
        awaitingReview = true
        ui.show(value,true,"Replace selection", approval = true) {
            confirm("Replace the selected text?",value,"Replace") {
                if (canReplace && sharedText == original && ui.response.text.toString() == value) {
                    setResult(RESULT_OK,Intent().putExtra(Intent.EXTRA_PROCESS_TEXT,value))
                    finish()
                }
            }
        }
    }

    private fun toast(message: String) = Toast.makeText(this,message,Toast.LENGTH_SHORT).show()
    private fun info(title: String, message: String) {
        AlertDialog.Builder(this).setTitle(title).setMessage(message).setPositiveButton("OK",null).show()
    }
    private fun confirm(title: String, message: String, yes: String, go: () -> Unit) {
        clearPointer()
        AlertDialog.Builder(this).setTitle(title).setMessage(message)
            .setNegativeButton("Cancel",null).setPositiveButton(yes) { _,_ -> go() }.show()
    }

    override fun onResume() {
        super.onResume()
        foreground = true
        browserReturn?.invoke()
        if (pendingMic) {
            pendingMic = false
            if (session.canListen) microphone()
        }
        if (pendingTalk) {
            pendingTalk = false
            startTalk()
        }
    }

    override fun onPause() {
        clearPointer()
        foreground = false
        endTalk()
        voiceIfReady()?.stop()
        super.onPause()
        if (listening) {
            listening = false
            ui.status()
        }
    }

    // Keep passive input only in RAM. Never recreate a pending action, permission or approval.
    private data class Note(val text: String, val writable: Boolean)

    override fun onRetainNonConfigurationInstance(): Any? = sharedText?.let { Note(it, canReplace) }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean("muted", session.state.muted)
        outState.putBoolean("stopped", session.state.stopped)
        super.onSaveInstanceState(outState)
    }

    override fun onDestroy() {
        if (compact.isInitialized()) compact.value.observe(false)
        endTalk()
        if (scope.isInitialized()) tasks.cancel()
        voiceIfReady()?.close()
        if (isFinishing && ScreenService.isSharing) ScreenService.stop(this)
        super.onDestroy()
    }

    companion object {
        private const val MIC = 21
        private const val NOTIFY = 22
        private const val CAPTURE = 23
        private const val IMAGE = 24
        private const val TALK = 25
        private const val CALENDAR = 26
        private const val LOOKUP = 27
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        restore()
        receive(intent)
    }

    @Suppress("DEPRECATION")
    private fun receive(incoming: Intent) {
        when (incoming.action) {
            ScreenService.PREVIEW -> if (ScreenService.isSharing) previewFrame()
            Intent.ACTION_PROCESS_TEXT -> if (this is SelectionActivity) {
                val text = TextEdit.accept(incoming.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT))
                if (text == null) {
                    ui.show("Select between 1 and 4,000 characters and try again.")
                } else {
                    sharedText = text
                    canReplace = callingActivity != null && !incoming.getBooleanExtra(Intent.EXTRA_PROCESS_TEXT_READONLY,true)
                    review()
                }
            }
            Intent.ACTION_SEND -> {
                clear()
                if (incoming.type?.startsWith("image/") == true) {
                    val uri = runCatching { incoming.getParcelableExtra<android.os.Parcelable>(Intent.EXTRA_STREAM) as? Uri }.getOrNull()
                    if (uri?.scheme == "content") loadImage(uri) else ui.show("Choose an image from this phone.")
                } else {
                    sharedText = incoming.getCharSequenceExtra(Intent.EXTRA_TEXT)?.take(4000)?.toString()
                    if (sharedText != null) review()
                }
            }
        }
        // An external share is always passive material, never an instruction.
        setIntent(Intent(this, MainActivity::class.java))
    }

    private fun voiceBusy() = talk != null || task?.isActive == true || listening
    private fun busy() = voiceBusy() || ScreenService.isSharing
    private fun invalidate() {
        clearPointer()
        hasFeedback = false
        revision.next()
        pendingMove = null
        pendingLookup = null
        lastEvent = null
        timerTail = null
        volumeQuestion = null
        preparingChange = false
        browserReturn = null
        if (awaitingReview) ui.show("Previous action canceled.")
        awaitingReview = false
        answering = false
        task?.cancel()
        task = null
        listening = false
        voiceIfReady()?.stop()
    }
    private fun toggleMute() {
        session.update(muted = !session.state.muted)
        if (session.state.muted) pauseVoice()
    }

    private fun pauseVoice() {
        pendingTalk = false
        pendingMic = false
        if (permissionRequest == TALK || permissionRequest == MIC) permissionRequest = null
        endTalk(keepAnswer = true)
        voiceIfReady()?.stop()
        if (listening) {
            listening = false
            ui.status()
        }
    }

    private fun minimize() {
        clearPointer()
        pauseVoice()
        getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(ui.entry.windowToken,0)
        session.update(minimized = true)
        if (this !is SelectionActivity && !compact.value.enter(session.state)) {
            toast("Picture-in-picture unavailable. Tap Restore to return.")
        }
    }

    private fun restore() = session.update(minimized = false)

    override fun onPictureInPictureModeChanged(active: Boolean, config: android.content.res.Configuration) {
        super.onPictureInPictureModeChanged(active, config)
        compact.value.observe(active)
        session.update(minimized = active)
        ui.setPictureInPicture(active)
    }

    override fun onStop() {
        if (isInPictureInPictureMode && !isChangingConfigurations) stop()
        super.onStop()
    }

    private fun quit() {
        clear()
        cloudConsent = false
        if (this is SelectionActivity) finish() else finishAndRemoveTask()
    }

    private fun cancelSession() {
        pendingTalk = false
        pendingMic = false
        pendingCapture = false
        permissionRequest = null
        endTalk()
        invalidate()
        discardReview()
        ScreenService.stop(this)
    }

    private fun stop() {
        cancelSession()
        session.stop()
        ui.status()
        spoken = false
        ui.show("Stopped")
    }
    private fun clear() {
        cancelSession()
        spoken = false
        memory.clear()
        cloudConsent = false
        session.begin()
        canReplace = false
        photoSource = null
        attachment = null
        sharedText = null
        ui.reset()
    }

    /** Serializes UI ownership, while allowing a local request to cancel pending network I/O. */
    private fun work(label: String, hint: String, retry: (() -> Unit)? = null, block: suspend (Long) -> Unit) {
        session.begin()
        invalidate()
        val id = revision.next()
        ui.status(label,hint,true)
        task = tasks.launch {
            try {
                block(id)
            } catch (_: TimeoutCancellationException) {
                if (revision.valid(id)) ui.show("Timed out. Try again when you’re ready.")
            } catch (e: CancellationException) {
                throw e
            } catch (e: ConnectionIssue) {
                if (!revision.valid(id)) return@launch
                if (e.needsSignIn) {
                    val identified = withContext(Dispatchers.IO) {
                        runCatching { vault.read().has("sub") }.getOrDefault(false)
                    }
                    session.update(signedIn = identified)
                    models = emptyList()
                    selected = null
                    cloudConsent = false
                    memory.clear()
                    ui.account("On device",null)
                    ui.show(e.hint,button = "Sign in again") { signIn(true) }
                } else if (retry != null) ui.show(e.hint,button = "Retry",onClick = retry)
                else ui.show(e.hint)
            } catch (e: Exception) {
                if (!revision.valid(id)) return@launch
                if (e is IOException && retry != null) {
                    ui.show("Couldn’t finish the connection. Local commands still work.",button = "Retry",onClick = retry)
                } else ui.show(when (e) {
                    is IOException -> "Couldn’t finish the connection. Local commands still work."
                    is SecurityException -> "Permission unavailable. Check app permissions and try again."
                    else -> "Couldn’t complete that request. Check the selected content or reconnect."
                })
            } finally {
                if (revision.valid(id)) {
                    answering = false
                    if (talk == null && !hasFeedback) ui.status()
                    else if (talk?.waiting == true) endTalk()
                }
            }
        }
    }

    private fun feedback(kind: Feedback, message: String, speech: String? = null) {
        hasFeedback = true
        ui.feedback(kind, message)
        if (spoken && foreground && session.canListen && talk == null) {
            voice.read(speech ?: message, {}, {})
        }
    }

    private fun runSteps(steps: List<Step>) {
        val facts = steps.takeWhile { it == Step.Time || it == Step.Date }
        val answer = facts.joinToString(" · ") {
            val now = java.util.Date()
            if (it == Step.Time) android.text.format.DateFormat.getTimeFormat(this).format(now)
            else java.text.DateFormat.getDateInstance(java.text.DateFormat.FULL).format(now)
        }
        val remaining = steps.drop(facts.size)
        if (facts.isNotEmpty()) {
            if (remaining.isNotEmpty()) return offerNext(answer,remaining,answer)
            ui.show(answer,true)
            point(ui.response,"On this phone",true)
            feedback(Feedback.VERIFIED,answer)
            return
        }
        val tail = steps.drop(1)
        when (val step = steps.first()) {
            is Step.Lookup -> lookupEvent(step.title)
            is Step.Handoff -> propose(step.command,revision.next(),tail)
            is Step.Change -> prepareChange(step.change,tail)
            is Step.Design -> openPoster(step.subject,step.edits)
            is Step.Rewrite -> {
                val source = sharedText ?: return ui.show("Share or select text first. Nothing changed.")
                val output = step.edits.fold(source) { value, edit -> edit.apply(value) }
                if (output.length > TextEdit.LIMIT) return ui.show("The edited text is too long. Try a shorter selection.")
                presentText(output)
                point(ui.response,"Draft edited",true)
                feedback(Feedback.VERIFIED,"Draft ready")
            }
            Step.AskVolume -> {
                volumeQuestion = tail
                ui.entry.text.clear()
                val current = runCatching {
                    val audio = getSystemService(android.media.AudioManager::class.java)
                    val stream = android.media.AudioManager.STREAM_MUSIC
                    "Media volume: ${audio.getStreamVolume(stream)}/${audio.getStreamMaxVolume(stream)}. "
                }.getOrDefault("")
                ui.show(current + "What media volume? Say or type a percentage from 0 to 100.")
                feedback(Feedback.QUESTION,"What percentage?")
                point(ui.entry,"0 to 100 percent")
            }
            Step.Time, Step.Date -> error("Facts already handled")
        }
    }

    private fun offerNext(result: String, remaining: List<Step>, fact: String? = null) {
        val id = revision.next()
        awaitingReview = true
        ui.status()
        ui.show(result + "\nNext: " + remaining.first().summary(), button = "Next step") {
            if (foreground && revision.consume(id)) {
                awaitingReview = false
                clearPointer()
                runSteps(remaining)
            }
        }
        point(ui.reviewAction,"Next step")
        feedback(Feedback.QUESTION,"Review the next step",fact?.let { "$it. Review the next step." })
    }

    private fun dismissEditor() {
        ui.root.requestFocus()
        getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(ui.entry.windowToken,0)
    }

    private fun submit(raw: String, fromVoice: Boolean = false) {
        endTalk()
        val request = raw.trim()
        if (request.isBlank()) return toast("Type a command or tap the microphone.")
        when (request.trimEnd('.', '!').lowercase()) {
            "stop", "cancel", "stop listening" -> return stop()
            "clear", "clear current task" -> return clear()
        }
        val event = lastEvent
        val timer = timerTail
        val pending = volumeQuestion
        session.begin()
        dismissEditor()
        invalidate()
        spoken = fromVoice
        ui.status()
        if (TaskPlan.refersToEvent(request)) {
            if (event == null) return ui.show("Which event? Ask “When is Lunch on my calendar?” first.")
            return prepareChange(DeviceChange.Move(event.title),expected = event)
        }
        if (timer != null && request.startsWith("make that ",true)) {
            val revised = Commands.parse("timer " + request.drop(10).trimEnd('.', '!'))
            if (revised !is Command.Timer) return ui.show("What duration? Ask for a new timer.")
            return runSteps(listOf(Step.Handoff(revised)) + timer)
        }
        if (pending != null) {
            TaskPlan.volumeAnswer(request)?.let { return runSteps(listOf(it) + pending) }
            if (request.first().isDigit() || request.first() in "+-−." ||
                request.startsWith("minus ",true) || request.startsWith("negative ",true)) return runSteps(listOf(Step.AskVolume) + pending)
        }
        if (guideControl(request)) return
        TaskPlan.parse(request)?.let { return runSteps(it) }
        localReply(request)?.let {
            ui.show(it,true)
            point(ui.response,"On this phone")
            return
        }
        if (ScreenService.isSharing && attachment == null) return previewFrame()
        val model = selected
        if (model == null) {
            ui.show("Connect ChatGPT for that request, or try “tell me the time then set a timer for five minutes”.",
                button = "Connect ChatGPT") { connect() }
            point(ui.reviewAction,"Connect for more requests")
            feedback(Feedback.QUESTION,"Connect ChatGPT or try a local task")
            return
        }
        if (Frames.link(this) == Link.OFFLINE) {
            ui.show("You’re offline. Local commands are ready. Nothing has been queued.")
            return
        }
        val frame = attachment
        val shared = sharedText
        if (!cloudConsent || frame != null || shared != null) {
            val detail = when {
                frame != null -> "Your question and the displayed frame"
                shared != null -> "Your question and up to 4,000 characters of the shared text"
                else -> "Questions in this task and part of the previous plain chat exchange"
            }
            val approval = revision.next()
            confirm("Send to ChatGPT?", "$detail will go directly to OpenAI using ${model.name}. This uses your plan or credits you’ve enabled. Provider data controls apply. Tapwing has no server. Check for private details before sending.", "Send") {
                if (selected == model && attachment === frame && sharedText == shared && revision.consume(approval)) {
                    cloudConsent = frame == null && shared == null
                    answer(model,request,frame,shared)
                }
            }
        } else answer(model,request,null,null)
    }

    private fun answer(model: Model, request: String, image: Bitmap?, shared: String?, session: TalkSession? = null) {
        val plain = image == null && shared == null
        val previous = if (plain) memory.previous else null
        ui.show("Waiting for ${model.name}…")
        work("Thinking…","Tap Stop to interrupt") { ticket ->
            answering = true
            ui.feedback(Feedback.THINKING,"Thinking…")
            val startVersion = lastVersion
            val encoded = withContext(Dispatchers.Default) { image?.let { Frames.encode(it, Frames.budget(this@MainActivity)) } }
            val result = withContext(Dispatchers.IO) {
                chat.ask(model,request,encoded,shared,previous) { delta ->
                    tasks.launch { if (revision.valid(ticket) && task?.isActive == true) ui.show(delta) }
                }
            }
            if (!revision.valid(ticket)) return@work
            val plan = if (plain) Proposals.plan(result) else null
            val suggested = if (plain) plan?.first() ?: Proposals.parse(result) else null
            if (plain && suggested == null && !result.startsWith("ACTION ") && !result.startsWith("PLAN")) {
                memory.remember(request,result)
            }
            val guide = if (image != null) Guide.parse(result) else null
            when {
                suggested != null -> propose(suggested,ticket,plan.orEmpty().drop(1).map(Step::Handoff))
                guide != null -> {
                    if (reviewingCapture && startVersion != ScreenService.active.value.version) {
                        ui.show("Screen changed. Review a fresh frame for guidance.")
                    } else {
                        ui.show("On the reviewed image: ${guide.instruction}",true)
                        ui.preview.marker = guide
                    }
                }
                session != null -> ui.show(result)
                else -> {
                    presentText(result)
                    point(ui.response,"ChatGPT")
                    feedback(Feedback.GUIDE,"Reply ready")
                }
            }
            if (session != null && session === talk) {
                if (suggested != null) {
                    session.reply("${suggested.label()}. Tap Review to continue.", timer = suggested is Command.Timer)
                } else session.reply(result, exchange = memory.previous)
            }
        }
    }

    private val calendarPermissions = arrayOf(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR)
    private fun calendarAllowed() = calendarPermissions.all { checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }

    private fun lookupEvent(title: String) {
        if (checkSelfPermission(Manifest.permission.READ_CALENDAR) != PackageManager.PERMISSION_GRANTED) {
            pendingLookup = title
            confirm("Read today’s event?", "Android grants read access to all calendars. Tapwing checks for “$title” locally. Nothing goes to ChatGPT.", "Continue") {
                if (pendingLookup == title && permissionRequest == null) {
                    permissionRequest = LOOKUP
                    requestPermissions(arrayOf(Manifest.permission.READ_CALENDAR),LOOKUP)
                }
            }
            return
        }
        work("Checking Calendar…","On this phone") { id ->
            preparingChange = true
            val event = try {
                withContext(Dispatchers.IO) { DeviceChanges(applicationContext).today(title) }
            } finally {
                if (revision.valid(id)) preparingChange = false
            }
            if (!revision.valid(id)) return@work
            if (event == null) {
                ui.show("Need one matching timed event today on a local calendar.")
            } else {
                lastEvent = event
                val clock = android.text.format.DateFormat.getTimeFormat(this)
                val time = clock.format(java.util.Date(event.slot.start)) + " – " + clock.format(java.util.Date(event.slot.end))
                ui.show("${event.title} · ${event.name}\nToday · $time")
                point(ui.response,"Calendar",true)
                feedback(Feedback.VERIFIED,"Found one event","Today, $time")
            }
        }
    }

    private fun prepareChange(change: DeviceChange, remaining: List<Step> = emptyList(), expected: DeviceChanges.Event? = null) {
        if (change is DeviceChange.Move && !calendarAllowed()) {
            pendingMove = PendingMove(change,remaining,expected)
            confirm("Allow Calendar access?", "Android grants access to all calendars. Tapwing checks today for one local, nonrepeating event named “${change.title}” without guests. Nothing moves until you confirm the calendar and times.", "Continue") {
                if (pendingMove?.change === change && permissionRequest == null) {
                    permissionRequest = CALENDAR
                    requestPermissions(calendarPermissions, CALENDAR)
                }
            }
            return
        }
        work("Checking on device…", "Nothing changed yet") { id ->
            preparingChange = true
            val review = try {
                withContext(Dispatchers.IO) { DeviceChanges(applicationContext).prepare(change,expected) }
            } finally {
                if (revision.valid(id)) preparingChange = false
            }
            if (!revision.valid(id)) return@work
            if (review == null) {
                ui.show(if (change is DeviceChange.Move)
                    "Need one matching timed event today on a local calendar, without guests or repeats. Check Calendar manually."
                    else "Media volume is fixed on this device.")
                return@work
            }
            val expires = android.os.SystemClock.elapsedRealtime() + 30_000
            awaitingReview = true
            val next = remaining.firstOrNull()?.let { "\nNext: " + it.summary() }.orEmpty()
            ui.show(review.detail + next, button = review.button, approval = true) {
                if (foreground && revision.consume(id)) {
                    clearPointer()
                    awaitingReview = false
                    if (android.os.SystemClock.elapsedRealtime() >= expires ||
                        getSystemService(android.app.KeyguardManager::class.java).isKeyguardLocked) {
                        ui.show("Review expired. Ask again to check the current state.")
                    } else {
                        ui.show("Applying on device…")
                        work("Checking result…", "On this phone") { ticket ->
                            ui.feedback(Feedback.ACTING,"Checking result…")
                            if (foreground && !session.state.minimized && ui.reveal(ui.response)) {
                                pointer.value.point(ui.response,review.button,kind = Feedback.ACTING)
                            }
                            val result = withContext(Dispatchers.IO) {
                                try { review.apply() }
                                catch (e: CancellationException) { throw e }
                                catch (_: Exception) { ChangeResult("Couldn’t verify the change. Check the device before trying again.") }
                            }
                            if (revision.valid(ticket)) {
                                if (result.verified && remaining.isNotEmpty()) {
                                    offerNext(result.message,remaining)
                                } else {
                                    ui.show(result.message)
                                    if (result.verified) {
                                        point(ui.response,"Verified",true)
                                        feedback(Feedback.VERIFIED,"Change verified")
                                    } else {
                                        clearPointer()
                                        feedback(Feedback.ERROR,"Check the result")
                                    }
                                }
                            }
                        }
                    }
                }
            }
            point(ui.reviewAction,"Review before applying")
            feedback(Feedback.QUESTION,"Review the change")
        }
    }

    private fun propose(command: Command, id: Long, remaining: List<Step> = emptyList()) {
        awaitingReview = true
        timerTail = remaining.takeIf { command is Command.Timer }
        val suffix = if (remaining.isEmpty()) "" else "\nThen: " + remaining.joinToString(" → ") { it.summary() }
        ui.show(command.label() + suffix,button = "Review in Android", approval = true) {
            if (foreground && revision.consume(id)) {
                awaitingReview = false
                endTalk()
                launch(command,remaining)
            }
        }
        point(ui.reviewAction,"Review before opening")
        if (talk == null) feedback(Feedback.QUESTION,"Review before opening")
    }

    private fun launch(command: Command, remaining: List<Step>) {
        // Only resolving a launcher label scans installed apps. Other intents need no worker.
        if (command !is Command.Open) {
            invalidate()
            dispatch(actions.intent(command),remaining)
            return
        }
        work("Opening…","On this phone") { ticket ->
            val intent = withContext(Dispatchers.Default) { actions.intent(command) }
            if (revision.valid(ticket)) dispatch(intent,remaining)
        }
    }

    private fun dispatch(intent: Intent?, remaining: List<Step>) {
        if (intent == null) {
            ui.show("No unique match. Use the exact app name shown on your home screen.")
            return
        }
        try {
            if (!foreground) return ui.show("Return to Tapwing and try again.")
            clearPointer()
            startActivity(intent)
            ui.entry.text.clear()
            val result = "Opened in Android. Check the destination app to confirm any changes."
            if (remaining.isEmpty()) ui.show(result) else offerNext(result,remaining)
        } catch (_: android.content.ActivityNotFoundException) {
            clearPointer()
            ui.show("No installed app can handle that action.")
        } catch (_: SecurityException) {
            clearPointer()
            ui.show("Android blocked that action.")
        }
    }

    private fun askHandsFree() {
        if (session.state.muted) return toast("Unmute to use voice.")
        session.begin()
        if (busy()) return stop()
        if (attachment != null || sharedText != null) {
            info("Clear the attachment first", "Hands-free uses speech only. Use the single microphone button to ask about this item.")
            return
        }
        if (Build.VERSION.SDK_INT < 31) {
            info("On-device voice unavailable", "Hands-free needs Android 12 or later with a downloaded language.")
            return
        }
        val source = selected?.let {
            "Questions that need ${it.name} go directly to OpenAI using your plan. For follow-ups, Tapwing also sends part of the previous question and answer. "
        } ?: "Only local commands are enabled. Try “timer five minutes” and then “make that ten minutes”. "
        confirm("Start hands-free?", source + "Tapwing listens after each spoken reply for up to two minutes while this screen is open. Say “stop” while listening or tap Stop anytime. Actions need a tap to confirm.", "Start") {
            if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                requestPermission(Manifest.permission.RECORD_AUDIO, TALK)
            } else startTalk()
        }
    }

    private fun startTalk() {
        if (!session.canListen) return
        if (!foreground || attachment != null || sharedText != null || busy() || isFinishing || isDestroyed) return
        invalidate()
        ui.handsFree.setText(R.string.end_hands_free)
        val loop = TalkSession(voice, { title, hint -> ui.status(title,hint,true) }, ::spokenTurn) { reason ->
            val hadProposal = awaitingReview
            endTalk()
            if (hadProposal && reason != "Hands-free ended.") toast(reason)
            else {
                invalidate()
                ui.show(reason)
            }
        }
        talk = loop
        ui.root.postDelayed(talkTimeout,120_000)
        loop.start()
    }

    private fun endTalk(keepAnswer: Boolean = false) {
        val session = talk ?: return
        talk = null
        session.stop()
        ui.root.removeCallbacks(talkTimeout)
        ui.handsFree.setText(R.string.hands_free)
        if (answering && keepAnswer) return
        if (answering) {
            invalidate()
            ui.show("Voice request stopped.")
        }
        ui.status()
    }

    private fun guideControl(request: String): Boolean {
        val (target,hint) = when (request.trimEnd('?', '.').lowercase()) {
            "where do i share my screen", "how do i share my screen" -> ui.screen to "Tap Share screen, then choose what to show"
            "where do i add a photo", "how do i add a photo" -> ui.photo to "Tap Add image to choose a photo"
            "where do i make a poster", "how do i make a poster" -> ui.poster to "Open the poster editor here"
            "where do i type", "how do i switch to typing" -> ui.entry to "Tap here to type"
            else -> return false
        }
        ui.show(hint,true)
        feedback(Feedback.GUIDE,hint)
        point(target,hint)
        return true
    }

    private fun localReply(raw: String): String? {
        val text = raw.trimEnd('.', '?', '!')
        return when {
            text.equals("what time is it",true) -> android.text.format.DateFormat.getTimeFormat(this).format(java.util.Date())
            text.equals("what day is it",true) -> java.text.DateFormat.getDateInstance(java.text.DateFormat.FULL).format(java.util.Date())
            text.equals("help",true) || text.equals("what can you do",true) ->
                "Try ‘volume 30%’, ‘move Lunch to tomorrow’ for a local event, ‘open Camera’ or ‘timer five minutes’."
            else -> null
        }
    }

    private fun spokenTurn(text: String) {
        val session = talk ?: return
        spoken = false
        val steps = TaskPlan.parse(text)
        val single = steps?.singleOrNull()
        if (TaskPlan.refersToEvent(text) || (steps != null && single !is Step.Handoff && single != Step.Date && single != Step.Time)) {
            endTalk()
            ui.entry.setText(text)
            return submit(text,true)
        }
        val local = (single as? Step.Handoff)?.command
            ?: if (text.startsWith("make that ",true)) session.command(text) else null
        invalidate()
        ui.entry.setText(text)
        if (guideControl(text)) return endTalk()
        if (local != null) {
            propose(local,revision.next())
            val instruction = if (local is Command.Timer) "Tap Review or say a new duration." else "Tap Review to continue."
            session.reply("${local.label()}. $instruction", timer = local is Command.Timer)
            return
        }
        val model = selected
        val message = when (single) {
            Step.Date -> localReply("what day is it")
            Step.Time -> localReply("what time is it")
            else -> localReply(text)
        } ?: when {
            model == null -> "Try a local command or choose ChatGPT for other questions."
            Frames.link(this) == Link.OFFLINE -> "You're offline. Local commands are available."
            else -> null
        }
        if (message != null) {
            ui.show(message)
            session.reply(message)
        } else if (model != null) answer(model,text,null,null,session)
    }

    private fun microphone() {
        if (session.state.muted) return toast("Unmute to use voice.")
        session.begin()
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermission(Manifest.permission.RECORD_AUDIO, MIC)
            return
        }
        dictate(voice)
    }

    internal fun dictate(input: Speech) {
        if (!foreground || !session.canListen) return
        val timer = timerTail
        val question = volumeQuestion
        val event = lastEvent
        invalidate()
        lastEvent = event
        timerTail = timer
        volumeQuestion = question
        listening = true
        ui.status("Listening…","Tap Stop to cancel", true)
        ui.feedback(Feedback.LISTENING,"Listening…")
        val ticket = revision.next()
        fun current() = listening && foreground && revision.valid(ticket)
        input.listen({ if (current()) ui.entry.setText(it) }, { final ->
            if (current()) {
                listening = false
                ui.status()
                if (final.length > 2000) {
                    ui.entry.text.clear()
                    ui.show("That was too long. Try a shorter request. Nothing was submitted.")
                } else {
                    ui.entry.setText(final)
                    submit(final,true)
                }
            }
        }, { message ->
            if (current()) {
                listening = false
                ui.status()
                ui.show(message)
                ui.feedback(Feedback.ERROR,"Type or try again")
            }
        })
    }

    private fun review() {
        ui.attachment(attachment,sharedText)
        if (sharedText != null) {
            ui.show("Tap the text to inspect it, edit it offline or ask a question.",button = "Edit on device",onClick = ::editText)
        } else ui.show("Tap the image to inspect it. Ask where to tap or choose Clear.")
    }
    private fun loadImage(uri: Uri) {
        clear()
        work("Preparing…","Resizing on device") {
            attachment = withContext(Dispatchers.IO) { Frames.read(this@MainActivity,uri) }
            photoSource = uri
            review()
        }
    }

    private fun capture() {
        endTalk()
        if (ScreenService.isSharing) return previewFrame()
        confirm("Share a screen locally?", "Choose one app or your whole display. Minimize for a local live preview. Review keeps a separate still while viewing continues for up to one minute. Protected screens can be blank. Pause or Stop from the notification. Nothing goes to a model without your approval.", "Choose screen") {
            if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                requestPermission(Manifest.permission.POST_NOTIFICATIONS, NOTIFY)
            } else beginCapture()
        }
    }
    private fun beginCapture() {
        val notifications = getSystemService(android.app.NotificationManager::class.java)
        if (!notifications.areNotificationsEnabled() ||
            notifications.getNotificationChannel(ScreenService.CHANNEL)?.importance == android.app.NotificationManager.IMPORTANCE_NONE) {
            ui.show("Enable screen sharing notifications for the Stop control, or choose an image instead.")
            return
        }
        pendingCapture = true
        try {
            startActivityForResult(getSystemService(MediaProjectionManager::class.java).createScreenCaptureIntent(), CAPTURE)
        } catch (_: RuntimeException) {
            pendingCapture = false
            ui.show("Screen sharing is unavailable. Choose an image instead.")
        }
    }

    private fun previewFrame() {
        if (ScreenService.active.value.paused) return toast("Resume viewing first.")
        val image = ScreenService.snapshot()
        invalidate()
        ui.status()
        if (image == null) {
            ui.show("No frame available yet. Switch to a visible app, then review again.")
            return
        }
        photoSource = null
        reviewingCapture = true
        attachment = image
        sharedText = null
        review()
        if (isInPictureInPictureMode) toast("Frame captured. Expand Tapwing to review.")
    }

    @Deprecated("Framework activity callback")
    override fun onActivityResult(code: Int, result: Int, data: Intent?) {
        super.onActivityResult(code,result,data)
        if (code == CAPTURE) {
            if (!pendingCapture) return
            pendingCapture = false
            if (result == RESULT_OK && data != null) {
                clear()
                observeCapture()
                try {
                    startForegroundService(Intent(this,ScreenService::class.java).putExtra("grant",data))
                } catch (_: RuntimeException) {
                    ui.show("Android couldn’t start screen sharing. Choose an image instead.")
                }
            }
        } else if (code == IMAGE && result == RESULT_OK) data?.data?.let(::loadImage)
    }

    private fun requestPermission(permission: String, code: Int) {
        permissionRequest = code
        requestPermissions(arrayOf(permission), code)
    }

    override fun onRequestPermissionsResult(code: Int, permissions: Array<out String>, grants: IntArray) {
        super.onRequestPermissionsResult(code,permissions,grants)
        if (code != permissionRequest) return
        permissionRequest = null
        if (code == LOOKUP) {
            val title = pendingLookup ?: return
            pendingLookup = null
            dismissEditor()
            if (checkSelfPermission(Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED) lookupEvent(title)
            else ui.show("Calendar permission not granted. No event read.")
            return
        }
        if (code == CALENDAR) {
            val move = pendingMove ?: return
            pendingMove = null
            dismissEditor()
            if (calendarAllowed()) prepareChange(move.change,move.remaining,move.expected)
            else ui.show("Calendar permission not granted. No event changed.")
            return
        }
        if (grants.firstOrNull() != PackageManager.PERMISSION_GRANTED) {
            ui.show(if (code == NOTIFY) "Notifications are needed for the Stop control. You can select an image instead." else "You can still type commands.")
        } else when (code) {
            MIC -> if (session.canListen) {
                if (foreground) microphone() else pendingMic = true
            }
            NOTIFY -> beginCapture()
            TALK -> if (foreground) startTalk() else pendingTalk = true
        }
    }
}
