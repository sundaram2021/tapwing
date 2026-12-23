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
import io.github.sundaram2021.tapwing.auth.Vault
import io.github.sundaram2021.tapwing.capture.Frames
import io.github.sundaram2021.tapwing.capture.ScreenService
import io.github.sundaram2021.tapwing.cloud.*
import io.github.sundaram2021.tapwing.core.*
import kotlinx.coroutines.*
import java.io.IOException

class MainActivity : Activity() {
    private lateinit var ui: Home
    private lateinit var voice: Voice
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

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        if (Build.VERSION.SDK_INT >= 30) window.setDecorFitsSystemWindows(false)
        else {
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility = android.view.View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
                android.view.View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or android.view.View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
        }
        window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        ui = Home(this)
        setContentView(ui.root)
        voice = Voice(this)
        ui.providers.setOnClickListener { providers() }
        ui.options.setOnClickListener { options() }
        ui.model.setOnClickListener { pickModel() }
        ui.screen.setOnClickListener { if (ScreenService.active.value) previewFrame() else capture() }
        ui.photo.setOnClickListener {
            startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).setType("image/*")
                .addCategory(Intent.CATEGORY_OPENABLE), IMAGE)
        }
        ui.extra.setOnClickListener { sharedText?.let { info("Shared text",it) } }
        ui.preview.setOnClickListener { attachment?.let { image ->
            AlertDialog.Builder(this).setView(ScreenPreview(this).apply {
                setImageBitmap(image)
                marker = ui.preview.marker
                adjustViewBounds = true
            }).setPositiveButton("Close",null).show()
        } }
        ui.mic.setOnClickListener { if (busy()) stop() else microphone() }
        ui.send.setOnClickListener { if (busy()) stop() else submit(ui.entry.text.toString()) }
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
                if (!awaitingReview && !answering) return
                invalidate()
                ui.status()
                ui.show("Request changed. Tap Send to review the new request.")
            }
        })
        ui.clear.setOnClickListener { clear() }
        ui.read.setOnClickListener { voice.read(ui.response.text.toString()) { toast("No offline voice is available.") } }
        ui.example = { submit(it) }

        receive(intent)
        if (ScreenService.active.value) observeCapture()
    }

    private fun observeCapture() {
        if (captureObserver != null) return
        captureObserver = tasks.launch {
            ScreenService.active.collect { active ->
                ui.screen.text = if (active) "Review frame" else "Share screen"
                if (active) {
                    wasCapturing = true
                    ui.status("Sharing locally", "Switch apps, then use the notification", true)
                } else if (wasCapturing) {
                    wasCapturing = false
                    if (!busy()) ui.status()
                }
            }
        }
    }

    private fun providers() {
        val items = arrayOf("On device  •  Works offline", "Continue with ChatGPT", "Claude  •  Open official app", "Gemini  •  Open official app")
        AlertDialog.Builder(this).setTitle("Choose a provider").setItems(items) { _, i ->
            when (i) {
                0 -> { clear(); selected = null; cloudConsent = false; ui.account("On device",null) }
                1 -> connect()
                2 -> external("Claude","com.anthropic.claude","https://claude.ai/")
                3 -> external("Gemini","com.google.android.apps.bard","https://gemini.google.com/")
            }
        }.setNegativeButton("Cancel",null).show()
    }

    private fun external(name: String, pkg: String, website: String) {
        val prompt = ui.entry.text.toString().trim()
        val share = Intent(Intent.ACTION_SEND).setPackage(pkg).setType("text/plain")
            .putExtra(Intent.EXTRA_TEXT, prompt)
        val canShare = prompt.isNotEmpty() && share.resolveActivity(packageManager) != null
        fun open(intent: Intent) {
            invalidate()
            if (ScreenService.active.value) ScreenService.stop(this)
            ui.status()
            try { startActivity(intent) } catch (_: android.content.ActivityNotFoundException) {
                toast("No compatible browser or app installed.")
            } catch (_: SecurityException) {
                toast("Android blocked this handoff.")
            }
        }
        val details = "Sign in and choose a model in $name. Tapwing has no access to this subscription. " +
            "Open sends nothing." + if (canShare) "\n\nShare text sends only this question to the installed app:\n\n$prompt" else ""
        val dialog = AlertDialog.Builder(this).setTitle("Continue in $name").setMessage(details)
            .setNegativeButton("Cancel",null).setPositiveButton("Open") { _,_ ->
                open(packageManager.getLaunchIntentForPackage(pkg) ?: Intent(Intent.ACTION_VIEW, Uri.parse(website)))
            }
        if (canShare) dialog.setNeutralButton("Share text") { _,_ ->
            if (ui.entry.text.toString().trim() == prompt) open(share)
        }
        dialog.show()
    }

    private fun connect() {
        if (models.isNotEmpty()) return pickModel()
        confirm("Continue with ChatGPT","Eligible accounts can authorize plan usage separately from sign-in. Tapwing saves the connection encrypted on this phone. No Tapwing server or history. You can remove this connection in Settings.", "Continue") {
            signIn(false)
        }
    }

    private fun signIn(force: Boolean) {
        if (ScreenService.active.value) ScreenService.stop(this)
        work("Connecting…","Return here after signing in") { ticket ->
            try {
                if (force || !withContext(Dispatchers.IO) { vault.read().has("access") }) {
                    login.connect { url -> startActivity(Intent(Intent.ACTION_VIEW,Uri.parse(url)).addCategory(Intent.CATEGORY_BROWSABLE)) }
                }
                val catalog = withContext(Dispatchers.IO) { chat.models() }
                if (revision.valid(ticket)) {
                    models = catalog
                    selectModel(catalog.first())
                    ui.show("ChatGPT connected. Choose a model above, then ask a question.")
                }
            } catch (e: ConnectionIssue) {
                if (revision.valid(ticket)) ui.show(e.hint,button = "Sign in again") { signIn(true) }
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
        selected = item
        cloudConsent = false
        ui.account("ChatGPT", "${item.name}  ▾")
    }

    private fun options() {
        AlertDialog.Builder(this).setTitle("Tapwing").setItems(arrayOf(
            "Commands and examples", "Privacy and data", "Forget ChatGPT connection", "Clear current task"
        )) { _, i ->
            when (i) {
                0 -> info("Try a command", "Open Camera\nOpen Calculator\nWi-Fi settings\nOpen Bluetooth\nTimer 5 minutes\nAlarm 7:30 am\nMaps coffee nearby\nSearch for sunset times\nCalendar Lunch with Sam\nDial 5551234\nText 5551234 See you soon\n\nVoice uses the offline language installed on your phone. Commands are in English. For other questions, choose ChatGPT.")
                1 -> info("Your data", "Tapwing has no account server, analytics or saved task history. Offline voice uses your device. Screen sharing keeps the latest frame in memory until you stop or review it. Clear removes the reviewed item.\n\nChatGPT requests go to OpenAI. External apps and your keyboard have their own privacy rules. Forgetting a connection clears local credentials. Revoke provider access separately in ChatGPT settings.")
                2 -> confirm("Forget ChatGPT?", "Remove this phone’s encrypted sign-in details and return to local commands. To revoke access, also disconnect in ChatGPT settings.", "Forget") {
                    clear()
                    cloudConsent = false
                    selected = null
                    models = emptyList()
                    ui.account("On device",null)
                    work("Removing…","Clearing local connection") {
                        withContext(Dispatchers.IO) { vault.forget() }
                        toast("Connection removed")
                    }
                }
                else -> clear()
            }
        }.show()
    }

    private fun toast(message: String) = Toast.makeText(this,message,Toast.LENGTH_SHORT).show()
    private fun info(title: String, message: String) {
        AlertDialog.Builder(this).setTitle(title).setMessage(message).setPositiveButton("OK",null).show()
    }
    private fun confirm(title: String, message: String, yes: String, go: () -> Unit) {
        AlertDialog.Builder(this).setTitle(title).setMessage(message)
            .setNegativeButton("Cancel",null).setPositiveButton(yes) { _,_ -> go() }.show()
    }

    override fun onStop() {
        super.onStop()
        voice.stop()
        if (listening) {
            listening = false
            ui.status()
        }
    }

    override fun onDestroy() {
        if (scope.isInitialized()) tasks.cancel()
        voice.close()
        if (isFinishing && ScreenService.active.value) ScreenService.stop(this)
        super.onDestroy()
    }

    companion object {
        private const val MIC = 21
        private const val NOTIFY = 22
        private const val CAPTURE = 23
        private const val IMAGE = 24
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        receive(intent)
    }

    @Suppress("DEPRECATION")
    private fun receive(incoming: Intent) {
        when (incoming.action) {
            ScreenService.PREVIEW -> if (ScreenService.active.value) previewFrame()
            Intent.ACTION_SEND -> {
                clear()
                if (incoming.type?.startsWith("image/") == true) {
                    incoming.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)?.let(::loadImage)
                } else {
                    sharedText = incoming.getCharSequenceExtra(Intent.EXTRA_TEXT)?.take(4000)?.toString()
                    if (sharedText != null) review()
                }
            }
        }
        // An external share is always passive material, never an instruction.
        setIntent(Intent(this, MainActivity::class.java))
    }

    private fun busy() = task?.isActive == true || listening || ScreenService.active.value
    private fun invalidate() {
        revision.next()
        if (awaitingReview) ui.show("Previous action canceled.")
        awaitingReview = false
        answering = false
        task?.cancel()
        task = null
        listening = false
        voice.stop()
    }
    private fun stop() {
        invalidate()
        ScreenService.stop(this)
        ui.status()
        ui.show("Stopped. No further commands will run.")
    }
    private fun clear() {
        invalidate()
        if (ScreenService.active.value) ScreenService.stop(this)
        attachment = null
        sharedText = null
        ui.reset()
    }

    /** Serializes UI ownership, while allowing a local request to cancel pending network I/O. */
    private fun work(label: String, hint: String, block: suspend (Long) -> Unit) {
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
            } catch (e: Exception) {
                if (revision.valid(id)) ui.show(when (e) {
                    is ConnectionIssue -> e.hint
                    is IOException -> "Couldn’t finish the connection. Local commands still work."
                    is SecurityException -> "Permission unavailable. Check app permissions and try again."
                    else -> "Couldn’t complete that request. Check the selected content or reconnect."
                })
            } finally {
                if (revision.valid(id)) {
                    answering = false
                    ui.status()
                }
            }
        }
    }

    private fun submit(raw: String) {
        val request = raw.trim()
        if (request.isBlank()) return toast("Type a command or tap the microphone.")
        if (request.equals("stop",true)) return stop()
        getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(ui.entry.windowToken,0)
        if (ScreenService.active.value) previewFrame()
        invalidate()
        ui.status()
        val local = Commands.parse(request)
        if (local != null) {
            if (local is Command.Open || local is Command.Settings) launch(local)
            else propose(local,revision.next())
            return
        }
        val model = selected
        if (model == null) {
            ui.show("That needs a model. Choose a provider, or try “open Camera”, “timer 5 minutes” or “Wi-Fi settings”.",
                button = "Choose provider") { providers() }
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
                else -> "Your questions during this app session"
            }
            confirm("Send to ChatGPT?", "$detail will go directly to OpenAI using ${model.name}. This uses your plan or credits you’ve enabled. Provider data controls apply. Tapwing has no server. Check for private details before sending.", "Send") {
                if (selected == model && attachment === frame && sharedText == shared) {
                    cloudConsent = true
                    answer(model,request,frame,shared)
                }
            }
        } else answer(model,request,null,null)
    }

    private fun answer(model: Model, request: String, image: Bitmap?, shared: String?) {
        ui.show("Waiting for ${model.name}…")
        work("Thinking…","Tap Stop to interrupt") { ticket ->
            answering = true
            val encoded = withContext(Dispatchers.Default) { image?.let { Frames.encode(it, Frames.budget(this@MainActivity)) } }
            val result = withContext(Dispatchers.IO) {
                chat.ask(model,request,encoded,shared) { delta ->
                    tasks.launch { if (revision.valid(ticket) && task?.isActive == true) ui.show(delta) }
                }
            }
            if (!revision.valid(ticket)) return@work
            val suggested = Proposals.parse(result)
            val guide = if (image != null) Guide.parse(result) else null
            when {
                suggested != null -> propose(suggested,ticket)
                guide != null -> {
                    ui.show(guide.instruction,true)
                    ui.preview.marker = guide
                }
                else -> ui.show(result,true)
            }
        }
    }

    private fun propose(command: Command, id: Long) {
        awaitingReview = true
        ui.show(command.label(),button = "Review in Android") {
            if (revision.consume(id)) {
                awaitingReview = false
                launch(command)
            }
        }
    }

    private fun launch(command: Command) {
        work("Opening…","On this phone") { ticket ->
            val intent = withContext(Dispatchers.Default) { actions.intent(command) }
            if (!revision.valid(ticket)) return@work
            if (intent == null) {
                ui.show("No unique match. Use the exact app name shown on your home screen.")
                return@work
            }
            try {
                startActivity(intent)
                ui.show("Opened in Android. Check the destination app to confirm any changes.")
                ui.entry.text.clear()
            } catch (_: android.content.ActivityNotFoundException) {
                ui.show("No installed app can handle that action.")
            }
        }
    }

    private fun microphone() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), MIC)
            return
        }
        invalidate()
        listening = true
        ui.status("Listening…","Tap Stop to cancel", true)
        voice.listen({ ui.entry.setText(it) }, { final ->
            listening = false
            ui.status()
            ui.entry.setText(final)
            submit(final)
        }, { message -> listening = false; ui.status(); ui.show(message) })
    }

    private fun review() {
        ui.attachment(attachment,sharedText)
        ui.show(if (sharedText != null) "Tap the text to inspect it. Ask a question or tap Clear."
            else "Tap the image to inspect it. Ask where to tap or choose Clear.")
    }
    private fun loadImage(uri: Uri) {
        clear()
        work("Preparing…","Resizing on device") {
            attachment = withContext(Dispatchers.IO) { Frames.read(this@MainActivity,uri) }
            review()
        }
    }

    private fun capture() {
        confirm("Share a screen locally?", "Tapwing keeps one frame in memory for up to a minute while sharing. Choose one app when possible. Use the notification to review the last frame or stop. Nothing goes to a model without your approval.", "Choose screen") {
            if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS),NOTIFY)
            } else beginCapture()
        }
    }
    private fun beginCapture() {
        pendingCapture = true
        startActivityForResult(getSystemService(MediaProjectionManager::class.java).createScreenCaptureIntent(), CAPTURE)
    }

    private fun previewFrame() {
        val image = ScreenService.take(this)
        invalidate()
        ui.status()
        if (image == null) {
            ui.show("No frame was available. Try sharing an app again.")
            return
        }
        attachment = image
        sharedText = null
        review()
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
                startForegroundService(Intent(this,ScreenService::class.java).putExtra("grant",data))
            }
        } else if (code == IMAGE && result == RESULT_OK) data?.data?.let(::loadImage)
    }

    override fun onRequestPermissionsResult(code: Int, permissions: Array<out String>, grants: IntArray) {
        super.onRequestPermissionsResult(code,permissions,grants)
        if (grants.firstOrNull() != PackageManager.PERMISSION_GRANTED) {
            ui.show(if (code == NOTIFY) "Notifications are needed for the Stop control. You can select an image instead." else "You can still type commands.")
        } else if (code == MIC) microphone() else if (code == NOTIFY) beginCapture()
    }
}
