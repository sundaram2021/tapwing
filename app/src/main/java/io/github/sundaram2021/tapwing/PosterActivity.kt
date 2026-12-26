package io.github.sundaram2021.tapwing

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.text.Editable
import android.text.InputFilter
import android.text.TextWatcher
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import io.github.sundaram2021.tapwing.core.Poster
import io.github.sundaram2021.tapwing.core.PosterAction
import io.github.sundaram2021.tapwing.core.TaskPlan
import kotlinx.coroutines.*
import java.time.ZoneId

class PosterActivity : Activity() {
    private lateinit var ui: PosterPanel
    private lateinit var pointer: ActionPointer
    private val scope = CoroutineScope(Dispatchers.Main.immediate + SupervisorJob())
    private val voice = Voice(this)
    private var preview: Job? = null
    private var transfer: Job? = null
    private var pendingSave: Poster? = null
    private var photo: Bitmap? = null
    private var photoUri: android.net.Uri? = null
    private var listening = false
    private var active = false
    private var shareGeneration = 0
    private var draft = Poster("")
    private var previous: Poster? = null

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        ui = PosterPanel(this)
        setContentView(ui.root)
        pointer = ActionPointer(ui.root)
        @Suppress("DEPRECATION")
        draft = state?.getSerializable("poster") as? Poster ?: Poster.fromSelection(
            intent.getStringExtra("selection").orEmpty(),intent.getStringExtra("subject").orEmpty())
        @Suppress("DEPRECATION")
        pendingSave = state?.getSerializable("pendingSave") as? Poster
        ui.reply.setText(state?.getString("reply"))
        intent.removeExtra("selection")
        intent.removeExtra("subject")
        with(ui) {
            title.setText(draft.title)
            details.setText(draft.details)
            location.setText(draft.location)
            listOf(title to 60, details to 32, location to 80, command to 240, reply to 1000).forEach { (field, limit) ->
                field.filters = field.filters + InputFilter.LengthFilter(limit)
                field.isSaveEnabled = false
                field.setOnClickListener { silence() }
                if (field !== command && field !== reply) field.addTextChangedListener(object : TextWatcher {
                    override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                    override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                    override fun afterTextChanged(s: Editable?) {
                        pointer.clear()
                        draft = draft.copy(title = title.clean(), details = details.clean(), location = location.clean())
                        render()
                    }
                })
            }
            larger.setOnClickListener { act(PosterAction.BIGGER) }
            smaller.setOnClickListener { act(PosterAction.SMALLER) }
            color.setOnClickListener { act(PosterAction.COLOR) }
            font.setOnClickListener { act(PosterAction.FONT) }
            calendar.setOnClickListener { act(PosterAction.CALENDAR) }
            save.setOnClickListener { act(PosterAction.SAVE) }
            this.photo.setOnClickListener { act(PosterAction.PHOTO) }
            share.setOnClickListener { reviewShare() }
            mic.setOnClickListener { microphone() }
            submit.setOnClickListener { submitCommand() }
            command.setOnEditorActionListener { _, action, _ ->
                (action == EditorInfo.IME_ACTION_SEND || action == EditorInfo.IME_ACTION_DONE).also { if (it) submitCommand() }
            }
            stop.setOnClickListener { finish() }
        }
        render()
        val edits = intent.getStringArrayListExtra("edits")
        intent.removeExtra("edits")
        if (state == null && !edits.isNullOrEmpty()) {
            TaskPlan.posterEdits(edits.joinToString(" then "))?.let { initialEdits = it }
        }
        if (intent.getBooleanExtra("muted",false)) ui.mic.isEnabled = false
        @Suppress("DEPRECATION")
        val source = if (state == null) intent.getParcelableExtra<android.net.Uri>("photo")
            else state.getParcelable<android.net.Uri>("photo")
        intent.removeExtra("photo")
        if (source != null) {
            photoUri = source
            return readPhoto(source)
        }
        status(when {
            state != null -> "Draft restored. Check the details before sharing."
            draft.title.isBlank() -> "Enter a title, then choose a photo or use the gradient."
            else -> "Check the title, date and location. Edits stay on this device."
        })
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putSerializable("poster",draft)
        outState.putSerializable("pendingSave",pendingSave)
        outState.putString("reply",ui.reply.text.toString())
        outState.putParcelable("photo",photoUri)
    }

    private fun EditText.clean() = text.toString().trim().replace('\n',' ')
    private fun status(message: String) { ui.status.text = message }

    private fun cue(view: View, hint: String, applied: Boolean = false) {
        status(hint)
        if (active) pointer.point(view, hint, applied)
    }

    private fun render() {
        preview?.cancel()
        val current = draft
        val background = photo
        preview = scope.launch {
            delay(75)
            val image = withContext(Dispatchers.Default) { PosterFiles.render(current,background,540) }
            ui.preview.setImageBitmap(image)
            ui.preview.contentDescription = listOf(current.title,current.details,current.location).joinToString(" ")
        }
    }

    private fun edit(next: Poster, target: View, hint: String) {
        if (draft == next) return cue(target,"Already at this setting")
        previous = draft
        draft = next
        cue(target,hint,true)
        render()
    }

    private fun submitCommand() {
        silence()
        getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(ui.command.windowToken,0)
        val text = ui.command.text.toString()
        TaskPlan.posterEdits(text)?.let {
            ui.command.text.clear()
            return applyEdits(it)
        }
        val action = PosterAction.parse(text)
        val ink = PosterAction.ink(text)
        if (action == null && ink == null) {
            cue(ui.command,"Try “bigger”, “yellow”, “where do I change the font?”, “undo” or “draft a reply”.")
            return
        }
        ui.command.text.clear()
        if (ink != null) changeInk(ink) else act(requireNotNull(action))
    }

    private var initialEdits: List<String>? = null

    private fun applyEdits(edits: List<String>) {
        for (part in edits) {
            val ink = PosterAction.ink(part)
            if (ink != null) changeInk(ink)
            else act(requireNotNull(PosterAction.parse(part)))
        }
    }

    private fun changeInk(ink: Poster.Ink) = edit(draft.copy(ink = ink),ui.color,"Title · ${ink.name.lowercase()}")

    private fun act(action: PosterAction) {
        silence()
        pointer.clear()
        when (action) {
            PosterAction.BIGGER, PosterAction.SMALLER -> {
                val up = action == PosterAction.BIGGER
                val size = (draft.size + if (up) 16 else -16).coerceIn(48,176)
                edit(draft.copy(size = size),if (up) ui.larger else ui.smaller,"Title size · $size")
            }
            PosterAction.COLOR -> changeInk(Poster.Ink.entries[(draft.ink.ordinal + 1) % Poster.Ink.entries.size])
            PosterAction.FONT -> {
                val font = (draft.font + 1) % 3
                edit(draft.copy(font = font),ui.font,listOf("Condensed","Serif","Monospace")[font])
            }
            PosterAction.GUIDE_FONT -> cue(ui.font,"Tap Aa to change the font")
            PosterAction.UNDO -> {
                val old = previous ?: return status("No style change to undo.")
                edit(draft.copy(size = old.size,ink = old.ink,font = old.font),ui.preview,"Style restored")
                previous = null
            }
            PosterAction.PHOTO -> {
                if (!ready()) return
                val picker = if (Build.VERSION.SDK_INT >= 33) Intent(MediaStore.ACTION_PICK_IMAGES)
                    else Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                launch(picker.setType("image/*"), PHOTO)
            }
            PosterAction.REPLY, PosterAction.CALENDAR, PosterAction.BOTH -> {
                if (!hasTitle()) return
                if (action != PosterAction.CALENDAR) {
                    if (ui.reply.text.isBlank()) {
                        ui.reply.setText(draft.caption())
                        cue(ui.reply,"Reply drafted · review before sharing",true)
                    } else cue(ui.reply,"Review your existing reply")
                }
                if (action != PosterAction.REPLY) reviewCalendar()
            }
            PosterAction.SAVE -> if (hasTitle() && ready()) {
                pendingSave = draft
                launch(Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                    .setType("image/jpeg").putExtra(Intent.EXTRA_TITLE,"Poster.jpg"),SAVE)
            }
            PosterAction.STOP -> finish()
        }
    }

    private fun hasTitle(): Boolean {
        if (draft.title.isNotBlank()) return true
        cue(ui.title,"Enter a title first")
        return false
    }

    private fun reviewCalendar() {
        val zone = ZoneId.systemDefault()
        val event = PosterFiles.event(draft,zone) ?: return cue(ui.details,"Use YYYY-MM-DD HH:mm · check local clock changes")
        AlertDialog.Builder(this).setTitle("Review Calendar draft")
            .setMessage("${draft.title}\n${draft.details} · $zone · 1 hour\n${draft.location}\n\nCheck the year and save in Calendar. Your reply stays here.")
            .setNegativeButton("Cancel") { _, _ -> status("Calendar not opened. Your draft is still here.") }
            .setPositiveButton("Open Calendar") { _, _ ->
                if (!active) return@setPositiveButton
                if (zone != ZoneId.systemDefault()) return@setPositiveButton status("Time zone changed. Review again.")
                pointer.clear()
                try {
                    startActivity(event)
                    status("Calendar save unverified. Check Calendar before retrying.")
                } catch (_: RuntimeException) {
                    status("Couldn’t open Calendar. Your draft is still here.")
                }
            }.show()
    }

    private fun reviewShare() {
        silence()
        pointer.clear()
        if (!hasTitle() || !ready()) return
        val poster = draft
        val background = photo
        val caption = ui.reply.text.toString().trim()
        AlertDialog.Builder(this).setTitle("Share poster and reply?")
            .setMessage("${poster.title}\n$caption\n\nChoose the app and recipient yourself. Check the attachment and caption before sending. Some apps omit text.")
            .setNegativeButton("Cancel",null).setPositiveButton("Take over") { _, _ ->
                val generation = ++shareGeneration
                cue(ui.share,"Preparing JPEG",true)
                runTransfer {
                    val send = withContext(Dispatchers.IO) {
                        PosterFiles.share(applicationContext,poster,background,caption)
                    }
                    if (active && generation == shareGeneration && draft == poster &&
                        photo === background && ui.reply.text.toString().trim() == caption) {
                        launch(Intent.createChooser(send,"Choose a destination"),SHARE)
                    } else {
                        pointer.clear()
                        status("Share canceled. Review your current draft again.")
                    }
                }
            }.show()
    }

    private fun launch(target: Intent, code: Int) {
        if (!active) return
        pointer.clear()
        try {
            startActivityForResult(target,code)
        } catch (_: RuntimeException) {
            pendingSave = null
            status("No available app for this action. Your draft is still here.")
        }
    }

    private fun ready(): Boolean {
        if (transfer?.isActive != true) return true
        status("Wait for the current file operation.")
        return false
    }

    private fun runTransfer(block: suspend () -> Unit) {
        transfer = scope.launch {
            try { block() }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) {
                pointer.clear()
                status("Couldn’t finish the file operation. Check access and available space.")
            }
        }
    }

    @Deprecated("Platform activity result")
    override fun onActivityResult(code: Int, result: Int, data: Intent?) {
        super.onActivityResult(code,result,data)
        // RESULT_CANCELED can also mean a share target returned without a result.
        if (code == SHARE) return status("Your draft is still here. Tapwing can’t confirm sending.")
        val save = pendingSave
        pendingSave = null
        val uri = data?.data
        if (result != RESULT_OK || uri?.scheme != "content") return status("No file selected.")
        if (code == PHOTO) {
            transfer?.cancel()
            readPhoto(uri)
        } else if (code == SAVE && save != null) {
            val restoring = transfer
            status("Writing poster…")
            runTransfer {
                restoring?.join()
                val background = photo
                check(photoUri == null || background != null)
                withContext(Dispatchers.IO) {
                    requireNotNull(contentResolver.openOutputStream(uri,"wt")).use { PosterFiles.encode(save,background,it) }
                }
                cue(ui.save,"JPEG written",true)
            }
        }
    }

    private fun readPhoto(uri: android.net.Uri) {
        status("Reading photo…")
        runTransfer {
            photo = withContext(Dispatchers.IO) { PosterFiles.read(applicationContext,uri) }
            photoUri = uri
            render()
            cue(ui.preview,"Photo added",true)
        }
    }

    private fun microphone() {
        if (listening) return silence()
        if (intent.getBooleanExtra("muted",false)) return status("Unmute in Tapwing to speak.")
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO),MIC)
            return
        }
        listening = true
        status("Listening · tap the microphone to stop")
        voice.listen({ ui.command.setText(it) }, {
            ui.command.setText(it)
            submitCommand()
        }, { listening = false; status(it) })
    }

    override fun onRequestPermissionsResult(code: Int, names: Array<out String>, results: IntArray) {
        super.onRequestPermissionsResult(code,names,results)
        if (code == MIC) status(if (results.firstOrNull() == PackageManager.PERMISSION_GRANTED)
            "Tap the microphone to speak." else "Microphone off · type a command instead.")
    }

    private fun silence() {
        if (listening) {
            listening = false
            voice.stop()
            status("Microphone off")
        }
    }

    override fun onResume() {
        super.onResume()
        active = true
        initialEdits?.let {
            initialEdits = null
            applyEdits(it)
        }
    }

    override fun onPause() {
        active = false
        shareGeneration++
        pointer.clear()
        silence()
        super.onPause()
    }

    override fun onDestroy() {
        scope.cancel()
        voice.close()
        super.onDestroy()
    }

    companion object {
        private const val MIC = 1
        private const val PHOTO = 2
        private const val SAVE = 3
        private const val SHARE = 5
    }
}
