package io.github.sundaram2021.tapwing

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.WindowManager
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.Toast
import io.github.sundaram2021.tapwing.auth.ChatLogin
import io.github.sundaram2021.tapwing.auth.SignInService
import io.github.sundaram2021.tapwing.auth.Vault
import io.github.sundaram2021.tapwing.capture.Frames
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
        editor.putExtra("photo",photoSource)
        cancelSession()
        ui.status()
        startActivity(editor)
    }

    private val session = SessionController { ui.renderSession(it) }
    private var inPictureInPicture = false
    private var launching = false
    private var mini: MiniLaunch? = null
    private val compact = lazy { CompactWindow(this, ::stop) }
    private val memory = ConversationMemory()
    private var speechProbe: Job? = null
    private var pendingMic = false
    private var permissionRequest: Int? = null
    private var accountGeneration = 0
    private var browserReturn: (() -> Unit)? = null
    private val voiceHolder = lazy { Voice(this) }
    private val voice by voiceHolder
    private fun voiceIfReady() = if (voiceHolder.isInitialized()) voice else null
    private val prefs by lazy { getSharedPreferences("voice-setup",MODE_PRIVATE) }
    private var automatic = false
    private var bubblePaused = false
    private var paused = false
    private var setup = false
    private var voiceRequested = false
    private val phoneSetup by lazy { if (BuildConfig.SCREEN_CONTROL) PhoneSetup(this,tasks) else null }
    private var crossApp = false
    private var microphoneLease = false
    private var readiness: android.os.ResultReceiver? = null
    private var leaseGeneration = 0L
    private var calendarRequired = false
    private var speaking = false
    private var silenceCount = 0
    private var afterHandoff: List<Step>? = null
    private var handoffDeadline = 0L
    private val suggestionReview = SuggestionReview()
    private var reviewingSuggestion = false
    private var nextSuggestion: Suggestion? = null
    private val expireSuggestion = Runnable {
        if (reviewingSuggestion) {
            discardSuggestion()
            ui.show("Suggestion expired. Ask again when ready.")
            ui.status()
        }
    }
    private var setupDialog: AlertDialog? = null
    private var handedOff = false
    private var readyMessage = false
    private var startingLease = false
    private val setupTimeout = Runnable { if (setup) requireSetup("Setup timed out") }
    private val listenAgain = Runnable {
        if (crossApp || !automatic || paused || voiceBusy() || !session.canListen || ui.entry.hasFocus()) return@Runnable
        if (!foreground && !backgroundAllowed()) return@Runnable
        if (!accessReady()) return@Runnable requireSetup("Setup required")
        if (foreground && !hasWindowFocus()) return@Runnable
        dictate(voice)
    }
    private var canReplace = false
    private var foreground = false
    // Keep coroutine dispatchers and networking off the first frame.
    private val scope = lazy { CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate) }
    private val tasks by scope
    private var awaitingReview = false
    private var answering = false
    private var calculatorPending = false
    private var calculatorLaunched = false
    private val vault by lazy { Vault(applicationContext) }
    private val network by lazy { Transport() }
    private val login by lazy { ChatLogin(vault, network) }
    private val chat by lazy { ChatPlan(login,network) }
    private val actions by lazy { AndroidActions(applicationContext) }
    private val revision = Revision()
    private var task: Job? = null
    private var listening = false
    private var dictationTimeout: Runnable? = null
    @Volatile private var selected: Model? = null
    private var models: List<Model> = emptyList()
    private var rejectedModel: String? = null
    private var usageHold: ConnectionIssue? = null
    private var retryAfter = 0L
    private var attachment: Bitmap? = null
    private var sharedText: String? = null
    @Volatile private var cloudConsent = false
    private var wasCapturing = false
    private var enlarged: AlertDialog? = null
    private var lastEvent: DeviceChanges.Event? = null
    private data class VolumeQuestion(val tail: List<Step>, val spoken: Boolean, val handsFree: Boolean)
    private var volumeQuestion: VolumeQuestion? = null
    private var spoken = false
    private var hasFeedback = false
    private var preparingChange = false

    private val screenOff = ScreenOff {
        pendingMic = false
        permissionRequest = null
        if (automatic || startingLease || setup || microphoneLease) pauseHandsFree()
        else {
            invalidate()
            if (!session.state.stopped) ui.status()
        }
    }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        screenOff.start(this)
        window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        android.os.Trace.beginSection("Tapwing.home")
        try {
            ui = Home(this)
            setContentView(ui.windowContent)
            inPictureInPicture = isInPictureInPictureMode
            session.update(muted = state?.getBoolean("muted") == true,
                stopped = state?.getBoolean("stopped") == true,
                minimized = inPictureInPicture)
            if (inPictureInPicture) {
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
        if (this !is SelectionActivity && !prefs.contains("enabled") && !prefs.getBoolean("cloud", false) &&
            intent.action == Intent.ACTION_MAIN) {
            ui.offerOffline = true
            ui.offline.setOnClickListener { configureAccess(false, false, offline = true) }
        }
        ui.connect.setOnClickListener { endTalk(); connect() }
        ui.stop.setOnClickListener { stop() }
        ui.dismissTimeout.setOnClickListener { if (ui.awaitingStop) stop() }
        if (session.state.stopped && state?.getBoolean("awaitingStop") == true) {
            ui.holdStop(true)
        }
        ui.mute.setOnClickListener { toggleMute() }
        ui.floating.visibility = if (this is SelectionActivity) View.GONE else View.VISIBLE
        ui.floating.setOnClickListener { startFloating() }
        ui.minimize.setOnClickListener {
            if (this is SelectionActivity) minimize() else startFloating()
        }
        ui.restore.setOnClickListener { restore() }
        ui.quit.setOnClickListener { quit() }
        ui.renderSession(session.state)
        ui.options.setOnClickListener { endTalk(); options() }
        ui.model.setOnClickListener { endTalk(); if (models.isEmpty()) signIn(false) else pickModel() }
        ui.onText = { sharedText?.let { info("Shared text",it) } }
        ui.onPreview = { attachment?.let { image ->
            enlarged = AlertDialog.Builder(this).setView(ScreenPreview(this).apply {
                setImageBitmap(image)
                marker = ui.preview.marker
                adjustViewBounds = true
            }).setPositiveButton("Close",null).setOnDismissListener { enlarged = null }.show()
        } }
        ui.phone.setOnClickListener {
            cancelSession()
            phoneOptions()
        }
        ui.examples.setOnClickListener { endTalk(); commandHelp() }
        ui.voicePause.setOnClickListener {
            if (bubblePaused) ListeningService.active?.resumeBubble()
            else if (paused) resumeVoice() else pauseHandsFree()
        }
        ui.entry.setOnFocusChangeListener { _, focused -> if (focused) {
            if (microphoneLease || startingLease) pauseHandsFree() else interruptAudio()
            if (calculatorPending) {
                invalidate()
                ui.status()
            }
        } }
        ui.mic.setOnClickListener {
            if (speaking && volumeQuestion != null) {
                interruptAudio()
                microphone()
            } else if (voiceBusy()) stop()
            else if (!reviewingSuggestion && volumeQuestion == null && prefs.getBoolean("enabled",false) &&
                prefs.getBoolean("cross",false) && prefs.getBoolean(VoiceBubble.ENABLED,false)) startFloating()
            else microphone()
        }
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
                if (!awaitingReview && !reviewingSuggestion && !answering && !preparingChange) return
                invalidate()
                ui.status()
                ui.show("Request changed.")
            }
        })
        ui.onClear = { clear() }
        ui.onShare = ::shareReply
        ui.onRead = {
            endTalk()
            voice.read(ui.response.text.toString(), {}) {
                if (voice.readbackMuted) ui.feedback(Feedback.GUIDE, Voice.MUTED)
                else toast("No offline voice is available.")
            }
        }


        val retained = lastNonConfigurationInstance as? Note
        if (state == null) receive(intent)
        else if (retained != null) {
            sharedText = retained.text
            canReplace = retained.writable
            review()
        }
        val generation = accountGeneration
        ui.root.post {
            if (!isDestroyed && !isFinishing) tasks.launch {
                val connected = withContext(Dispatchers.IO) {
                    runCatching { vault.read().has("access") }.getOrDefault(false)
                }
                if (accountGeneration == generation) {
                    session.update(signedIn = connected)
                    if (connected && selected == null && prefs.getBoolean("cloud",false)) {
                        val id = prefs.getString("modelId", null)
                        val label = prefs.getString("modelLabel", null)
                        if (!id.isNullOrBlank() && !label.isNullOrBlank() && !automatic &&
                            !setup && !busy() && !session.state.stopped) selectModel(Model(id,label))
                    }
                    if (foreground && !busy() && !ui.entry.hasFocus() &&
                        (connected || prefs.getBoolean("enabled",false))) onboard()
                }
            }
        }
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
                if (models.isEmpty()) {
                    ui.show("No models available. Try later or choose offline commands.",
                        button = "Refresh models") { signIn(false) }
                    return@work
                }
                ui.show("Choose a ChatGPT model.", button = "Choose model") { pickModel() }
                if (foreground) pickModel()
            }
        }
    }

    private fun pickModel() {
        val names = models.map {
            if (it.id == rejectedModel) "${it.name} (previously unavailable)" else it.name
        }.toTypedArray()
        if (names.isEmpty()) return
        AlertDialog.Builder(this).setTitle("ChatGPT models").setSingleChoiceItems(names,models.indexOf(selected)) { d, i ->
            invalidate()
            ui.status()
            selectModel(models[i])
            ui.show("Model selected. Ask a new question.")
            d.dismiss()
            ui.root.post {
                if (foreground && !cloudConsent) {
                    confirm("Use your ChatGPT plan?", "New questions go to OpenAI with the previous eligible exchange and use your ChatGPT allowance or credits. Manage usage in ChatGPT settings. Local commands stay on this phone.", "Enable") {
                        prefs.edit().putBoolean("cloud",true).apply()
                        cloudConsent = true
                        ui.offerOffline = false
                        ui.reset()
                    }
                } else if (foreground) onboard()
            }
        }.setPositiveButton("Refresh") { _,_ -> signIn(false) }.setNegativeButton("Close",null).show()
    }

    internal fun selectModel(item: Model) {
        if (item != selected) {
            if (microphoneLease || startingLease) pauseHandsFree()
            memory.clear()
        }
        rejectedModel = null
        selected = item
        prefs.edit().putString("modelId",item.id).putString("modelLabel",item.name).apply()
        cloudConsent = prefs.getBoolean("cloud",false)
        ui.account("ChatGPT", "${item.name}  ▾")
    }

    internal fun useLocalMode() {
        clear()
        prefs.edit().putBoolean("cloud", false).apply()
        cloudConsent = false
        selected = null
        ui.account("On device", null)
        onboard()
    }

    private fun planPaused(): Boolean {
        val issue = usageHold
        if (issue != null) {
            recoverConnection(issue)
            return true
        }
        if (android.os.SystemClock.elapsedRealtime() >= retryAfter) return false
        ui.show("Please wait a few seconds before asking again.")
        return true
    }

    internal fun recoverConnection(issue: ConnectionIssue) {
        hasFeedback = true
        ui.feedback(Feedback.ERROR, issue.hint)
        when (issue.recovery) {
            Recovery.USAGE_LIMIT -> {
                usageHold = issue
                ui.show(issue.hint, button = "Check usage") {
                    info("ChatGPT usage", "Open ChatGPT Settings → Usage to check your limit. When available, ask again.")
                    usageHold = null
                }
                return
            }
            Recovery.RETRY_LATER -> {
                retryAfter = android.os.SystemClock.elapsedRealtime() + 3000
                ui.show(issue.hint)
                return
            }
            Recovery.CHANGE_MODEL -> {
                rejectedModel = selected?.id ?: rejectedModel
                models = emptyList()
            }
            else -> Unit
        }
        memory.clear()
        selected = null
        prefs.edit().remove("modelId").remove("modelLabel").apply()
        if (issue.needsSignIn) {
            models = emptyList()
            session.update(signedIn = false)
        }
        ui.account("ChatGPT", null)
        val button = when {
            issue.needsSignIn -> "Reconnect ChatGPT"
            rejectedModel != null -> "Refresh models"
            models.isEmpty() -> "Connect ChatGPT"
            else -> "Choose model"
        }
        ui.show(issue.hint, button = button) {
            if (microphoneLease || startingLease) pauseHandsFree() else endTalk()
            when {
                issue.needsSignIn -> signIn(true)
                rejectedModel != null -> signIn(false)
                else -> connect()
            }
        }
    }

    private fun phoneOptions() {
        if (BuildConfig.SCREEN_CONTROL) {
            phoneSetup?.open { startAcrossApps() }
        } else info("Tapwing Float", "Tap Floating voice, allow display over other apps, then tap Floating voice again. Drag the mic to move it. Say “Open Clock” or “Search for lakes”. Say “Pause” and tap the mic to resume. Say “Stop” to remove it.\n\nThis edition has no Accessibility service. It can’t inspect, tap, type or scroll inside other apps. Calculator answers are worked out here.")
    }

    private fun commandHelp() = info("Voice commands",
        "On this phone\n“Open Camera”\n“Timer five minutes”\n“Set volume to 30 percent”\n“Maps coffee nearby”\n“Text 5551234 On my way”\n\n" +
        (if (BuildConfig.SCREEN_CONTROL) "With Phone control and hands-free\n“Go home” · “Go back” · “Recent apps”\n“Show grid” · “Grid five” · “Tap two”\n“Show numbers” · “Tap Send” · “Confirm send”\n“Point to Search” · “Read controls”\n“Scroll down” · “Scroll up” · “Move bar”\n“Open Clock then tap Timer”\n“Type hello” · “Read that” · “Clear answer”\n\n" else "In Tapwing Float\n“18 times 7” · “What time is it?”\nFloat cannot tap or type in other apps.\n\n") +
        "With a connected model\n“Ask ChatGPT why the sky is blue”\n\nSay “pause” to close the mic or “stop” to end the session.")

    private fun startFloating() {
        if (this is SelectionActivity || setup || startingLease || !foreground) return
        if (session.state.muted) return toast("Unmute to start voice.")
        if (microphoneLease && ListeningService.active?.floatingActive == true) {
            if (bubblePaused) ListeningService.active?.resumeBubble()
            moveTaskToBack(true)
            return
        }
        cancelSession()
        if (BuildConfig.SCREEN_CONTROL) {
            if (PhoneAccess.connected == null || !prefs.getBoolean(PhoneAccess.ENABLED,false)) {
                phoneOptions()
                return
            }
        } else if (!android.provider.Settings.canDrawOverlays(this)) {
            return confirm("Show a floating mic?", "Allow Tapwing Float to display a movable microphone and search controls above other apps. It cannot see or operate their screens. Return here and tap Floating voice when ready.", "Open settings") {
                val settings = android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION
                runCatching { startActivity(Intent(settings,Uri.parse("package:$packageName"))) }
                    .recoverCatching { startActivity(Intent(settings)) }
                    .onFailure { ui.show("Open Display over other apps in Android settings.") }
            }
        }
        startAcrossApps()
    }

    private fun startAcrossApps() {
        if (session.state.muted) return toast("Unmute to start hands-free.")
        if (prefs.getBoolean("enabled",false) && prefs.getBoolean("cross",false) &&
            prefs.getBoolean(VoiceBubble.ENABLED,false)) resumeVoice()
        else setupDialog = ui.offerBackgroundListening({
            prefs.edit().putBoolean(VoiceBubble.ENABLED,true).putBoolean("enabled",true)
                .putBoolean("cross",true).apply()
            resumeVoice()
        }, { ui.status() })
    }

    private fun launchOptions() {
        val modes = arrayOf("Pointer and mini window", "Instant with mini window", "Instant without mini window")
        AlertDialog.Builder(this).setTitle("Opening apps and searches")
            .setSingleChoiceItems(modes, prefs.getInt("launchMode",0)) { dialog, mode ->
                prefs.edit().putInt("launchMode",mode).apply()
                dialog.dismiss()
            }.setNegativeButton("Cancel",null).show()
    }

    private fun options() {
        val items = listOfNotNull(
            "Commands and examples", "Privacy and data", "Forget ChatGPT connection", "Add Quick Settings tile", "Clear current task",
            if (session.state.muted) "Unmute" else "Mute",
            "Set up optional access",
            if (BuildConfig.SCREEN_CONTROL) "Phone control" else "About Tapwing Float", "Hands-free setup", "Pointer and mini window", "Voice and replies",
            if (selected != null || prefs.getBoolean("cloud", false)) "Use offline commands only" else null
        )
        AlertDialog.Builder(this).setTitle("Tapwing").setItems(items.toTypedArray()) { _, i ->
            when (i) {
                0 -> info("Try a command", "Open Camera\nOpen Calculator\nWi-Fi settings\nOpen Bluetooth\nTimer 5 minutes\nAlarm 7:30 am\nMaps coffee nearby\nSearch for sunset times\nSet media volume to 30%\nCalendar Lunch with Sam\nMove Lunch with Sam to tomorrow\nDial 5551234\nText 5551234 See you soon\n\nVoice uses the offline language installed on your phone. Choose English, Hindi or Hinglish under Voice and replies. For other questions, choose ChatGPT.")
                1 -> info("Your data", "Tapwing has no account server, analytics or saved task history. Offline voice uses your device. Calculator controls and results stay on the phone. Authorized local changes run immediately.\n\nChatGPT requests go to OpenAI. External apps and your keyboard have their own privacy rules. Forgetting a connection clears local credentials. Revoke provider access separately in ChatGPT settings.")
                2 -> confirm("Forget ChatGPT?", "Remove this phone’s encrypted sign-in details and return to local commands. To revoke access, also disconnect in ChatGPT settings.", "Forget") {
                    clear()
                    prefs.edit().clear().apply()
                    rejectedModel = null
                    usageHold = null
                    retryAfter = 0L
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
                6 -> configureAccess(prefs.getBoolean("enabled",false),prefs.getBoolean("cross",false),
                    startVoice = !prefs.getBoolean("paused",false))
                7 -> phoneOptions()
                8 -> askHandsFree()
                9 -> launchOptions()
                10 -> voiceOptions()
                11 -> useLocalMode()
            }
        }.show()
    }

    private fun voiceOptions() {
        val options = arrayOf("English","हिन्दी","Hinglish · English and Hindi","Read answers aloud",
            "Also send spoken questions to ChatGPT")
        val active = prefs.getInt("speechLanguage",0).coerceIn(0,2)
        val values = booleanArrayOf(active == 0,active == 1,active == 2,
            prefs.getBoolean("readAnswers",false),prefs.getBoolean("spokenQuestions",false))
        AlertDialog.Builder(this).setTitle("Voice and replies")
            .setMultiChoiceItems(options,values) { dialog,index,selected ->
                if (index < 3) {
                    for (i in 0..2) {
                        values[i] = i == index
                        (dialog as AlertDialog).listView.setItemChecked(i,i == index)
                    }
                } else values[index] = selected
            }.setNegativeButton("Cancel",null)
            .setPositiveButton("Save") { _,_ ->
                fun save() {
                    prefs.edit().putInt("speechLanguage",values.indexOf(true).coerceIn(0,2))
                        .putBoolean("readAnswers",values[3]).putBoolean("spokenQuestions",values[4]).apply()
                    toast("Saved. Start floating voice to use these settings.")
                }
                if (values[4] && !prefs.getBoolean("spokenQuestions",false)) {
                    confirm("Send spoken questions?", "When connected, questions like “Why is the sky blue?” can go to OpenAI without saying “Ask ChatGPT”. The previous eligible question and reply can go too. Anyone nearby can speak. Leave off for explicit requests only.", "Enable") { save() }
                } else save()
            }.setNeutralButton("Speech packs") { _,_ ->
                info("Offline speech","Use an installed on-device language. Hinglish asks Android 14 and later to switch between English (India) and Hindi. Support varies by device. Install both offline packs in Android voice settings.")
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
                point(ui.answer,"Edited on device",true)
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
        ui.phone.text = when {
            !BuildConfig.SCREEN_CONTROL -> "About Float"
            !prefs.getBoolean(PhoneAccess.ENABLED,false) -> "Phone control"
            PhoneAccess.connected == null -> "Finish setup"
            else -> "Phone control ✓"
        }
        if (pendingMic) {
            pendingMic = false
            if (session.canListen) microphone()
        }
        if (setup) advanceSetup()
        else if (handedOff) {
            handedOff = false
            val next = nextSuggestion
            nextSuggestion = null
            val remaining = afterHandoff
            afterHandoff = null
            if (next != null && android.os.SystemClock.elapsedRealtime() < handoffDeadline && canExecute()) {
                offerSuggestion(next)
            } else if (remaining != null && android.os.SystemClock.elapsedRealtime() < handoffDeadline && canExecute()) {
                runSteps(remaining)
            } else scheduleListen()
        } else scheduleListen()
    }

    override fun onPause() {
        if (launching) {
            invalidate()
            ui.status()
        }
        clearPointer()
        foreground = false
        if (reviewingSuggestion) {
            discardSuggestion()
            ui.show("Suggestion canceled.")
            ui.status()
        }
        speechProbe?.cancel()
        if (!backgroundAllowed()) {
            if (listening) ui.status()
            interruptAudio()
            if (preparingChange || calculatorPending && !calculatorLaunched) invalidate()
        }
        super.onPause()
    }

    // Keep passive input only in RAM. Never recreate a pending action, permission or approval.
    private data class Note(val text: String, val writable: Boolean)

    override fun onRetainNonConfigurationInstance(): Any? = sharedText?.let { Note(it, canReplace) }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean("muted", session.state.muted)
        outState.putBoolean("stopped", session.state.stopped)
        outState.putBoolean("awaitingStop", ui.awaitingStop)
        super.onSaveInstanceState(outState)
    }

    override fun onDestroy() {
        discardSuggestion()
        endTalk()
        if (scope.isInitialized()) tasks.cancel()
        voiceIfReady()?.close()
        screenOff.close()
        if (compact.isInitialized()) compact.value.observe(false)
        super.onDestroy()
    }

    companion object {
        private const val MIC = 21
        private const val SETUP = 25
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (launching) invalidate()
        restore()
        receive(intent)
    }

    @Suppress("DEPRECATION")
    private fun receive(incoming: Intent) {
        when (incoming.action) {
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

    private fun voiceBusy() = launching || speechProbe?.isActive == true || task?.isActive == true || listening || speaking
    private fun busy() = voiceBusy()
    private fun invalidate() {
        launching = false
        mini?.let(::removeMini)
        discardSuggestion()
        nextSuggestion = null
        clearPointer()
        hasFeedback = false
        revision.next()
        afterHandoff = null
        if (foreground) handedOff = false
        lastEvent = null
        volumeQuestion = null
        preparingChange = false
        browserReturn = null
        if (awaitingReview) ui.show("Previous action canceled.")
        awaitingReview = false
        answering = false
        calculatorPending = false
        task?.cancel()
        task = null
        interruptAudio()
    }
    internal fun toggleMute() {
        val direct = ui.directListening || ui.checkingSpeech
        session.update(muted = !session.state.muted)
        if (session.state.muted) {
            pauseVoice()
            if (direct && volumeQuestion != null) ui.feedback(Feedback.QUESTION, "What percentage?")
            else if (direct) ui.status()
        }
    }

    private fun cancelPendingMic() {
        pendingMic = false
        if (permissionRequest == MIC) permissionRequest = null
    }

    private fun pauseVoice() {
        cancelPendingMic()
        if (automatic) pauseHandsFree() else interruptAudio()
    }

    private fun minimize() {
        clearPointer()
        pauseVoice()
        getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(ui.entry.windowToken,0)
        session.update(minimized = true)
        if (this !is SelectionActivity && !compact.value.enter()) {
            toast("Picture-in-picture unavailable. Tap Restore to return.")
        }
    }

    private fun restore() = session.update(minimized = false)

    override fun onPictureInPictureModeChanged(active: Boolean, config: android.content.res.Configuration) {
        super.onPictureInPictureModeChanged(active, config)
        inPictureInPicture = active
        compact.value.observe(active)
        session.update(minimized = active)
        ui.setPictureInPicture(active)
        if (!active && foreground) scheduleListen()
    }

    override fun onStop() {
        if (inPictureInPicture && !isChangingConfigurations) stop()
        super.onStop()
    }

    private fun quit() {
        clear()
        cloudConsent = false
        if (this is SelectionActivity) finish() else finishAndRemoveTask()
    }

    private fun cancelSession() {
        pendingMic = false
        permissionRequest = null
        endTalk()
        paused = false
        ui.voiceMode(false)
        invalidate()
    }

    private fun stop() = finishSession(null)

    private fun finishSession(timeout: String?) {
        // Keep the same switch target through timeout without extending the mic lease.
        ui.holdStop(timeout != null)
        setupDialog?.dismiss()
        if (automatic || setup || paused) prefs.edit().putBoolean("paused",true).apply()
        cancelSession()
        session.stop()
        ui.status()
        spoken = false
        ui.show(timeout ?: "Stopped")
    }
    private fun clear() {
        cancelSession()
        spoken = false
        memory.clear()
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
            } catch (e: CalculatorFailure) {
                if (revision.valid(id)) ui.show(e.hint)
            } catch (e: ConnectionIssue) {
                if (!revision.valid(id)) return@launch
                if (e.needsSignIn || e.recovery != null) {
                    recoverConnection(e)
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
                    calculatorPending = false
                    if (!hasFeedback) ui.status()
                    scheduleListen()
                }
            }
        }
    }

    private fun feedback(kind: Feedback, message: String, speech: String? = null) {
        hasFeedback = true
        ui.feedback(kind, message)
        if (spoken && session.canListen && (foreground || backgroundAllowed())) {
            speaking = true
            fun done() {
                speaking = false
                scheduleListen()
            }
            voice.readIn(Voice.commandLocale, speech ?: message, ::done) {
                if (voice.readbackMuted) {
                    speaking = false
                    if (automatic) pauseHandsFree()
                    ui.feedback(Feedback.GUIDE, "$message ${Voice.MUTED}")
                } else done()
            }
        }
    }

    private fun runSteps(steps: List<Step>, previous: String = "") {
        val facts = steps.takeWhile { it == Step.Time || it == Step.Date }
        val answer = facts.joinToString(" · ", prefix = if (previous.isBlank()) "" else "$previous · ") {
            val now = java.util.Date()
            if (it == Step.Time) android.text.format.DateFormat.getTimeFormat(this).format(now)
            else java.text.DateFormat.getDateInstance(java.text.DateFormat.FULL).format(now)
        }
        val remaining = steps.drop(facts.size)
        if (facts.isNotEmpty()) {
            if (remaining.isNotEmpty()) return continueSteps(answer,remaining)
            ui.show(answer,true)
            point(ui.answer,"On this phone",true)
            feedback(Feedback.VERIFIED,answer)
            return
        }
        val tail = steps.drop(1)
        when (val step = steps.first()) {
            is Step.Lookup -> lookupEvent(step.title)
            is Step.Handoff -> if (canExecute()) launch(step.command,tail,previous)
            is Step.Change -> prepareChange(step.change,tail,previous = previous)
            is Step.Design -> openPoster(step.subject,step.edits)
            is Step.Rewrite -> {
                val source = sharedText ?: return ui.show("Share or select text first. Nothing changed.")
                val output = step.edits.fold(source) { value, edit -> edit.apply(value) }
                if (output.length > TextEdit.LIMIT) return ui.show("The edited text is too long. Try a shorter selection.")
                presentText(output)
                point(ui.answer,"Draft edited",true)
                feedback(Feedback.VERIFIED,"Draft ready")
            }
            Step.AskVolume -> {
                volumeQuestion = VolumeQuestion(tail,spoken,automatic)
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

    private fun continueSteps(result: String, remaining: List<Step>) {
        ui.show(result)
        if (!canExecute()) return
        val id = revision.next()
        ui.root.post {
            if (revision.consume(id) && canExecute()) runSteps(remaining,result)
        }
    }

    private fun canExecute() = (foreground || backgroundAllowed()) && !isFinishing && !isDestroyed &&
        !session.state.minimized && !session.state.stopped &&
        !getSystemService(android.app.KeyguardManager::class.java).isKeyguardLocked


    private fun dismissEditor() {
        ui.root.requestFocus()
        getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(ui.entry.windowToken,0)
    }

    private fun submit(raw: String, fromVoice: Boolean = false) {
        if (setup || permissionRequest != null) return
        val request = raw.trim()
        if (fromVoice && request.trimEnd('.', '!').equals("run suggestion",true)) return acceptSuggestion()
        if (request.isBlank()) return toast("Type a command or tap the microphone.")
        if (!fromVoice) {
            if (microphoneLease) pauseHandsFree()
            ui.entry.text.clear()
        }
        dismissEditor()
        when (request.trimEnd('.', '!').lowercase()) {
            "stop", "cancel", "stop listening" -> return stop()
            "pause", "pause listening" -> return pauseHandsFree()
            "clear", "clear current task" -> return clear()
        }
        val event = lastEvent
        val pending = volumeQuestion
        if (automatic && !accessReady()) return requireSetup("Setup required")
        session.begin()
        invalidate()
        spoken = fromVoice
        silenceCount = 0
        scheduleListen()
        ui.status()
        Calculation.localReply(request)?.let { return feedback(Feedback.GUIDE, it) }
        if (TaskPlan.refersToEvent(request)) {
            if (event == null) return ui.show("Which event? Ask “When is Lunch on my calendar?” first.")
            return prepareChange(DeviceChange.Move(event.title),expected = event)
        }
        if (pending != null) {
            val answer = TaskPlan.volumeAnswer(request)
            if (answer != null || request.first().isDigit() || request.first() in "+-−." ||
                request.startsWith("minus ",true) || request.startsWith("negative ",true)) {
                if (pending.handsFree && !grantsReady()) return requireSetup("Setup required")
                spoken = pending.spoken
                if (answer == null) {
                    volumeQuestion = pending
                    feedback(Feedback.QUESTION,"What percentage?")
                    return
                }
                return runSteps(listOf(answer) + pending.tail)
            }
        }
        Calculation.parse(request)?.let { calculation ->
            if (!BuildConfig.SCREEN_CONTROL) {
                val answer = "Local answer: ${calculation.answer}"
                ui.show(answer, true)
                return feedback(Feedback.VERIFIED, answer)
            }
            if (fromVoice) return feedback(Feedback.QUESTION, "Use hands-free in other apps for Calculator.")
            val connected = prefs.getBoolean("cloud", false)
            val model = selected
            if (connected && planPaused()) return
            if (connected && (!cloudConsent || model == null)) {
                return recoverConnection(ConnectionIssue("Connect ChatGPT and choose a model before calculating."))
            }
            val access = CalculatorAccess.connected
            if (!prefs.getBoolean("calculator",false) || access == null) {
                ui.show("Enable Calculator in optional access.",button = "Setup")  {
                    configureAccess(prefs.getBoolean("enabled", false), prefs.getBoolean("cross", false), startVoice = false)
                }
                return
            }
            return work("Calculator", "Stop cancels remaining keys") { ticket ->
                answering = true
                calculatorPending = true
                calculatorLaunched = false
                yield()
                fun sameMode() = prefs.getBoolean("cloud", false) == connected &&
                    (!connected || cloudConsent && selected == model)
                val enter = access.prepare()
                if (!sameMode() || !revision.valid(ticket) || !prefs.getBoolean("calculator", false)) return@work
                if (connected) {
                    val reply = withTimeoutOrNull(12000) { chat.ask(checkNotNull(model), request, null, null, null, calculator = true) {} }
                        ?: return@work ui.show("ChatGPT timed out. Nothing entered.")
                    if (!calculation.authorized(reply)) return@work ui.show("Calculation did not match. Nothing entered.")
                }
                if (!foreground || !hasWindowFocus() || ui.entry.hasFocus()) return@work ui.show("Return to Tapwing and try again.")
                calculatorLaunched = true
                val actual = enter(calculation) {
                    prefs.getBoolean("calculator",false) &&
                        !getSystemService(android.app.KeyguardManager::class.java).isKeyguardLocked &&
                        getSystemService(android.os.PowerManager::class.java).isInteractive && sameMode() && revision.valid(ticket)
                }
                ui.show("Calculator shows $actual.",true)
            }
        }
        if (guideControl(request)) return
        val route = ScreenRoute.parse(request)
        val live = if (route == null) LiveRequest.parse(request) else null
        if (route != null && (route.app == null || route.steps.any {
                it is ScreenRoute.Approve || it is ScreenRoute.Tap && it.label in ScreenRoute.consequential
            })) {
            return ui.show("Use floating voice in the app to review and control its screen.",button = "Phone control") { phoneOptions() }
        }
        val phoneReady = BuildConfig.SCREEN_CONTROL && PhoneAccess.connected != null && prefs.getBoolean(PhoneAccess.ENABLED,false)
        if (route != null || live != null && (phoneReady || (live as? LiveRequest.Search)?.app != "Google")) {
            if (route == null && live !is LiveRequest.Search) return ui.show("Say the app and a short search term.")
            if (!BuildConfig.SCREEN_CONTROL) return ui.show("In-app actions need Tapwing Phone control.")
            if (route == null && (live as? LiveRequest.Search)?.app == null)
                return ui.show("Use floating voice in the app you want to search.")
            val access = PhoneAccess.connected
            if (access == null || !prefs.getBoolean(PhoneAccess.ENABLED,false)) {
                return ui.show("Enable Phone control for ordinary apps.",button = "Phone control") { phoneOptions() }
            }
            if (!foreground || this is SelectionActivity) return ui.show("Open Tapwing to start this request.")
            work("Opening…","Following your instructions") { ticket ->
                val owner = Any()
                if (!access.attach(owner,::stop,::stop)) return@work ui.show("Stop the active session first.")
                try {
                    fun valid() = revision.valid(ticket) && !isFinishing && !isDestroyed
                    val result = if (route != null) access.route(owner,route,::valid)
                        else access.live(owner,null,live as LiveRequest.Search,null,::valid)
                    if (revision.valid(ticket) && result != null) ui.show(result)
                } finally { access.detach(owner) }
            }
            return
        }
        val phoneCommand = PhoneCommand.parse(request)
        if (PhoneCommand.inAppSearch(request) ||
            phoneCommand != null && phoneCommand !is PhoneCommand.Launch && phoneCommand !is PhoneCommand.Ask) {
            if (!BuildConfig.SCREEN_CONTROL) {
                val hint = "Tapwing Float can open apps but can’t control their screens."
                ui.show(hint,button = "Voice commands") { commandHelp() }
                return feedback(Feedback.QUESTION,hint)
            }
            val message = "Use hands-free in other apps for that command."
            ui.show(message,button = "Phone control") { endTalk(); phoneOptions() }
            return feedback(Feedback.QUESTION,message)
        }
        // PhoneCommand has already parsed a complete single handoff.
        if (phoneCommand is PhoneCommand.Launch) return runSteps(listOf(Step.Handoff(phoneCommand.command)))
        TaskPlan.parse(request)?.let { return runSteps(it) }
        localReply(request)?.let {
            ui.show(it,true)
            return
        }
        if (!foreground) {
            feedback(Feedback.QUESTION,"Return to Tapwing for that request.")
            return
        }
        val model = selected
        if (model == null) {
            ui.show("Connect ChatGPT for that request, or try “tell me the time then set a timer for five minutes”.",
                button = "Connect ChatGPT") { connect() }
            point(ui.reviewAction,"Connect for more requests")
            feedback(Feedback.QUESTION,"Connect ChatGPT or try a local task")
            return
        }
        if (planPaused()) return
        if (!cloudConsent || !prefs.getBoolean("cloud",false)) return requireSetup("Enable ChatGPT in setup")
        if (Frames.link(this) == Link.OFFLINE) {
            ui.show("You’re offline. Local commands are ready. Nothing has been queued.")
            return
        }
        val frame = attachment
        val shared = sharedText
        if (frame != null || shared != null) {
            if (fromVoice && automatic) return requireSetup("Use manual input to share attachments")
            val approval = revision.next()
            confirm("Send this item to ChatGPT?", "Your question and the displayed item go to OpenAI using your plan.", "Send") {
                if (selected == model && attachment === frame && sharedText == shared && revision.consume(approval)) {
                    answer(model,request,frame,shared)
                }
            }
        } else answer(model,request,null,null)
    }

    private fun answer(model: Model, request: String, image: Bitmap?, shared: String?) {
        val plain = image == null && shared == null
        val previous = if (plain) memory.previous else null
        ui.show("Waiting for ${model.name}…")
        work("Thinking…","Tap Stop to interrupt") { ticket ->
            answering = true
            ui.feedback(Feedback.THINKING,"Thinking…")
            val encoded = withContext(Dispatchers.Default) { image?.let { Frames.encode(it, Frames.budget(this@MainActivity)) } }
            val result = withContext(Dispatchers.IO) {
                ensureActive()
                if (!prefs.getBoolean("cloud",false)) throw SecurityException()
                chat.ask(model,request,encoded,shared,previous) { delta ->
                    tasks.launch { if (revision.valid(ticket) && task?.isActive == true) ui.show(delta) }
                }
            }
            if (!revision.valid(ticket)) return@work
            val proposal = if (plain) Suggestion.fromCompleted(result) else null
            if (plain && proposal == null && !result.startsWith("ACTION ") && !result.startsWith("PLAN")) {
                memory.remember(request,result)
            }
            val guide = if (image != null) Guide.parse(result) else null
            when {
                proposal != null -> offerSuggestion(proposal)
                guide != null -> {
                    ui.show("On the reviewed image: ${guide.instruction}",true)
                    ui.preview.marker = guide
                }
                else -> {
                    presentText(result)
                    point(ui.answer,"ChatGPT")
                    feedback(Feedback.GUIDE,"Reply ready",result)
                }
            }
        }
    }

    private fun discardSuggestion() {
        ui.root.removeCallbacks(expireSuggestion)
        reviewingSuggestion = false
        suggestionReview.cancel()
    }

    internal fun offerSuggestion(proposal: Suggestion) {
        if (!foreground || !canExecute() || ui.entry.text.isNotEmpty() || attachment != null || sharedText != null) {
            ui.show("Suggestion canceled. Ask again in Tapwing.")
            return
        }
        discardSuggestion()
        reviewingSuggestion = true
        suggestionReview.offer(proposal,android.os.SystemClock.elapsedRealtime())
        ui.root.postDelayed(expireSuggestion,30000)
        ui.show("ChatGPT · ${proposal.position}\n\n${proposal.label}",button = "Run suggestion",approval = true) {
            acceptSuggestion()
        }
        feedback(Feedback.QUESTION,"Review this step within 30 seconds.",
            "${proposal.position}. ${proposal.label}. To continue, say run suggestion.")
        scheduleListen()
    }

    private fun acceptSuggestion() {
        val approved = suggestionReview.confirm(android.os.SystemClock.elapsedRealtime())
        discardSuggestion()
        if (approved == null || !foreground || !hasWindowFocus() || !canExecute() ||
            ui.entry.text.isNotEmpty() || attachment != null || sharedText != null) {
            ui.status()
            ui.show("No current suggestion. Nothing opened.")
            scheduleListen()
            return
        }
        work("Opening…","On this phone") { ticket ->
            val intent = prepareLaunch(approved.command, ticket)
            if (!revision.valid(ticket) || !foreground || !hasWindowFocus()) return@work
            nextSuggestion = approved.next()
            handoffDeadline = android.os.SystemClock.elapsedRealtime() + 30000
            dispatch(intent,emptyList(),"",approved.command.miniTitle())
            if (!handedOff) nextSuggestion = null
        }
    }

    private val calendarPermissions = arrayOf(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR)
    private fun calendarAllowed() = prefs.getBoolean("calendar",false) &&
        calendarPermissions.all { checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }

    private fun lookupEvent(title: String) {
        if (!calendarAllowed()) return requireSetup("Calendar access needed")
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
                point(ui.answer,"Calendar",true)
                feedback(Feedback.VERIFIED,"Found one event","Today, $time")
            }
        }
    }

    private fun moveAllowed(byVoice: Boolean = spoken) = TaskPlan.canMoveEvent(calendarAllowed(),
        !getSystemService(android.app.KeyguardManager::class.java).isKeyguardLocked,
        byVoice,prefs.getBoolean("voiceWrites",false))

    private fun prepareChange(change: DeviceChange, remaining: List<Step> = emptyList(), expected: DeviceChanges.Event? = null, previous: String = "") {
        if (change is DeviceChange.Move && !moveAllowed()) return requireSetup(
            if (spoken && calendarAllowed()) "Type the move or enable voice writes" else "Calendar access needed")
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
            if (change is DeviceChange.Move && !moveAllowed()) return@work requireSetup("Setup required")
            if (!canExecute()) return@work
            ui.feedback(Feedback.ACTING,review.button)
            if (foreground && ui.reveal(ui.answer)) pointer.value.point(ui.answer,review.button,kind = Feedback.ACTING)
            val byVoice = spoken
            val result = withContext(Dispatchers.IO) {
                try { review.apply { moveAllowed(byVoice) } }
                catch (e: CancellationException) { throw e }
                catch (_: Exception) { ChangeResult("Couldn’t verify the change. Check the device before trying again.") }
            }
            if (!revision.valid(id)) return@work
            val summary = listOf(previous, result.message).filter { it.isNotBlank() }.joinToString(" · ")
            if (result.verified && remaining.isNotEmpty()) {
                continueSteps(summary,remaining)
            } else {
                ui.show(summary)
                if (result.verified) {
                    point(ui.answer,"Verified",true)
                    feedback(Feedback.VERIFIED,summary)
                } else {
                    clearPointer()
                    feedback(Feedback.ERROR,summary)
                }
            }
        }
    }

    private fun removeMini(view: MiniLaunch) {
        if (view !== mini) return
        view.cancel()
        mini = null
        ui.windowContent.removeView(view)
        ui.root.visibility = View.VISIBLE
    }

    private suspend fun guideLaunch(command: Command): Command {
        if (prefs.getInt("launchMode",0) != 0 || !android.animation.ValueAnimator.areAnimatorsEnabled() ||
            getSystemService(android.view.accessibility.AccessibilityManager::class.java).isTouchExplorationEnabled) {
            return command
        }
        val stage = suspendCancellableCoroutine<Command> { continuation ->
            val view = MiniLaunch(this,command,::stop,{ result ->
                if (continuation.isActive) continuation.resumeWith(Result.success(result))
            })
            mini = view
            ui.root.visibility = View.INVISIBLE
            ui.windowContent.addView(view,android.widget.FrameLayout.LayoutParams(-1,-1))
            view.play()
        }
        return stage
    }

    private suspend fun prepareLaunch(command: Command, ticket: Long): Intent? = coroutineScope {
        if (command.miniTitle() == null) return@coroutineScope actions.intent(command)
        launching = true
        try {
            // Resolve the launcher while the pointer is moving. Searches need no package scan.
            val resolved = if (command is Command.Open) async(Dispatchers.IO) { actions.intent(command) } else null
            val staged = withTimeout(1600) { guideLaunch(command) }
            val intent = if (resolved == null) actions.intent(staged) else resolved.await()
            if (staged != command || !revision.valid(ticket) || !foreground || !hasWindowFocus() ||
                !canExecute() || !getSystemService(android.os.PowerManager::class.java).isInteractive) {
                return@coroutineScope null
            }
            intent
        } finally {
            if (revision.valid(ticket)) {
                launching = false
                mini?.let(::removeMini)
            }
        }
    }

    private fun launch(command: Command, remaining: List<Step>, previous: String) {
        if (!foreground) {
            feedback(Feedback.QUESTION,"Return to Tapwing and repeat the app command.")
            return
        }
        ui.feedback(Feedback.ACTING,command.label())
        if (command.miniTitle() == null) {
            invalidate()
            dispatch(actions.intent(command),remaining,previous)
            return
        }
        work("Opening…","On this phone") { ticket ->
            val intent = prepareLaunch(command,ticket)
            if (revision.valid(ticket)) dispatch(intent,remaining,previous,command.miniTitle())
        }
    }

    private fun dispatch(intent: Intent?, remaining: List<Step>, previous: String, title: String? = null) {
        ui.status()
        if (intent == null) {
            ui.show("No unique match. Use the exact app name shown on your home screen.")
            return
        }
        try {
            if (!foreground || !canExecute()) return ui.show("Return to Tapwing and try again.")
            clearPointer()
            handedOff = true
            val pin = title != null && this !is SelectionActivity && prefs.getInt("launchMode",0) != 2
            if (pin && compact.value.enter()) {
                ui.miniTitle = title
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            startActivity(intent)
            scheduleListen()
            ui.entry.text.clear()
            ui.showHandoff(previous)
            if (remaining.isNotEmpty()) {
                afterHandoff = remaining
                handoffDeadline = android.os.SystemClock.elapsedRealtime() + 30_000
            }
        } catch (_: android.content.ActivityNotFoundException) {
            handedOff = false
            ui.miniTitle = "Can’t open"
            clearPointer()
            ui.show("No installed app can handle that action.")
            scheduleListen()
        } catch (_: SecurityException) {
            handedOff = false
            ui.miniTitle = "Can’t open"
            clearPointer()
            ui.show("Android blocked that action.")
            scheduleListen()
        }
    }

    private fun guideControl(request: String): Boolean {
        val (target,hint) = when (request.trimEnd('?', '.').lowercase()) {
            "where is phone control" -> ui.phone to if (BuildConfig.SCREEN_CONTROL) "Set up or exclude apps here" else "See what Float supports"
            "where is hands free", "where is hands-free" -> ui.floating to "Set up voice here"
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
                "Try “open Camera”, “volume 30%” or “timer five minutes”."
            else -> null
        }
    }

    private fun onboard() {
        if (this is SelectionActivity || automatic || setup || paused || session.state.stopped ||
            sharedText != null || attachment != null || setupDialog?.isShowing == true) return
        if (prefs.getBoolean("enabled",false)) {
            paused = true
            ui.voiceMode(true, true)
        }
    }

    private fun askHandsFree() {
        if (!foreground || setupDialog?.isShowing == true) return
        endTalk()
        invalidate()
        setupDialog = ui.offerHandsFree({
            setupDialog = ui.offerBackgroundListening({
                prefs.edit().remove(VoiceBubble.ENABLED).apply()
                configureAccess(true,true)
            }, { configureAccess(true,false) })
        }, {
            prefs.edit().putBoolean("enabled",false).putBoolean("cross",false).apply()
            paused = false
            ui.voiceMode(false)
            ui.status()
            configureAccess(false,false)
        })
    }

    internal fun configureAccess(withVoice: Boolean, background: Boolean, startVoice: Boolean = withVoice, offline: Boolean = false) {
        if (microphoneLease || startingLease) pauseHandsFree()
        val choices = booleanArrayOf(prefs.getBoolean("calendar",false),
            BuildConfig.SCREEN_CONTROL && prefs.getBoolean("calculator",false),prefs.getBoolean("cloud",false),prefs.getBoolean("voiceWrites",false))
        val labels = arrayOf(
                "Calendar: read local events and move exact matches by typing. Android grants access to all calendars.",
                "Calculator: read and click system Calculator controls for arithmetic. Enable Tapwing Calculator in Accessibility.",
                if (BuildConfig.SCREEN_CONTROL) "ChatGPT: send questions and recent context to OpenAI. Connected arithmetic sends only the request."
                else "ChatGPT: send questions and recent context to OpenAI. Simple arithmetic stays local.",
                "Voice Calendar writes (requires Calendar): anyone nearby can move events immediately. Android does not verify the speaker."
        )
        // Project only supported settings into the dialog while preserving preference indices.
        val visible = labels.indices.filter { (!offline || it < 2) && (it != 1 || BuildConfig.SCREEN_CONTROL) }
        val names = visible.map { labels[it] }.toTypedArray()
        val checkedItems = BooleanArray(visible.size) { choices[visible[it]] }
        val title = if (offline) "Offline setup" else "Optional access"
        val dialog = AlertDialog.Builder(this).setTitle("$title • Tab to Continue")
            .setMultiChoiceItems(names, checkedItems) { _, index, checked ->
                choices[visible[index]] = checked
            }
            .setNegativeButton("Cancel",null)
            .setPositiveButton("Continue") { _,_ ->
                ui.offerOffline = false
                if (offline) {
                    choices[2] = false
                    choices[3] = false
                    selected = null
                    ui.account("On device", null)
                }
                prefs.edit().putBoolean("enabled",withVoice).putBoolean("cross",background)
                    .putBoolean("calendar",choices[0]).putBoolean("calculator",choices[1])
                    .putBoolean("cloud",choices[2]).putBoolean("voiceWrites",choices[0] && choices[3]).apply()
                invalidate()
                cloudConsent = choices[2]
                if (!cloudConsent) {
                    memory.clear()
                    prefs.edit().remove("modelId").remove("modelLabel").apply()
                }
                if (BuildConfig.SCREEN_CONTROL && choices[1] && CalculatorAccess.connected == null) {
                    if (withVoice) {
                        paused = true
                        prefs.edit().putBoolean("paused", true).apply()
                        ui.voiceMode(true, true)
                    }
                    ui.show("Enable Tapwing Calculator, then return and resume.")
                    runCatching { startActivity(Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
                        .onFailure { ui.show("Open Android Accessibility settings and enable Tapwing Calculator.") }
                } else resumeVoice(startVoice && !session.state.muted)
            }.show()
        setupDialog = dialog
        val next = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
        dialog.listView.setOnKeyListener { _, key, event ->
            key == KeyEvent.KEYCODE_TAB && event.hasNoModifiers() &&
                event.action == KeyEvent.ACTION_DOWN && next.requestFocus()
        }
    }

    internal fun resumeVoice(startVoice: Boolean = true) {
        if (setup || startingLease || microphoneLease || automatic) return
        if (startVoice && (!foreground || getSystemService(android.app.KeyguardManager::class.java).isKeyguardLocked ||
                !getSystemService(android.os.PowerManager::class.java).isInteractive)) return pauseHandsFree()
        voiceRequested = startVoice && prefs.getBoolean("enabled",false)
        if (voiceRequested && session.state.muted) return toast("Unmute to resume.")
        if (voiceRequested) ui.clearSpeechSetup()
        session.begin()
        dismissEditor()
        paused = false
        setup = true
        crossApp = voiceRequested && prefs.getBoolean("cross",false)
        calendarRequired = prefs.getBoolean("calendar",false)
        cloudConsent = prefs.getBoolean("cloud",false)
        advanceSetup()
    }

    private fun missingAccess() = buildList {
        if (voiceRequested) add(Manifest.permission.RECORD_AUDIO)
        if (calendarRequired) addAll(calendarPermissions)
        if (crossApp && Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
    }.filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }

    private fun grantsReady() = missingAccess().isEmpty() &&
        (!crossApp || ListeningService.available(this))

    private fun accessReady() = grantsReady() && (!crossApp || microphoneLease)

    internal open fun hasLocalSpeech() = Build.VERSION.SDK_INT >= 31 &&
        android.speech.SpeechRecognizer.isOnDeviceRecognitionAvailable(this)

    internal open fun handsFreeInput(): StartupSpeech = Voice(applicationContext)

    private fun advanceSetup() {
        if (!setup || !foreground || permissionRequest != null || startingLease) return
        if (voiceRequested && !hasLocalSpeech()) {
            return languageSetup(retryContinuous = true, unavailable = true)
        }
        val missing = missingAccess()
        if (missing.isNotEmpty()) {
            permissionRequest = SETUP
            requestPermissions(missing.toTypedArray(),SETUP)
            return
        }
        if (crossApp && !microphoneLease) {
            if (!ListeningService.available(this)) return requireSetup("Enable notifications for Stop")
            startingLease = true
            val id = ++leaseGeneration
            val callback = object : android.os.ResultReceiver(android.os.Handler(mainLooper)) {
                override fun onReceiveResult(resultCode: Int, data: Bundle?) {
                    if (leaseGeneration != id) return
                    startingLease = false
                    if (resultCode == ListeningService.STARTED) {
                        @Suppress("DEPRECATION")
                        readiness = data?.getParcelable(ListeningService.CALLBACK)
                        microphoneLease = true
                        advanceSetup()
                    } else if (resultCode == ListeningService.PAUSED) pauseHandsFree()
                    else stop()
                }
            }
            ui.root.postDelayed(setupTimeout,10000)
            try {
                startForegroundService(Intent(this,ListeningService::class.java)
                    .putExtra(ListeningService.CALLBACK,callback))
            } catch (_: RuntimeException) {
                requireSetup("Background listening unavailable")
            }
            return
        }
        if (!accessReady()) return requireSetup("Setup required")
        ui.root.removeCallbacks(setupTimeout)
        paused = !voiceRequested && prefs.getBoolean("enabled",false)
        prefs.edit().putBoolean("paused",paused).apply()
        setup = false
        if (!voiceRequested) {
            ui.voiceMode(active = paused,paused = paused)
            if (paused) ui.status("Paused") else ui.feedback(Feedback.GUIDE,"Ready — what should I do?")
            return
        }
        automatic = true
        silenceCount = 0
        readyMessage = true
        ui.voiceMode(true)
        if (crossApp) {
            val service = ListeningService.active ?: return stop()
            val model = selected.takeIf { cloudConsent }
            val id = leaseGeneration
            val floating = prefs.getBoolean(VoiceBubble.ENABLED,false)
            var firstReady = floating
            service.begin(HandsFree(applicationContext, chat, model, { message ->
                if (leaseGeneration == id) {
                    val previous = bubblePaused
                    bubblePaused = floating && message == "Paused"
                    if (previous != bubblePaused) ui.voiceMode(true,bubblePaused)
                    readiness?.send(when {
                        bubblePaused -> ListeningService.SUSPENDED
                        message == "Listening" -> ListeningService.READY
                        else -> ListeningService.WAITING
                    }, null)
                    ui.status(message, "Say Stop or Pause", !bubblePaused)
                    if (firstReady && message == "Listening") {
                        firstReady = false
                        ui.root.post {
                            if (leaseGeneration == id && !bubblePaused && foreground && service.floatingActive) {
                                moveTaskToBack(true)
                            }
                        }
                    }
                }
            }, { pause, message ->
                if (leaseGeneration == id) {
                    if (message == Voice.LANGUAGE || message == Voice.UNAVAILABLE) {
                        return@HandsFree languageSetup(true, message == Voice.UNAVAILABLE)
                    }
                    if (!pause && (message == HandsFree.SPEECH_TIMEOUT || message == HandsFree.READBACK_TIMEOUT)) {
                        return@HandsFree finishSession(message)
                    }
                    val showMessage = !pause || recoveryHint == null
                    if (pause) pauseHandsFree() else stop()
                    if (showMessage) {
                        ui.show(message)
                        if (pause) ui.feedback(Feedback.GUIDE, message)
                    }
                }
            }, input = handsFreeInput(), validate = { item, request ->
                usageHold?.let { throw it }
                if (android.os.SystemClock.elapsedRealtime() < retryAfter) {
                    throw ConnectionIssue("Please wait a few seconds before asking again.")
                }
                chat.ask(item, request, null, null, null, calculator = true) {}
            }, recover = { issue ->
                if (leaseGeneration == id) {
                    voiceRecovery(issue)
                }
            }, floating = floating, foregroundLaunch = launch@{ command, valid ->
                // This recognizer can outlive focus. Never open an app from the background.
                fun allowed() = leaseGeneration == id && foreground && hasWindowFocus() &&
                    canExecute() && !ui.entry.hasFocus() && ui.entry.text.isEmpty() && valid()
                if (!allowed() || busy() || reviewingSuggestion || awaitingReview) return@launch false
                val ticket = revision.next()
                val intent = withTimeoutOrNull(3500) { prepareLaunch(command,ticket) }
                if (intent == null || !allowed() || !revision.valid(ticket)) return@launch false
                dispatch(intent,emptyList(),"",command.miniTitle())
                handedOff
            }))
        } else scheduleListen()
    }

    private fun backgroundAllowed() = automatic && !paused && crossApp && microphoneLease &&
        ListeningService.available(this)

    internal fun requireSetup(reason: String) {
        pauseHandsFree()
        ui.voiceMode(prefs.getBoolean("enabled", false), true)
        ui.feedback(Feedback.ERROR,reason)
        if (foreground) ui.show(reason,button = "Setup") {
            if (prefs.getBoolean("enabled",false)) askHandsFree() else configureAccess(false,false)
        }
    }

    private fun languageSetup(retryContinuous: Boolean, unavailable: Boolean) {
        if (retryContinuous) pauseHandsFree() else invalidate()
        val hint = if (unavailable) Voice.UNAVAILABLE else Voice.LANGUAGE
        ui.feedback(Feedback.ERROR, hint)
        ui.show(hint, button = "Speech setup") {
            val steps = if (Build.VERSION.SDK_INT < 31) {
                "On-device recognition needs Android 12 or later. Check System update in Settings or use a supported phone."
            } else {
                "In Android Settings, open Voice input and enable an on-device speech service. " +
                    "Under Offline speech recognition, install ${Voice.language(this).displayName} if available. " +
                    "Return to Tapwing and choose Retry. Tapwing won’t download anything."
            }
            setupDialog = AlertDialog.Builder(this).setTitle("Offline speech")
                .setMessage(steps)
                .setNegativeButton("Cancel",null)
                .setNeutralButton("Settings") { _,_ ->
                    val settings = android.provider.Settings.ACTION_SETTINGS
                    val action = if (Build.VERSION.SDK_INT >= 31) android.provider.Settings.ACTION_VOICE_INPUT_SETTINGS else settings
                    runCatching { startActivity(Intent(action)) }.recoverCatching { startActivity(Intent(settings)) }
                        .onFailure { toast("Open Android Settings on this device.") }
                }
                .setPositiveButton("Retry") { _,_ ->
                    retrySpeech(retryContinuous)
                }.show()
        }
    }

    internal fun retrySpeech(continuous: Boolean) {
        if (setup || startingLease || microphoneLease || automatic || listening || permissionRequest != null) return
        if (continuous) resumeVoice() else {
            ui.clearSpeechSetup()
            microphone()
        }
    }

    private var recoveryHint: String? = null

    internal fun voiceRecovery(issue: ConnectionIssue) {
        recoveryHint = issue.hint
        recoverConnection(issue)
    }

    internal fun pauseHandsFree(keepVolumeQuestion: Boolean = false) {
        cancelPendingMic()
        val hint = recoveryHint
        val pending = if (keepVolumeQuestion) volumeQuestion else null
        endTalk()
        invalidate()
        volumeQuestion = pending
        paused = true
        prefs.edit().putBoolean("paused",true).apply()
        ui.status("Paused","Resume when ready")
        ui.voiceMode(true,true)
        if (hint != null) ui.feedback(Feedback.ERROR, hint)
    }

    private fun endTalk() {
        bubblePaused = false
        recoveryHint = null
        automatic = false
        setup = false
        ui.root.removeCallbacks(setupTimeout)
        interruptAudio()
        ++leaseGeneration
        readiness = null
        if (microphoneLease) ListeningService.stopActive()
        if (startingLease) {
            val pendingService = Intent(this,ListeningService::class.java)
            stopService(pendingService)
        }
        microphoneLease = false
        startingLease = false
        ui.voiceMode(paused, paused)
    }

    private fun cancelDictationTimeout() {
        dictationTimeout?.let { ui.root.removeCallbacks(it) }
        dictationTimeout = null
    }

    private fun interruptAudio() {
        cancelDictationTimeout()
        speechProbe?.cancel()
        ui.root.removeCallbacks(listenAgain)
        if (listening) readiness?.send(ListeningService.WAITING,null)
        listening = false
        speaking = false
        voiceIfReady()?.stop()
        ui.directListening = false
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus && launching) {
            invalidate()
            ui.status()
        }
        if (!automatic) return
        if (hasFocus || backgroundAllowed()) scheduleListen()
        else if (!backgroundAllowed()) interruptAudio()
    }

    private fun scheduleListen(delay: Long = 350) {
        if (!automatic || paused || crossApp) return
        ui.root.removeCallbacks(listenAgain)
        ui.root.postDelayed(listenAgain,delay)
    }

    internal open fun directInput(): DirectTurn = voice.directTurn()

    private fun microphone() {
        if (speechProbe?.isActive == true || permissionRequest != null) return
        if (session.state.muted) return toast("Unmute to use voice.")
        session.begin()
        if (!hasLocalSpeech()) return languageSetup(retryContinuous = false, unavailable = true)
        val probe = tasks.launch(start = CoroutineStart.LAZY) {
            directInput().use { turn ->
                ui.checkingSpeech = true
                var timedOut = false
                val installed = try {
                    withTimeout(3000) { turn.languageInstalled() }
                } catch (_: TimeoutCancellationException) {
                    timedOut = true
                    null
                } catch (e: CancellationException) {
                    throw e
                } catch (_: RuntimeException) {
                    null
                } finally {
                    if (speechProbe === coroutineContext.job) ui.checkingSpeech = false
                }
                ensureActive()
                if (!foreground || !canExecute() || !session.canListen || setup || startingLease || microphoneLease ||
                    permissionRequest != null || !getSystemService(android.os.PowerManager::class.java).isInteractive) return@use
                if (installed == null) {
                    val hint = if (timedOut) "Speech check timed out. Choose Retry speech."
                        else "Couldn’t check offline speech. Choose Retry speech."
                    ui.feedback(Feedback.ERROR, hint)
                    ui.show(hint, button = "Retry speech") { retrySpeech(false) }
                    return@use
                }
                if (!installed) return@use languageSetup(false, unavailable = false)
                ui.clearSpeechSetup()
                val granted = hasMicPermission()
                ensureActive()
                speechProbe = null
                if (!granted) {
                    permissionRequest = MIC
                    askForMic(MIC)
                } else dictate(turn)
            }
        }
        speechProbe = probe
        probe.start()
    }

    internal fun dictate(input: Speech) {
        if ((!foreground && !backgroundAllowed()) || !session.canListen) return
        if (!automatic && !reviewingSuggestion) {
            val question = volumeQuestion
            val event = lastEvent
            invalidate()
            lastEvent = event
            volumeQuestion = question
        }
        listening = true
        ui.directListening = !automatic
        readiness?.send(ListeningService.STARTING,null)
        val ticket = revision.next()
        fun current() = listening && (foreground || backgroundAllowed()) && revision.valid(ticket)
        var started = false
        val timeout = Runnable {
            if (!current()) return@Runnable
            dictationTimeout = null
            listening = false
            input.stop()
            ui.directListening = false
            if (automatic) {
                if (!accessReady()) return@Runnable requireSetup("Setup required")
                pauseHandsFree(keepVolumeQuestion = true)
            } else if (started && volumeQuestion == null) {
                return@Runnable finishSession(HandsFree.SPEECH_TIMEOUT)
            }
            ui.status()
            if (volumeQuestion != null) ui.feedback(Feedback.QUESTION,"Voice timed out. What percentage?")
            else ui.feedback(Feedback.ERROR,"Voice timed out. Type or retry.")
        }
        cancelDictationTimeout()
        dictationTimeout = timeout
        fun ready() {
            if (started || !current()) return
            started = true
            ui.root.removeCallbacks(timeout)
            ui.root.postDelayed(timeout, 30000)
            if (automatic && !accessReady()) return requireSetup("Setup required")
            readiness?.send(ListeningService.READY,null)
            if (volumeQuestion != null) ui.feedback(Feedback.QUESTION,"What percentage?")
            else ui.feedback(Feedback.LISTENING,if (readyMessage) "Ready — what should I do?" else "Listening…")
            readyMessage = false
        }
        if (input is StartupSpeech) {
            ui.status("Starting voice…","",true)
            ui.root.postDelayed(timeout, 8000)
            input.onReady = ::ready
        } else ready()
        if (!current()) return
        input.listen({}, { final ->
            if (current()) {
                cancelDictationTimeout()
                listening = false
                ui.directListening = false
                readiness?.send(ListeningService.WAITING,null)
                ui.status()
                if (automatic && !accessReady()) {
                    requireSetup("Setup required")
                } else if (final.length > 2000 || final.isBlank()) {
                    ui.show("That was too long. Try a shorter request. Nothing was submitted.")
                    scheduleListen()
                } else {
                    submit(final,true)
                }
            }
        }, { message ->
            if (current()) {
                cancelDictationTimeout()
                listening = false
                ui.directListening = false
                readiness?.send(ListeningService.WAITING,null)
                if (automatic && message == Voice.SILENCE && ++silenceCount <= 12) {
                    ui.status("Hands-free","Waiting for speech",true)
                    scheduleListen(minOf(3000L,silenceCount * 400L))
                } else if (message == Voice.LANGUAGE || message == Voice.UNAVAILABLE) {
                    languageSetup(automatic, message == Voice.UNAVAILABLE)
                } else if (message == Voice.PERMISSION) {
                    requireSetup(message)
                } else {
                    if (automatic) pauseHandsFree()
                    ui.show(message)
                    ui.feedback(Feedback.ERROR,message)
                }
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

    internal open fun hasMicPermission() =
        checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    internal open fun askForMic(code: Int) {
        requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), code)
    }

    override fun onRequestPermissionsResult(code: Int, permissions: Array<out String>, grants: IntArray) {
        super.onRequestPermissionsResult(code,permissions,grants)
        if (code != permissionRequest) return
        permissionRequest = null
        if (code == SETUP) {
            if (!setup) return
            if (grants.isEmpty() || grants.any { it != PackageManager.PERMISSION_GRANTED }) {
                requireSetup("Access denied. Change setup or type.")
            } else advanceSetup()
            return
        }
        if (grants.firstOrNull() != PackageManager.PERMISSION_GRANTED) {
            ui.show("You can still type commands.")
        } else when (code) {
            MIC -> if (session.canListen) {
                if (foreground) microphone() else pendingMic = true
            }
        }
    }
}
