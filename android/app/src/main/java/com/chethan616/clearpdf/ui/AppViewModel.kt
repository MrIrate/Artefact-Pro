package com.chethan616.clearpdf.ui

import android.app.ActivityManager
import com.chethan616.clearpdf.ui.home.HomeShortcut
import com.chethan616.clearpdf.ui.home.FileTool
import com.chethan616.clearpdf.ui.viewer.FillElement
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import com.chethan616.clearpdf.engine.toBitmap
import com.chethan616.clearpdf.engine.UserBookmark
import com.chethan616.clearpdf.engine.UserBookmarks
import com.chethan616.clearpdf.ui.viewer.NotePrompt
import com.chethan616.clearpdf.ui.viewer.VoicePrompt
import com.chethan616.clearpdf.ui.viewer.ReplyPrompt
import com.chethan616.clearpdf.ui.viewer.StyledTool
import com.chethan616.clearpdf.ui.viewer.TextMarkup
import com.chethan616.clearpdf.ui.viewer.TextPrompt
import com.chethan616.clearpdf.ui.viewer.ToolPrefs
import com.chethan616.clearpdf.ui.viewer.engineType
import com.chethan616.clearpdf.ui.viewer.hex
import android.content.ClipData
import android.content.Intent
import androidx.compose.runtime.snapshotFlow
import com.chethan616.clearpdf.ui.viewer.LinkFlash
import com.chethan616.clearpdf.ui.viewer.PagePoint
import com.chethan616.clearpdf.ui.viewer.ReadAloud
import com.chethan616.clearpdf.ui.viewer.ViewerTool
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import org.json.JSONObject
import android.app.Application
import com.chethan616.clearpdf.engine.ImportedOcr
import com.chethan616.clearpdf.engine.SerbianModel
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import com.chethan616.clearpdf.ArtefactApplication
import com.chethan616.clearpdf.MainActivity
import com.chethan616.clearpdf.WindowActivity
import com.chethan616.clearpdf.R
import com.chethan616.clearpdf.plural
import com.chethan616.clearpdf.text
import com.chethan616.clearpdf.core.MobileException
import com.chethan616.clearpdf.engine.DocumentTypes
import com.chethan616.clearpdf.engine.DocumentFiles
import com.chethan616.clearpdf.engine.Engine
import com.chethan616.clearpdf.engine.RecentFile
import com.chethan616.clearpdf.engine.RecentFiles
import com.chethan616.clearpdf.engine.userMessage
import com.chethan616.clearpdf.ui.viewer.PageImages
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** A message for the snackbar, with an optional action. */
data class Message(val text: String, val actionLabel: String? = null, val action: (() -> Unit)? = null)

/** A document waiting for its password before it opens. */
data class PasswordRequest(val uri: Uri, val file: File, val wrong: Boolean, val asTab: Boolean = false)

/** Script alerts waiting at once, at most. */
private const val MAX_SCRIPT_ALERTS = 20

/** The saved-state key of the scan in progress. */
private const val SCAN_STATE = "scan"
private const val PDF_RECENTS_CARDS = "pdfRecentsCards"

/**
 * The app's state: the engine, the open document, Home's lists, and the messages. [saved] keeps
 * what must outlive Android closing the app in the background (the scan in progress).
 */
class AppViewModel(app: Application, private val saved: SavedStateHandle) : AndroidViewModel(app) {
    private val application = app as ArtefactApplication
    val files = DocumentFiles(app)
    val recents = RecentFiles(File(app.filesDir, "recent.json"))

    var engine by mutableStateOf<Engine?>(null)
        private set
    var engineProblem by mutableStateOf<String?>(null)
        private set

    /** The document in the viewer, if one is open. */
    var document by mutableStateOf<OpenDocument?>(null)
        private set

    private val parked = androidx.compose.runtime.mutableStateListOf<OpenDocument>()
    val openDocuments get() = listOfNotNull(document) + parked.asReversed()
    private var closing = false

    private fun park(doc: OpenDocument) {
        if (doc.controller.tool != ViewerTool.None) leaveTool(doc)
        readAloud?.stop()
        doc.images.want(emptyList())
        doc.images.clear()
        parked.add(doc)
    }

    fun switchPdf(doc: OpenDocument) {
        if (opening || closing || readOnlyPrompt != null) return
        if (!parked.remove(doc)) return
        document?.let(::park)
        document = doc
    }

    private fun finishClose(doc: OpenDocument) {
        if (document !== doc) {
            parked.remove(doc)
            return
        }
        readAloud?.stop()
        document = parked.removeLastOrNull()
        if (document == null && doc.fromOtherApp) leave.trySend(Unit)
    }

    var recentList by mutableStateOf<List<RecentFile>>(emptyList())
        private set

    var passwordRequest by mutableStateOf<PasswordRequest?>(null)
        private set

    /** A document is being opened (a spinner over Home). */
    var opening by mutableStateOf(false)
        private set

    /**
     * Nothing is moving over the desk: no document rising over it or falling away (ClearApp keeps
     * it). The desk's cards change order only then, so they don't shuffle behind a page in motion.
     */
    var deskStill by mutableStateOf(true)

    val messages = Channel<Message>(Channel.BUFFERED)

    /** How many bytes of page images to keep: an eighth of the app's heap, between 32 and 192 MB. */
    private val imageBudget: Int = run {
        val am = app.getSystemService(ActivityManager::class.java)
        val heapMb = (am?.largeMemoryClass ?: 256).coerceAtLeast(64)
        // a phone Android counts as low on memory keeps half as many page pictures (#210)
        val share = if (am?.isLowRamDevice == true) 8 else 4
        (heapMb / share).coerceIn(24, 192) * 1024 * 1024
    }

    /** Offers last time's crash report once, to share (it never leaves the phone otherwise). */
    fun offerCrashReport(activity: android.app.Activity) {
        val report = com.chethan616.clearpdf.CrashReport.take(getApplication()) ?: return
        tell(text(R.string.crash_last_time), text(R.string.crash_share)) {
            val send = android.content.Intent(android.content.Intent.ACTION_SEND)
                .setType("text/plain")
                .putExtra(android.content.Intent.EXTRA_SUBJECT, "Artefact crash report")
                .putExtra(android.content.Intent.EXTRA_TEXT, report)
            runCatching { activity.startActivity(android.content.Intent.createChooser(send, null)) }
        }
    }

    fun tell(text: String, actionLabel: String? = null, action: (() -> Unit)? = null) {
        messages.trySend(Message(text, actionLabel, action))
    }

    fun refreshRecents() {
        viewModelScope.launch {
            val open = windows.flatMap { window -> window.openDocuments.mapNotNull { it.source?.toString() } }
            recentList = withContext(Dispatchers.IO) {
                recents.list().also { list ->
                    // copies of documents that left Recent go too (#42), unless a folder keeps the document (#192)
                    runCatching { files.pruneCopies(list.map { it.uri } + folders.keptUris(), open, keepCopies) }
                }
            }
            // the stars the lists showed at once that the file now agrees with
            val list = recentList
            starNow = starNow.filterNot { (k, v) ->
                val same = list.filter { it.uri == k || sameFile(it.name, it.size) == k }
                if (v) same.any { it.starred } else same.none { it.starred }
            }
            // the home screen's Recent and Starred widgets are the desk's Recent card
            runCatching { com.chethan616.clearpdf.widget.Widgets.refreshRecent(this@AppViewModel) }
        }
    }

    /** The document another app is opening in PdfCraft, until it opens. */
    private var otherAppUri: Uri? = null

    companion object {
        /** Every window's view model (#152), for what one window must know of the others. Main thread only. */
        private val windows = mutableListOf<AppViewModel>()
    }

    init {
        windows += this
    }

    override fun onCleared() {
        val documents = openDocuments
        val eng = engine
        if (eng != null && documents.isNotEmpty()) {
            // The engine is process-wide. Release this window's handles even when Android finishes
            // its activity without sending Back for each tab. Keep working copies for recovery.
            kotlinx.coroutines.CoroutineScope(Dispatchers.Main.immediate).launch {
                try {
                    for (doc in documents) {
                        save(doc, quiet = true)
                        runCatching { eng.command { close(doc.id, false) } }
                        doc.images.close()
                    }
                } finally {
                    windows -= this@AppViewModel
                }
            }
        } else {
            windows -= this
        }
        super.onCleared()
    }

    /** Whether [uri] is the document open in another window. */
    fun openElsewhere(uri: Uri): Boolean {
        return windows.any { window ->
            window !== this && (window.openDocuments.any { it.source == uri } || window.editingMarkdown?.uri == uri)
        }
    }

    /**
     * Open [row] in a window of its own beside this one (#152): split screen, or a tablet's desktop.
     * The window is [com.chethan616.clearpdf.WindowActivity], a task of its own each time; closing
     * its document closes it.
     */
    fun openInNewWindow(row: com.chethan616.clearpdf.ui.home.FileRow) {
        val uri = Uri.parse(row.key)
        if (openDocuments.any { it.source == uri } || openElsewhere(uri)) return tell(text(R.string.msg_open_in_other_window))
        intents.trySend(
            Intent(getApplication(), com.chethan616.clearpdf.WindowActivity::class.java)
                .setAction(Intent.ACTION_VIEW)
                .setData(uri)
                .addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NEW_DOCUMENT or
                        Intent.FLAG_ACTIVITY_MULTIPLE_TASK or Intent.FLAG_ACTIVITY_LAUNCH_ADJACENT,
                ),
        )
    }

    private var windowSource: Uri? = null

    /** Open the root document of a separate task without sending it through task routing again. */
    fun openDocumentWindow(uri: Uri, copy: File?, fromPreview: Boolean) {
        windowSource = uri
        open(uri, fromOtherApp = true, copy = copy, fromPreview = fromPreview)
    }

    /** Route ordinary PDF opens to a document task when the reader setting is enabled. */
    fun openForReading(
        uri: Uri,
        fromOtherApp: Boolean = false,
        copy: File? = null,
        fromPreview: Boolean = false,
        asTab: Boolean = false,
    ) {
        if (!appPrefs.getBoolean(PDF_RECENTS_CARDS, false) || pendingTool != null || openDocuments.any { it.source == uri }) {
            open(uri, fromOtherApp = fromOtherApp, copy = copy, fromPreview = fromPreview, asTab = asTab)
            return
        }
        viewModelScope.launch {
            val isPdf = withContext(Dispatchers.IO) {
                val mime = runCatching { application.contentResolver.getType(uri) }.getOrNull()
                mime == DocumentTypes.PDF ||
                    (copy?.name ?: files.displayNameRaw(uri)).endsWith(".pdf", ignoreCase = true) ||
                    files.existingCopy(uri)?.extension.equals("pdf", ignoreCase = true)
            }
            if (!isPdf) {
                open(uri, fromOtherApp = fromOtherApp, copy = copy, fromPreview = fromPreview, asTab = asTab)
                return@launch
            }
            // The same URI can return to a document task. A PDF already in a regular reader
            // session must not be opened a second time against the same working copy.
            if (openElsewhere(uri) && windows.none { it.windowSource == uri }) {
                tell(text(R.string.msg_open_in_other_window))
                return@launch
            }
            val intent = Intent(application, WindowActivity::class.java)
                .setAction(Intent.ACTION_VIEW)
                .setData(uri)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_DOCUMENT)
                .putExtra(MainActivity.EXTRA_FROM_PREVIEW, fromPreview)
            if (uri.scheme == "content") {
                for (flag in listOf(Intent.FLAG_GRANT_READ_URI_PERMISSION, Intent.FLAG_GRANT_WRITE_URI_PERMISSION)) {
                    if (application.checkUriPermission(uri, android.os.Process.myPid(), android.os.Process.myUid(), flag)
                        == android.content.pm.PackageManager.PERMISSION_GRANTED
                    ) intent.addFlags(flag)
                }
            }
            copy?.let { intent.putExtra(MainActivity.EXTRA_LOCAL_COPY, it.absolutePath) }
            intents.send(intent)
        }
    }

    /** Recent read again, nothing else: another window may have opened or starred a file meanwhile. */
    fun reloadRecentList() {
        viewModelScope.launch { recentList = withContext(Dispatchers.IO) { recents.list() } }
    }

    /** Fires when a document another app opened is closed: the activity finishes, back to that app. */
    val leave = Channel<Unit>(Channel.CONFLATED)

    /**
     * Open the PDF at [uri] (picked, shared, or from Recent), asking for its password if it has one.
     * [fromOtherApp]: another app opened it, so closing it goes back to that app rather than Home,
     * as the reference does (#47).
     */
    fun open(uri: Uri, password: String? = null, fromOtherApp: Boolean = false, copy: File? = null, fromPreview: Boolean = false, asTab: Boolean = false) {
        if (opening || closing) return
        openDocuments.firstOrNull { it.source == uri }?.let {
            switchPdf(it)
            if (document === it) startPendingTool(it)
            return
        }
        // open in another window already (#152): both would edit the one working copy
        if (openElsewhere(uri)) return tell(text(R.string.msg_open_in_other_window))
        otherAppUri = uri.takeIf { fromOtherApp }
        // from Quick Preview the desk never shows: a plain ground until the document rises over it
        if (fromPreview) expandingPreview = true
        // its page, drawn where the preview's card showed it while the document opens (no blank gap)
        expandingCopy = if (fromPreview) copy?.absolutePath else null
        expandingPage = null
        // a file opened from another app comes to the front, not under Settings
        settingsOpen = false
        showLicences = false
        opening = true
        viewModelScope.launch {
            val eng = engine ?: application.engine.await().getOrNull() ?: run {
                opening = false
                return@launch tell(engineProblem ?: text(R.string.msg_engine_not_started))
            }
            try {
                val file = withContext(Dispatchers.IO) {
                    files.keepAccess(uri)
                    // Quick Preview has just copied it in: no second copy of the same bytes
                    val sharesOriginal = copy != null && uri.scheme == "file" &&
                        copy.extension.equals("pdf", ignoreCase = true) && copy.canonicalFile == uri.path?.let { File(it).canonicalFile }
                    if (copy == null || sharesOriginal) files.workingCopy(uri) else copy
                }
                openFile(eng, uri, file, password, asTab = asTab)
            } catch (e: java.io.FileNotFoundException) {
                // Moved or deleted since it was opened, or a link a file manager lent that a
                // restart ended (#50; its provider no longer finds it): PdfCraft's own copy opens
                // if it kept one, as below; otherwise it leaves Recent.
                val copy = withContext(Dispatchers.IO) { files.existingCopy(uri) }
                if (copy != null) {
                    openFile(eng, uri, copy, password, asTab = asTab)
                    tell(text(R.string.msg_opened_own_copy))
                } else {
                    withContext(Dispatchers.IO) { recents.remove(setOf(uri.toString())) }
                    refreshRecents()
                    tell(text(R.string.msg_file_moved))
                }
            } catch (e: SecurityException) {
                // A file another app lent for one visit (Files, Downloads: "Open with"): Android
                // takes that access back later, so Recent can't read it again. PdfCraft's own copy
                // opens instead, read-only (changes are offered as a copy, as for any file it
                // can't write to); the original needs opening again from the app it's in.
                val copy = withContext(Dispatchers.IO) { files.existingCopy(uri) }
                if (copy != null) {
                    openFile(eng, uri, copy, password, asTab = asTab)
                    tell(text(R.string.msg_opened_own_copy))
                } else {
                    tell(text(R.string.msg_file_access_lost), text(R.string.home_open_file)) {
                        pickFiles(if (asTab) FilePickKind.PdfTab else FilePickKind.Open)
                    }
                }
            } catch (e: Exception) {
                tell(e.userMessage)
            } finally {
                opening = false
                // a document that didn't open (or asked for its password) shows the desk after all
                if (document == null) expandingPreview = false
            }
        }
    }

    /** Opening a document from Quick Preview: the desk stays hidden until the document covers it. */
    var expandingPreview by mutableStateOf(false)

    /** The file Quick Preview handed over, whose first page stands in while the document opens. */
    var expandingCopy: String? = null
        private set

    /** That first page, once drawn: the hand-off's stand-in, then the viewer's until its own render. */
    var expandingPage: androidx.compose.ui.graphics.ImageBitmap? = null

    /** The password dialog's answer: try again with [password], or give up (null). */
    fun answerPassword(password: String?) {
        val req = passwordRequest ?: return
        passwordRequest = null
        if (password == null) return
        // OK with nothing typed: the field turns red, as a wrong password does
        if (password.isEmpty()) {
            passwordRequest = req.copy(wrong = true)
            return
        }
        val eng = engine ?: return
        viewModelScope.launch {
            opening = true
            try {
                openFile(eng, req.uri, req.file, password, asTab = req.asTab)
            } finally {
                opening = false
            }
        }
    }

    private suspend fun openFile(eng: Engine, uri: Uri, file: File, password: String?, asPages: Boolean = false, asTab: Boolean = false) {
        // a Markdown file opens as a note (#136), unless asked for as pages (or it isn't UTF-8 text)
        if (!asTab && !asPages && DocumentTypes.isMarkdownName(file.name)) {
            val text = withContext(Dispatchers.IO) { markdownText(file) }
            if (text != null) {
                val source = uri.takeIf { it.scheme == "content" || it.scheme == "file" }
                val writable = withContext(Dispatchers.IO) { source == null || runCatching { files.canWrite(source) }.getOrDefault(false) }
                val folder = source?.takeIf { it.scheme == "file" }?.path?.let { File(it).parentFile }
                editingMarkdown = OpenedMarkdown(uri, file, file.name, text, otherAppUri == uri, writable, file.lastModified(), folder)
                withContext(Dispatchers.IO) {
                    recents.touch(RecentFile(uri.toString(), file.name, System.currentTimeMillis(), 1, file.length(), 0))
                }
                refreshRecents()
                return
            }
        }
        // a mind map (OPML) opens as a map to look at, and can be made into a mind-map note
        if (!asTab && DocumentTypes.isMindMapName(file.name)) {
            val doc = withContext(Dispatchers.IO) {
                runCatching { if (file.length() < 8L shl 20) com.chethan616.clearpdf.ui.notes.mindFromFile(file.readText()) else null }.getOrNull()
            } ?: return tell(text(R.string.msg_not_map))
            previewingMap = OpenedMap(uri, file.name, doc, otherAppUri == uri)
            withContext(Dispatchers.IO) {
                recents.touch(RecentFile(uri.toString(), file.name, System.currentTimeMillis(), 1, file.length(), 0))
            }
            refreshRecents()
            return
        }
        // a picture opens in the photo editor (over whatever is open), and is kept in Recent
        if (!asTab && DocumentTypes.isImageName(file.name)) {
            editingImage = OpenedImage(uri, file, otherAppUri == uri)
            withContext(Dispatchers.IO) {
                recents.touch(RecentFile(uri.toString(), file.name, System.currentTimeMillis(), 1, file.length(), 0))
            }
            refreshRecents()
            return
        }
        try {
            val info = eng.command { open(file.absolutePath, password) }
            if (asTab && info.kind != com.chethan616.clearpdf.core.DocumentKind.PDF) {
                eng.command { close(info.id, true) }
                return tell(text(R.string.pdf_tab_requires_pdf))
            }
            val images = PageImages(eng, info.id, viewModelScope, imageBudget)
            // from Quick Preview: its page stands in until the viewer's own render arrives
            expandingPage?.let { images.seedBase(0, it) }
            val source = uri.takeIf { it.scheme == "content" || it.scheme == "file" }
            val doc = OpenDocument(info.id, info, source, file, images, password, eng, viewModelScope)
            doc.fromOtherApp = otherAppUri == uri
            val (recent, writable) = withContext(Dispatchers.IO) {
                recents.list().firstOrNull { it.uri == uri.toString() } to (source == null || files.canWrite(source))
            }
            doc.writable = writable
            loadLinks(eng, doc)
            doc.controller.nightMode = savedNightMode
            if (savedPageMode != doc.viewer.mode) doc.viewer.switchMode(savedPageMode)
            doc.viewer.showColumns(if (twoPages) 2 else 1)
            document?.let { previous ->
                if (asTab && !previous.isOffice) park(previous)
                else saveAndClose(eng, previous)
            }
            // a file left in Reading Mode reopens in it, unless it was opened for a tool
            doc.readingMode = recent?.reading == true && pendingTool == null
            document = doc
            if (doc.info.signed) announceSignatures(doc)
            // a PowerPoint 97-2003 file shows its slides' text: say so, once, as it opens
            if (doc.info.name.substringAfterLast('.').lowercase() in setOf("ppt", "pps", "pot")) tell(text(R.string.msg_ppt_text_only))
            startPendingTool(doc)
            doc.pendingPage = recent?.lastPage?.takeIf { it in 0 until info.pages.size }
            doc.pendingSpot = recent?.takeIf { doc.pendingPage != null && it.lastX >= 0f && it.lastY >= 0f }?.let { Triple(it.lastX, it.lastY, it.lastZoom) }
            withContext(Dispatchers.IO) {
                recents.touch(RecentFile(uri.toString(), info.name, System.currentTimeMillis(), info.pages.size, file.length(), recent?.lastPage ?: 0))
            }
            refreshRecents()
        } catch (e: MobileException.NeedsPassword) {
            passwordRequest = PasswordRequest(uri, file, wrong = false, asTab = asTab)
        } catch (e: MobileException.WrongPassword) {
            passwordRequest = PasswordRequest(uri, file, wrong = true, asTab = asTab)
        } catch (e: MobileException) {
            tell(e.userMessage)
        }
    }

    /** Intents for the activity to start (share, open a link): the view model has no activity. */
    val intents = Channel<Intent>(Channel.BUFFERED)

    /** Print jobs for the activity: the file and its name. */
    val prints = Channel<Pair<File, String>>(Channel.BUFFERED)

    /** A document that couldn't be saved back to where it came from, waiting for Save a copy or Discard. */
    var readOnlyPrompt by mutableStateOf<OpenDocument?>(null)
        private set

    /** The question waiting for its answer: a page about to move, turn, be deleted or be cropped. */
    var confirmRequest by mutableStateOf<ConfirmRequest?>(null)
        private set

    /** What yes does, kept beside the question it answers. */
    private var confirmAction: (() -> Unit)? = null

    /**
     * Ask [request] before doing [onYes]. One question at a time: a second asked while one is open is
     * dropped rather than stacking a dialog over it.
     */
    fun ask(request: ConfirmRequest, onYes: () -> Unit) {
        if (confirmRequest != null) return
        confirmRequest = request
        confirmAction = onYes
    }

    /** The question's answer: yes runs its action, once the dialog has closed. */
    fun answerConfirm(yes: Boolean) {
        confirmRequest ?: return
        val action = confirmAction
        confirmRequest = null
        confirmAction = null
        if (yes) action?.invoke()
    }

    /** Leave the viewer: changes are saved first, as the reference does (no prompt). */
    fun closeDocument() {
        if (opening || closing || readOnlyPrompt != null) return
        val doc = document ?: return
        val eng = engine ?: return
        if (doc.controller.tool != ViewerTool.None) leaveTool(doc)
        closing = true
        viewModelScope.launch {
            try {
                // changes the file's place can't take (known read-only, or found so now) are offered as a copy
                if ((doc.info.dirty || doc.notWrittenBack) && (!doc.writable || !save(doc, quiet = true))) {
                    readOnlyPrompt = doc
                    return@launch
                }
                saveAndClose(eng, doc)
                finishClose(doc)
                refreshRecents()
            } finally {
                closing = false
            }
        }
    }

    /** The read-only prompt's answer: keep the changes in a copy, or drop them. */
    fun answerReadOnly(saveCopy: Boolean?) {
        val doc = readOnlyPrompt ?: return
        readOnlyPrompt = null
        val eng = engine ?: return
        when (saveCopy) {
            null -> return
            true -> saveCopyAs(doc, then = {
                finishClose(doc)
                viewModelScope.launch {
                    closeQuietly(eng, doc)
                    refreshRecents()
                }
            })
            false -> {
                finishClose(doc)
                viewModelScope.launch {
                    closeQuietly(eng, doc)
                    refreshRecents()
                }
            }
        }
    }

    private suspend fun saveAndClose(eng: Engine, doc: OpenDocument) {
        val reading = doc.readingMode
        val pending = doc.pendingPage
        // the spot at the screen's top-left and the zoom, to reopen there (as the reference does)
        val v = doc.viewer
        val spot = if (pending == null && v.mode == com.chethan616.clearpdf.ui.viewer.PageMode.Continuous) v.screenToPage(androidx.compose.ui.geometry.Offset(0f, v.padTop), nearest = true) else null
        val zoom = v.zoom
        withContext(Dispatchers.IO) {
            // in Reading Mode the page canvas has no layout: the page read is the pending one
            val page = pending ?: spot?.page ?: v.currentPage
            doc.source?.let { src ->
                recents.update(src.toString()) {
                    it.copy(lastPage = page, reading = reading, lastX = spot?.x ?: -1f, lastY = spot?.y ?: -1f, lastZoom = if (spot != null) zoom else 1f)
                }
            }
        }
        save(doc)
        // Recent shows the size the file has now, not the size it had when opened
        withContext(Dispatchers.IO) {
            doc.source?.let { src -> files.size(src)?.let { size -> recents.update(src.toString()) { it.copy(size = size) } } }
        }
        closeQuietly(eng, doc)
    }

    private suspend fun closeQuietly(eng: Engine, doc: OpenDocument) {
        runCatching { eng.command { close(doc.id, true) } }
        doc.images.close()
        doc.search.clear()
        // the working copy isn't kept when the original can be read again (#42)
        doc.source?.let { src -> withContext(Dispatchers.IO) { runCatching { files.dropCopyIfReachable(src) } } }
    }

    /** The app went to the background: save the open document, as the reference does. */
    fun onPause() {
        val doc = document ?: return
        if (doc.controller.tool == ViewerTool.Draw) doc.commitTool?.invoke()
        val inactive = parked.toList()
        val word = wordEditing
        val choosingCopy = copyOf === doc
        viewModelScope.launch {
            // typing on the page, and in a Word document, is part of the document: Android may kill
            // the process after this pause, and a paragraph still only in a draft would go with it
            // (F11). Both are written before the save, which is what makes them safe here.
            writeEditingParagraph(doc)
            if (word != null) commitWordPara(word)
            if (!choosingCopy) save(doc)
            inactive.forEach { save(it) }
        }
    }

    /** The paragraph being typed in, written into the page and waited for (unlike [commitInlineEdit]). */
    private suspend fun writeEditingParagraph(doc: OpenDocument) {
        val para = editing ?: return
        val typed = editDraft ?: para.text
        editing = null
        editDraft = null
        if (typed == para.text) return
        val eng = engine ?: return
        runCatching { eng.tool("text_edit", paraArgs(para) + ("text" to typed)) }.onFailure { tell(it.userMessage) }
        refresh(doc)
    }

    /**
     * Save [doc]'s changes: into its working file (incrementally, so earlier signatures stay
     * valid), then back over the file it came from when the app may write there. Returns
     * whether the changes reached the original; [quiet] leaves a failure's message to the caller.
     */
    suspend fun save(doc: OpenDocument, quiet: Boolean = false): Boolean {
        val eng = engine ?: return false
        if (!doc.info.dirty && !doc.notWrittenBack) return true
        return try {
            // an office document is saved by its own engine, in its own format, into the working copy
            if (doc.info.dirty) {
                if (doc.isOffice) eng.command { saveOffice(doc.id, doc.file.absolutePath) } else eng.tool("doc_save", mapOf("doc" to doc.id))
            }
            refresh(doc)
            val src = doc.source
            if (src != null && src.scheme == "content") {
                if (!doc.writable) {
                    doc.notWrittenBack = true
                    return false
                }
                withContext(Dispatchers.IO) { files.writeBack(doc.file, src) }
            } else if (src != null && src.scheme == "file") {
                val target = File(requireNotNull(src.path))
                if (target.canonicalPath != doc.file.canonicalPath) withContext(Dispatchers.IO) { doc.file.copyTo(target, overwrite = true) }
            }
            doc.notWrittenBack = false
            true
        } catch (e: Exception) {
            doc.writable = false
            doc.notWrittenBack = true
            if (!quiet) tell(e.userMessage)
            false
        }
    }

    /** Read the document's state from the engine again (after an edit, undo or save). */
    suspend fun refresh(doc: OpenDocument) {
        val eng = engine ?: return
        val info = runCatching { eng.command { document(doc.id) } }.getOrNull() ?: return
        val changed = info.generation != doc.info.generation
        doc.update(info)
        if (changed) loadLinks(eng, doc)
    }

    private suspend fun loadLinks(eng: Engine, doc: OpenDocument) {
        doc.widgets = runCatching { eng.command { widgets(doc.id) } }.getOrDefault(emptyList())
        doc.comments = runCatching { eng.command { comments(doc.id) } }.getOrDefault(emptyList())
        doc.links = runCatching {
            eng.command { (0 until doc.info.pages.size).associateWith { p -> links(doc.id, p.toUInt()) } }
        }.getOrDefault(emptyMap())
        loadSignatures(eng, doc)
    }

    /**
     * Run engine tool [name] on [doc] (its `doc` argument is filled in), then refresh. [onDone]
     * gets the result; a refusal is told in a snackbar.
     */
    fun runTool(
        doc: OpenDocument,
        name: String,
        args: Map<String, Any?> = emptyMap(),
        // called instead of onDone when the engine refuses, so a grid that has already moved its
        // pages can put them back
        onError: () -> Unit = {},
        onDone: (JSONObject) -> Unit = {},
    ) {
        val eng = engine ?: return
        viewModelScope.launch {
            try {
                val r = eng.tool(name, args + ("doc" to doc.id))
                refresh(doc)
                onDone(r)
            } catch (e: MobileException) {
                tell(e.userMessage)
                // a grid that moved its pages in advance puts them back
                onError()
            }
        }
    }

    /** Undo: inside a tool that keeps its own history (Draw) only that; else the document's last edit, named in a message. */
    fun undo(doc: OpenDocument) {
        doc.localUndo?.let { it.undo(); return }
        val label = doc.info.undo ?: return
        runTool(doc, "edit_undo") { tell(text(R.string.msg_undone, label)) }
    }

    fun redo(doc: OpenDocument) {
        doc.localUndo?.let { it.redo(); return }
        val label = doc.info.redo ?: return
        runTool(doc, "edit_redo") { tell(text(R.string.msg_redone, label)) }
    }

    /** Switch the viewer to [tool], unless the document forbids what it does. */
    fun enterTool(doc: OpenDocument, tool: ViewerTool) {
        val ctl = doc.controller
        if (ctl.tool == tool) {
            leaveTool(doc)
            return
        }
        // as the reference: no tool works on reflowed text; say so and stay in Reading Mode
        if (readingMode && tool != ViewerTool.None) {
            readingModeBlocked = tool
            return
        }
        val info = doc.info
        val blocked = when (tool) {
            ViewerTool.Comment, ViewerTool.Markup, ViewerTool.Draw, ViewerTool.Text, ViewerTool.Measure -> !info.allowsAnnotation
            ViewerTool.FillSign -> !info.allowsFormFilling && !info.allowsAnnotation
            ViewerTool.Edit -> info.readOnlyReason != null || !info.allowsAssembly && info.encrypted
            ViewerTool.None -> false
        }
        if (blocked) {
            tell(info.readOnlyReason ?: text(R.string.msg_tool_blocked_security))
            return
        }
        if (ctl.tool != ViewerTool.None) leaveTool(doc)
        doc.selection.clear()
        ctl.switchTool(tool)
        if (tool == ViewerTool.Draw && toolPrefs.snapToShape && toolPrefs.takeSnapHint()) tell(text(R.string.msg_snap_to_shape_on))
        // the first time the reader comments without a name, ask for one (once)
        if (tool in setOf(ViewerTool.Comment, ViewerTool.Markup, ViewerTool.Draw, ViewerTool.Text) && toolPrefs.author.isBlank() && !toolPrefs.authorAsked) {
            toolPrefs.authorAsked = true
            authorPrompt = true
        }
    }

    /** Asking for the name comments are signed with. */
    var authorPrompt by mutableStateOf(false)

    /** Leave the active tool: whatever it holds (ink being drawn) is added first. */
    fun leaveTool(doc: OpenDocument) {
        doc.commitTool?.invoke()
        doc.commitTool = null
        if (doc.controller.tool == ViewerTool.Edit) {
            commitInlineEdit(doc)
            editSelection = null
            editImage = null
            editMode = com.chethan616.clearpdf.ui.viewer.EditMode.Select
        }
        if (certPlacing === doc) certPlacing = null
        doc.controller.tool = ViewerTool.None
    }

    /**
     * A tap at [at]: follow the link there, if any (a page of this document straight away, a
     * web address after asking). Returns whether there was one.
     */
    fun tapLink(doc: OpenDocument, at: PagePoint?): Boolean {
        if (at == null) return false
        val link = doc.links[at.page]?.firstOrNull { l ->
            l.rect.size == 4 && at.x in l.rect[0]..l.rect[2] && at.y in l.rect[1]..l.rect[3]
        } ?: return false
        doc.linkFlash = LinkFlash(at.page, link.rect.toFloatArray())
        viewModelScope.launch {
            delay(300)
            doc.linkFlash = null
        }
        val page = link.page
        val uri = link.uri
        when {
            page != null -> {
                doc.controller.rememberJump(doc.viewer.currentPage)
                doc.viewer.goToPage(page.toInt(), link.top)
            }
            uri != null -> {
                val parsed = Uri.parse(uri)
                when (parsed.scheme?.lowercase()) {
                    "mailto", "tel" -> intents.trySend(Intent(Intent.ACTION_VIEW, parsed))
                    else -> linkPrompt = uri
                }
            }
        }
        return true
    }

    /** Follow [uri] from anywhere in the app: mail and phone straight away, a web page after asking. */
    fun openLink(uri: String) {
        val parsed = Uri.parse(uri.trim())
        when (parsed.scheme?.lowercase()) {
            "mailto", "tel" -> intents.trySend(Intent(Intent.ACTION_VIEW, parsed))
            "http", "https" -> linkPrompt = uri.trim()
            else -> tell(text(R.string.msg_link_not_followed))
        }
    }

    /** A web address waiting for "Open web page?". */
    var linkPrompt by mutableStateOf<String?>(null)
        private set

    fun answerLink(open: Boolean) {
        val uri = linkPrompt ?: return
        linkPrompt = null
        if (open) intents.trySend(Intent(Intent.ACTION_VIEW, Uri.parse(uri)))
    }

    /** Find ended: say so when nothing was found. */
    fun whenSearchDone(doc: OpenDocument) {
        viewModelScope.launch {
            snapshotFlow { doc.search.running }.first { !it }
            if (doc.search.hits.isEmpty() && doc.search.query.isNotEmpty()) {
                val eng = engine
                val textless = eng != null && (0 until minOf(doc.pageCount, 5)).all { p ->
                    runCatching { withContext(eng.commands) { eng.session.glyphCount(doc.id, p.toUInt()) } }.getOrDefault(1u) == 0u
                }
                if (textless) {
                    tell(text(R.string.msg_search_image_only), text(R.string.common_tool_recognize_text)) { recognizeText(doc) }
                } else {
                    tell(text(R.string.msg_search_no_matches, doc.search.query))
                }
            }
        }
    }

    /** Share a copy of [doc] through the system's share sheet (saved first, with the ink being drawn). */
    fun share(doc: OpenDocument) {
        if (doc.controller.tool == ViewerTool.Draw) doc.commitTool?.invoke()
        handOut {
            // the ink is queued in the engine: reading the document back waits for it, so the save has it
            refresh(doc)
            save(doc)
            val uri = withContext(Dispatchers.IO) { files.shareable(doc.file, doc.name) }
            sendIntent(listOf(uri), DocumentTypes.mimeOf(doc.info.name)).putExtra(Intent.EXTRA_SUBJECT, text(R.string.msg_share_subject, doc.title))
        }
    }

    /**
     * Hand files to another app through the system's chooser: [make] copies them where other apps
     * may read them and returns the intent. A failure on the way, such as a file gone or a phone
     * too full for the copy, is told in a snackbar instead of closing the app.
     */
    private fun handOut(make: suspend () -> Intent) {
        viewModelScope.launch {
            val intent = try {
                make()
            } catch (e: Exception) {
                tell(e.userMessage)
                null
            } ?: return@launch
            intents.trySend(Intent.createChooser(intent, null))
        }
    }

    /** A send intent for [uris], with them as its clip too so the share sheet can show them. */
    private fun sendIntent(uris: List<Uri>, mime: String = "application/pdf"): Intent {
        val send = if (uris.size == 1) Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, uris.first())
        else Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))
        send.clipData = ClipData(null, arrayOf(mime), ClipData.Item(uris.first())).apply { uris.drop(1).forEach { addItem(ClipData.Item(it)) } }
        return send.setType(mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }

    /**
     * Keys in the viewer, as the reference takes them: N or Page Down for the next page, P or Page
     * Up for the previous one, the arrows to scroll, Ctrl+P to print, Ctrl and + or − to zoom.
     */
    fun viewerKey(keyCode: Int, ctrl: Boolean): Boolean {
        if (!keyboardShortcuts) return false
        val doc = document ?: return false
        if (toolScreen != null || readingMode) return false
        val v = doc.viewer
        val center = androidx.compose.ui.geometry.Offset(v.viewW / 2f, v.viewH / 2f)
        when {
            ctrl && keyCode == android.view.KeyEvent.KEYCODE_P -> print(doc)
            ctrl && (keyCode == android.view.KeyEvent.KEYCODE_EQUALS || keyCode == android.view.KeyEvent.KEYCODE_PLUS || keyCode == android.view.KeyEvent.KEYCODE_NUMPAD_ADD) -> v.zoomStep(1, center)
            ctrl && (keyCode == android.view.KeyEvent.KEYCODE_MINUS || keyCode == android.view.KeyEvent.KEYCODE_NUMPAD_SUBTRACT) -> v.zoomStep(-1, center)
            ctrl -> return false
            keyCode == android.view.KeyEvent.KEYCODE_N || keyCode == android.view.KeyEvent.KEYCODE_PAGE_DOWN -> v.goToPage(v.currentPage + 1)
            keyCode == android.view.KeyEvent.KEYCODE_P || keyCode == android.view.KeyEvent.KEYCODE_PAGE_UP -> v.goToPage(v.currentPage - 1)
            keyCode == android.view.KeyEvent.KEYCODE_DPAD_DOWN -> v.setScroll(v.scrollX, v.scrollY + v.viewH * 0.1f)
            keyCode == android.view.KeyEvent.KEYCODE_DPAD_UP -> v.setScroll(v.scrollX, v.scrollY - v.viewH * 0.1f)
            keyCode == android.view.KeyEvent.KEYCODE_DPAD_RIGHT -> v.setScroll(v.scrollX + v.viewW * 0.1f, v.scrollY)
            keyCode == android.view.KeyEvent.KEYCODE_DPAD_LEFT -> v.setScroll(v.scrollX - v.viewW * 0.1f, v.scrollY)
            else -> return false
        }
        return true
    }

    /** Print [doc] through Android's print framework. */
    fun print(doc: OpenDocument) {
        if (!doc.info.allowsPrinting) {
            tell(text(R.string.msg_print_disabled))
            return
        }
        viewModelScope.launch {
            // an office document prints as the PDF its engine writes
            if (doc.isOffice) {
                val eng = engine ?: return@launch
                val out = tempFile("pdf")
                runCatching { eng.command { exportOffice(doc.id, "pdf", out.absolutePath) } }
                    .onSuccess { prints.trySend(out to "${doc.title}.pdf") }
                    .onFailure { tell(it.userMessage) }
                return@launch
            }
            save(doc)
            // the system's printing can't open a password-protected file: print an unlocked copy
            val file = if (doc.info.encrypted) unlockedCopy(doc) ?: doc.file else doc.file
            prints.trySend(file to doc.name)
        }
    }

    /** A temporary copy of [doc] without its password, for printing; null if the security can't be removed. */
    private suspend fun unlockedCopy(doc: OpenDocument): File? {
        val eng = engine ?: return null
        return runCatching {
            val out = tempFile("pdf")
            val copy = eng.tool("doc_open", mapOf("path" to doc.file.absolutePath, "password" to doc.password)).optLong("doc")
            try {
                eng.tool("doc_unprotect", mapOf("doc" to copy))
                eng.tool("doc_save", mapOf("doc" to copy, "path" to out.absolutePath, "full" to true))
            } finally {
                runCatching { eng.tool("doc_close", mapOf("doc" to copy, "discard_changes" to true)) }
            }
            out
        }.getOrNull()
    }

    /** Where Save a copy is asked to write (the activity opens the system's file creator with this name). */
    val saveCopyRequests = Channel<String>(Channel.BUFFERED)
    private var afterCopy: (() -> Unit)? = null
    private var copyOf: OpenDocument? = null

    /** Save a copy of [doc] under a name and place the user picks. */
    fun saveCopyAs(doc: OpenDocument, then: (() -> Unit)? = null) {
        copyOf = doc
        afterCopy = then
        saveCopyRequests.trySend(doc.name)
    }

    /** The place chosen for Save a copy (null: cancelled). The document is saved first, then its file copied. */
    fun copyTo(target: Uri?) {
        if (rowCopyTo(target)) return
        if (markdownCopyTo(target)) return
        val doc = copyOf ?: return
        copyOf = null
        val then = afterCopy
        afterCopy = null
        if (target == null) return
        if (target == doc.source) return tell(text(R.string.copy_choose_different_file))
        viewModelScope.launch {
            try {
                // a read-only source can't take the changes, but the working copy has them all
                if (doc.info.dirty) engine?.tool("doc_save", mapOf("doc" to doc.id))
                withContext(Dispatchers.IO) { files.writeBack(doc.file, target) }
                refresh(doc)
                tell(text(R.string.msg_saved_copy))
                then?.invoke()
            } catch (e: Exception) {
                tell(e.userMessage)
            }
        }
    }

    /** Export PDF (to Word, RTF, Excel, PowerPoint, or images of its pages). */
    fun openExport(doc: OpenDocument) {
        toolScreen = ToolScreen.Export(doc)
    }

    /** Read Aloud: the player over the viewer. */
    var readAloud by mutableStateOf<ReadAloud?>(null)
        private set

    /** The reading notification follows Read aloud: shown while it reads or is paused, gone when it stops. */
    private val readAloudNotice = viewModelScope.launch {
        snapshotFlow { readAloud to (readAloud?.playing == true) }.collect { (ra, playing) ->
            val ctx = getApplication<Application>()
            if (ra == null) {
                com.chethan616.clearpdf.ReadAloudService.controls = null
                com.chethan616.clearpdf.ReadAloudService.hide(ctx)
            } else {
                com.chethan616.clearpdf.ReadAloudService.controls = object : com.chethan616.clearpdf.ReadAloudService.Controls {
                    override fun play() { readAloud?.play() }
                    override fun pause() { readAloud?.pause() }
                    override fun skip(forward: Boolean) { readAloud?.skip(forward) }
                    override fun stop() { readAloud?.stop() }
                }
                com.chethan616.clearpdf.ReadAloudService.show(ctx, ra.title, playing)
            }
        }
    }

    fun startReadAloud(doc: OpenDocument, fromSelection: Boolean = false) {
        if (doc.info.encrypted) {
            tell(text(R.string.msg_read_aloud_encrypted))
            return
        }
        readAloud?.stop()
        val eng = engine ?: return
        val key = docKey(doc)
        val sel = if (fromSelection) doc.selection.selection?.range else null
        if (sel != null) {
            // from the selection's first word
            readAloud = ReadAloud(getApplication(), eng, doc, viewModelScope, sel.page.toInt(), { readAloud = null }, key, startGlyph = sel.start)
            return
        }
        val saved = ReadAloud.savedPosition(getApplication(), key)?.takeIf { it.first in 0 until doc.pageCount }
        // a reading that went to the end starts over at the beginning, as the reference's does
        if (saved == ReadAloud.START_OVER) {
            readAloud = ReadAloud(getApplication(), eng, doc, viewModelScope, 0, { readAloud = null }, key)
            return
        }
        if (saved != null) {
            readAloud = ReadAloud(getApplication(), eng, doc, viewModelScope, saved.first, { readAloud = null }, key, resumeAt = saved.second to saved.third)
            tell(text(R.string.msg_read_aloud_resumed), text(R.string.msg_read_aloud_start_over)) {
                ReadAloud.forgetPosition(getApplication(), key)
                readAloud?.stop()
                ReadAloud.forgetPosition(getApplication(), key)
                readAloud = ReadAloud(getApplication(), eng, doc, viewModelScope, 0, { readAloud = null }, key)
            }
            return
        }
        readAloud = ReadAloud(getApplication(), eng, doc, viewModelScope, doc.viewer.currentPage, { readAloud = null }, key)
    }

    /**
     * While Read aloud is on, a tap on a word moves the reading there, as the reference's does. False
     * when no word is under [at] (the tap then shows or hides the bars).
     */
    suspend fun readAloudAt(doc: OpenDocument, at: com.chethan616.clearpdf.ui.viewer.PagePoint, slopPoints: Float): Boolean {
        val current = readAloud ?: return false
        val eng = engine ?: return false
        val word = withContext(eng.commands) { eng.session.wordAt(doc.id, at.page.toUInt(), at.x, at.y, slopPoints) } ?: return false
        if (readAloud !== current) return false
        current.stop()
        readAloud = ReadAloud(getApplication(), eng, doc, viewModelScope, word.page.toInt(), { readAloud = null }, docKey(doc), startGlyph = word.start)
        return true
    }

    // ---- Tools' remembered settings, bookmarks, stars --------------------------------------

    val toolPrefs = ToolPrefs(app)

    /** The viewer's bottom toolbar as the user arranged it (More tools ▸ Customize toolbar). */
    val quickToolbar = com.chethan616.clearpdf.ui.viewer.QuickToolbarPrefs(app)
    private val appPrefs = app.getSharedPreferences("app", android.content.Context.MODE_PRIVATE)

    /**
     * Settings > Reading > Keep copies of opened files (#149). Off (the default): only the newest
     * shared files keep their copies, up to 200 MB (#239), so the app's storage doesn't grow with
     * every file opened. On: every file other apps shared once stays openable from Recent.
     */
    var keepCopies by mutableStateOf(appPrefs.getBoolean("keepCopies", false))
        private set

    fun updateKeepCopies(on: Boolean) {
        keepCopies = on
        appPrefs.edit().putBoolean("keepCopies", on).apply()
        if (!on) refreshRecents()
    }

    private val bookmarkStore = UserBookmarks.of(File(app.filesDir, "bookmarks.json"))

    /** The Search tab's last searches, newest first (kept on the phone, as the reference keeps them). */
    var recentSearches by mutableStateOf(appPrefs.getString("recentSearches", null)?.split('\n')?.filter { it.isNotBlank() } ?: emptyList())
        private set

    fun addRecentSearch(q: String) {
        val t = q.trim()
        if (t.isEmpty()) return
        recentSearches = (listOf(t) + recentSearches.filterNot { it.equals(t, ignoreCase = true) }).take(10)
        appPrefs.edit().putString("recentSearches", recentSearches.joinToString("\n")).apply()
    }

    fun removeRecentSearch(q: String) {
        recentSearches = recentSearches - q
        appPrefs.edit().putString("recentSearches", recentSearches.joinToString("\n")).apply()
    }

    fun clearRecentSearches() {
        recentSearches = emptyList()
        appPrefs.edit().remove("recentSearches").apply()
    }

    /** The key a document's own data (bookmarks, stars, last page) is kept under: where it came from. */
    fun docKey(doc: OpenDocument): String = doc.source?.toString() ?: doc.file.absolutePath

    /** The reader's bookmarks of a document. */
    inner class Bookmarks {
        fun list(doc: OpenDocument) = bookmarkStore.list(docKey(doc))
        fun isBookmarked(doc: OpenDocument, page: Int) = bookmarkStore.has(docKey(doc), page)
        fun rename(doc: OpenDocument, b: UserBookmark, name: String) = bookmarkStore.rename(docKey(doc), b, name)
        fun remove(doc: OpenDocument, b: UserBookmark) = bookmarkStore.remove(docKey(doc), b)
        fun clear(doc: OpenDocument) = bookmarkStore.clear(docKey(doc))
    }

    val bookmarks = Bookmarks()

    /** Add a bookmark on the current page, or remove the one there. */
    fun toggleBookmark(doc: OpenDocument) {
        val (b, added) = bookmarkStore.toggle(docKey(doc), doc.viewer.currentPage)
        tell(text(if (added) R.string.msg_bookmark_added else R.string.msg_bookmark_removed, b.name))
    }

    /** Delete all bookmarks of a document: waiting for confirmation. */
    var confirmDeleteAllBookmarks by mutableStateOf<OpenDocument?>(null)

    fun deleteAllBookmarks(doc: OpenDocument) {
        bookmarks.clear(doc)
        tell(text(R.string.msg_bookmarks_cleared))
    }

    fun isStarred(doc: OpenDocument): Boolean = recentList.firstOrNull { it.uri == docKey(doc) }?.starred == true

    fun toggleStar(doc: OpenDocument) {
        val key = docKey(doc)
        viewModelScope.launch {
            withContext(Dispatchers.IO) { recents.update(key) { it.copy(starred = !it.starred) } }
            refreshRecents()
        }
    }

    fun setStarred(uri: String, starred: Boolean) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { recents.update(uri) { it.copy(starred = starred) } }
            refreshRecents()
        }
    }

    /**
     * Star or unstar a file wherever it is listed (Recent, Starred, On this device): one never opened
     * gets an entry of its own, so its star stays. The list shows it at once (before the file is written).
     */
    fun setStarred(row: com.chethan616.clearpdf.ui.home.FileRow, starred: Boolean) {
        val key = sameFile(row.name, row.size)
        // at once on screen: the stars the lists read follow this set until the file catches up
        starNow = starNow + (row.key to starred) + (key to starred)
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                recents.star(com.chethan616.clearpdf.engine.RecentFile(row.key, row.name, row.date, 0, row.size), starred)
            }
            refreshRecents()
        }
    }

    /** Stars just set and not yet read back from the file, by uri and by name and size. */
    private var starNow by mutableStateOf<Map<String, Boolean>>(emptyMap())

    /** Whether [row]'s file is starred now (follows a star set a moment ago). */
    fun isStarred(row: com.chethan616.clearpdf.ui.home.FileRow): Boolean {
        starNow[row.key]?.let { return it }
        starNow[sameFile(row.name, row.size)]?.let { return it }
        return row.starred
    }

    // ---- View settings ----------------------------------------------------------------------

    /** Reading Mode (text reflowed to the screen) is showing. Remembered for each file, as the reference does. */
    val readingMode: Boolean get() = document?.readingMode == true

    /** The page mode documents open in (View settings; remembered app-wide). */
    val savedPageMode: com.chethan616.clearpdf.ui.viewer.PageMode
        get() = if (appPrefs.getString("pageMode", "continuous") == "single") com.chethan616.clearpdf.ui.viewer.PageMode.SinglePage
        else com.chethan616.clearpdf.ui.viewer.PageMode.Continuous

    /** One reactive source for Settings and the reader's View settings. */
    private var nightModeDefaultState by mutableStateOf(appPrefs.getBoolean("nightMode", false))
    val savedNightMode: Boolean get() = nightModeDefaultState

    /**
     * Where the viewer's bars sit (View settings ▸ Toolbars; remembered app-wide): beside the page (the
     * page area runs between the top row and the dock, so they never cover it), or over it (the page
     * runs under both, as the viewer first had it).
     */
    var barsOverPage by mutableStateOf(appPrefs.getBoolean("barsOverPage", false))
        private set

    fun updateBarsOverPage(on: Boolean) {
        barsOverPage = on
        appPrefs.edit().putBoolean("barsOverPage", on).apply()
    }

    /** Two pages side by side in continuous mode (View settings; remembered app-wide). */
    var twoPages by mutableStateOf(appPrefs.getBoolean("twoPages", false))
        private set

    fun setTwoPages(doc: OpenDocument, on: Boolean) {
        twoPages = on
        appPrefs.edit().putBoolean("twoPages", on).apply()
        doc.viewer.showColumns(if (on) 2 else 1)
    }

    fun setPageMode(doc: OpenDocument, mode: com.chethan616.clearpdf.ui.viewer.PageMode) {
        // leaving Reading Mode: a canvas laid out already followed the page read; else it shows it on layout
        if (readingMode && doc.viewer.viewW > 0f) doc.pendingPage = null
        doc.readingMode = false
        doc.viewer.switchMode(mode)
        appPrefs.edit().putString("pageMode", if (mode == com.chethan616.clearpdf.ui.viewer.PageMode.SinglePage) "single" else "continuous").apply()
    }

    /** Whether the bars name each tool under its glyph (Preferences; on as it comes). */
    var toolbarLabels by mutableStateOf(appPrefs.getBoolean("toolbarLabels", true))
        private set

    /** Settings ▸ Look ▸ System font (#150): the phone's own font instead of Outfit. */
    fun updateSystemFont(on: Boolean) {
        com.chethan616.clearpdf.ui.theme.AppFont.system = on
        appPrefs.edit().putBoolean("systemFont", on).apply()
    }

    fun updateToolbarLabels(on: Boolean) {
        toolbarLabels = on
        appPrefs.edit().putBoolean("toolbarLabels", on).apply()
    }

    var homeShortcut by mutableStateOf(appPrefs.getString("homeShortcut", null).let { saved ->
        HomeShortcut.entries.firstOrNull { it.name == saved } ?: HomeShortcut.Voice
    })
        private set

    fun updateHomeShortcut(shortcut: HomeShortcut) {
        homeShortcut = shortcut
        appPrefs.edit().putString("homeShortcut", shortcut.name).apply()
    }

    /**
     * Settings ▸ Home categories (#134): the desk's chips after All, in the order they are set, each
     * shown or hidden. All of them, in the app's order, until someone changes it. A kind added later
     * joins at the end, shown.
     */
    var homeCategories by mutableStateOf(loadHomeCategories())
        private set

    private fun loadHomeCategories(): List<Pair<com.chethan616.clearpdf.ui.home.DeskFilter, Boolean>> {
        val kinds = com.chethan616.clearpdf.ui.home.DeskFilter.entries.filter { it != com.chethan616.clearpdf.ui.home.DeskFilter.All }
        val saved = appPrefs.getString("homeCategories", null) ?: return kinds.map { it to true }
        val read = saved.split(',').mapNotNull { s ->
            val hidden = s.startsWith("-")
            kinds.firstOrNull { it.name == s.removePrefix("-") }?.let { it to !hidden }
        }.distinctBy { it.first }
        return read + kinds.filter { k -> read.none { it.first == k } }.map { it to true }
    }

    fun updateHomeCategories(categories: List<Pair<com.chethan616.clearpdf.ui.home.DeskFilter, Boolean>>) {
        homeCategories = categories
        appPrefs.edit().putString("homeCategories", categories.joinToString(",") { (k, on) -> if (on) k.name else "-" + k.name }).apply()
    }

    /** The chips the desk shows: All, then the shown categories in their order. */
    val homeChips: List<com.chethan616.clearpdf.ui.home.DeskFilter>
        get() = listOf(com.chethan616.clearpdf.ui.home.DeskFilter.All) + homeCategories.filter { it.second }.map { it.first }

    fun setNightMode(doc: OpenDocument, on: Boolean) {
        doc.controller.nightMode = on
        setNightModeDefault(on)
    }

    /** PDFs and documents use this choice as soon as they open, and the current reader follows it. */
    fun setNightModeDefault(on: Boolean) {
        nightModeDefaultState = on
        appPrefs.edit().putBoolean("nightMode", on).apply()
        prefsChanged++
        document?.controller?.nightMode = on
        // any open menu reads the page that just turned over (office and Markdown readers too)
        com.chethan616.clearpdf.ui.glass.BackdropTurns.bump(on)
    }

    fun openReadingMode(doc: OpenDocument) {
        if (doc.controller.tool != ViewerTool.None) leaveTool(doc)
        doc.readingMode = true
    }

    /** A tool tried in Reading Mode, for the dialog that says it needs another view. */
    var readingModeBlocked by mutableStateOf<ViewerTool?>(null)

    /** Keep the screen on while reading (Preferences; released after half an hour without a touch). */
    var keepScreenOn by mutableStateOf(appPrefs.getBoolean("keepScreenOn", false))
        private set

    fun updateKeepScreenOn(on: Boolean) {
        keepScreenOn = on
        appPrefs.edit().putBoolean("keepScreenOn", on).apply()
    }

    var pdfRecentsCards by mutableStateOf(appPrefs.getBoolean(PDF_RECENTS_CARDS, false))
        private set

    /** Apply the document task preference to future opens in all windows. */
    fun updatePdfRecentsCards(on: Boolean) {
        pdfRecentsCards = on
        appPrefs.edit().putBoolean(PDF_RECENTS_CARDS, on).apply()
    }

    /** Fixed window brightness in the reader, or null to let Android control it. */
    var readerBrightness by mutableStateOf(appPrefs.getFloat("readerBrightness", -1f).takeIf { it in 0.05f..1f })
        private set

    fun updateReaderBrightness(level: Float?) {
        readerBrightness = level?.takeIf { it.isFinite() }?.coerceIn(0.05f, 1f)
        appPrefs.edit().putFloat("readerBrightness", readerBrightness ?: -1f).apply()
    }

    /**
     * Preferences ▸ Reading (#29): the button beside More opens another file, and holding it shares.
     * Off, as it comes: that button is Share.
     */
    var openButtonInViewer by mutableStateOf(appPrefs.getBoolean("openButtonInViewer", false))
        private set

    fun updateOpenButtonInViewer(on: Boolean) {
        openButtonInViewer = on
        appPrefs.edit().putBoolean("openButtonInViewer", on).apply()
    }

    /** The viewer's Open button: pick another file from Android. */
    fun openAnother(doc: OpenDocument) {
        if (doc.controller.tool != ViewerTool.None) leaveTool(doc)
        pickFiles(FilePickKind.Open)
    }

    /** The viewer's keyboard shortcuts (Preferences; off until turned on, as the reference has them). */
    var keyboardShortcuts by mutableStateOf(appPrefs.getBoolean("keyboardShortcuts", false))
        private set

    fun updateKeyboardShortcuts(on: Boolean) {
        keyboardShortcuts = on
        appPrefs.edit().putBoolean("keyboardShortcuts", on).apply()
    }

    /** The app's theme (Preferences ▸ Theme): the system's, or always light or dark. */
    var theme by mutableStateOf(runCatching { ThemeChoice.valueOf(appPrefs.getString("theme", "System") ?: "System") }.getOrDefault(ThemeChoice.System))
        private set

    fun setThemeChoice(t: ThemeChoice) {
        theme = t
        appPrefs.edit().putString("theme", t.name).apply()
    }

    /** Whether the app uses solid surfaces in the current app theme. */
    var cleanAppearance by mutableStateOf(com.chethan616.clearpdf.ui.theme.savedCleanAppearance(app))
        private set

    fun updateCleanAppearance(clean: Boolean) {
        cleanAppearance = clean
        appPrefs.edit().putBoolean("cleanAppearance", clean).apply()
        com.chethan616.clearpdf.widget.Widgets.refreshAll(getApplication())
        com.chethan616.clearpdf.widget.Widgets.refreshRecent(this, force = true)
    }

    /**
     * Extra Features ▸ the status bar in documents: shown with the viewer's bars, and the page uses the
     * whole screen when they hide (off: the reference's black band where the camera is).
     */
    var statusBarInDocuments by mutableStateOf(appPrefs.getBoolean("statusBarInDocuments", false))
        private set

    fun updateStatusBarInDocuments(on: Boolean) {
        statusBarInDocuments = on
        appPrefs.edit().putBoolean("statusBarInDocuments", on).apply()
    }

    /**
     * Extra Features ▸ the number of search results: Find shows which result is on screen and how
     * many there are, "3 of 12" (#39; the reference's page view shows no count).
     */
    var searchCount by mutableStateOf(appPrefs.getBoolean("searchCount", false))
        private set

    fun updateSearchCount(on: Boolean) {
        searchCount = on
        appPrefs.edit().putBoolean("searchCount", on).apply()
    }

    // ---- Reading the document ---------------------------------------------------------------

    suspend fun outline(doc: OpenDocument) = engine?.let { e -> runCatching { e.command { outline(doc.id) } }.getOrNull() }.orEmpty()

    suspend fun attachments(doc: OpenDocument) = engine?.let { e -> runCatching { e.command { attachments(doc.id) } }.getOrNull() }.orEmpty()

    suspend fun comments(doc: OpenDocument) = engine?.let { e -> runCatching { e.command { comments(doc.id) } }.getOrNull() }.orEmpty()

    /** Open an embedded file: a PDF in the viewer, anything else in another app. */
    fun openAttachment(doc: OpenDocument, name: String) {
        val eng = engine ?: return
        viewModelScope.launch {
            try {
                val list = eng.command { attachments(doc.id) }
                val index = list.indexOfFirst { it.name == name }.takeIf { it >= 0 } ?: return@launch
                val dir = File(getApplication<Application>().cacheDir, "attachments/${System.nanoTime()}").apply { mkdirs() }
                val out = File(dir, DocumentFiles.safeName(name).let { if (name.lowercase().endsWith(".pdf")) it else name.replace(Regex("[\\\\/:*?\"<>|]"), "_") })
                eng.command { saveAttachment(doc.id, index.toUInt(), out.absolutePath) }
                if (out.name.lowercase().endsWith(".pdf")) {
                    open(Uri.fromFile(out))
                } else {
                    val uri = files.shareable(out, out.name)
                    val type = android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(out.extension.lowercase()) ?: "*/*"
                    intents.trySend(Intent.createChooser(Intent(Intent.ACTION_VIEW).setDataAndType(uri, type).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), null))
                }
            } catch (e: Exception) {
                tell(e.userMessage)
            }
        }
    }

    // ---- Comments ----------------------------------------------------------------------------

    /** A note being written (Comment tool, or Add comment on a selection). */
    var notePrompt by mutableStateOf<NotePrompt?>(null)

    /** Free text being typed (Text tool). */
    var textPrompt by mutableStateOf<TextPrompt?>(null)

    /** A reply being written to a comment. */
    var replyPrompt by mutableStateOf<ReplyPrompt?>(null)

    private val author: String? get() = toolPrefs.author.ifBlank { null }

    /** Mark text with [markup]: [rects] (points, one per line) on [page]. */
    fun addMarkup(doc: OpenDocument, markup: TextMarkup, page: Int, rects: List<FloatArray>, color: androidx.compose.ui.graphics.Color, opacity: Float, contents: String? = null) {
        val quads = rects.map { r -> listOf(r[0], r[1], r[2], r[1], r[0], r[3], r[2], r[3]).map { it.toDouble() } }
        runTool(
            doc, "comment_add",
            mapOf(
                "page" to page + 1, "type" to markup.engineType, "quads" to quads,
                "color" to color.hex(), "opacity" to opacity.toDouble(), "author" to author, "contents" to contents,
            ),
        )
    }

    /** Post a note at [at] (or, for a selection, a highlight carrying the note). */
    fun postNote(prompt: NotePrompt, text: String) {
        notePrompt = null
        val doc = prompt.doc
        val sel = prompt.selection
        if (sel != null) {
            addMarkup(doc, TextMarkup.Highlight, sel.range.page.toInt(), sel.rects, toolPrefs.color(StyledTool.Highlight), toolPrefs.opacity(StyledTool.Highlight), text)
            doc.selection.clear()
            return
        }
        val at = prompt.at ?: return
        runTool(
            doc, "comment_add",
            mapOf(
                "page" to at.page + 1, "type" to "note", "at" to listOf(at.x.toDouble(), at.y.toDouble()),
                "contents" to text, "color" to toolPrefs.color(StyledTool.Note).hex(), "author" to author,
            ),
        )
    }

    /** Place typed text at the prompt's point, in the Text tool's colour and size. */
    fun postText(prompt: TextPrompt, text: String) {
        textPrompt = null
        if (text.isBlank()) return
        val at = prompt.at
        val size = toolPrefs.textSize
        val page = prompt.doc.info.pages.getOrNull(at.page) ?: return
        // as the reference: lines that wrap where the page ends become real line breaks, and the box
        // is as wide as its longest line (measured as the engine draws it, so it doesn't wrap again)
        val (lines, width, height) = FreeTextLayout.layout(text, size, (page.width - at.x - 6f).coerceAtLeast(size * 4))
        val wrapped = lines.joinToString("\n")
        val x1 = (at.x + width).coerceAtMost(page.width)
        val y1 = (at.y + height).coerceAtMost(page.height)
        runTool(
            prompt.doc, "comment_add",
            mapOf(
                "page" to at.page + 1, "type" to "textbox", "rect" to listOf(at.x, at.y, x1, y1).map { it.toDouble() },
                "contents" to wrapped, "color" to toolPrefs.color(StyledTool.FreeText).hex(), "font_size" to size.toDouble(), "author" to author,
            ),
        )
    }

    // ---- Voice comments ----------------------------------------------------------------------

    /** A voice comment being recorded where the page was tapped. */
    var voicePrompt by mutableStateOf<VoicePrompt?>(null)

    /** Asks the activity for the microphone. */
    val micRequests = Channel<Unit>(Channel.CONFLATED)

    /** The microphone was refused before: explain, and offer the app's settings. */
    var micRationale by mutableStateOf(false)
    private var pendingVoice: VoicePrompt? = null

    /** Record a voice comment at [at], once the microphone is allowed. */
    fun startVoice(doc: OpenDocument, at: PagePoint) {
        val app = getApplication<Application>()
        if (app.cacheDir.usableSpace < 60L * 1024 * 1024) {
            tell(text(R.string.msg_voice_no_storage))
            return
        }
        val prompt = VoicePrompt(doc, at)
        if (androidx.core.content.ContextCompat.checkSelfPermission(app, android.Manifest.permission.RECORD_AUDIO) == android.content.pm.PackageManager.PERMISSION_GRANTED) {
            voicePrompt = prompt
        } else {
            pendingVoice = prompt
            micRequests.trySend(Unit)
        }
    }

    /** The answer to the microphone request. */
    fun onMicPermission(granted: Boolean) {
        val p = pendingVoice
        pendingVoice = null
        val m = pendingMic
        pendingMic = null
        when {
            !granted -> tell(text(R.string.msg_voice_no_mic))
            p != null -> voicePrompt = p
            m != null -> m()
        }
    }

    fun dismissMicRationale(openSettings: Boolean) {
        micRationale = false
        pendingVoice = null
        if (openSettings) {
            val app = getApplication<Application>()
            intents.trySend(Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", app.packageName, null)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }

    /** A cache file for a new recording. */
    fun voiceFile(): File = File(getApplication<Application>().cacheDir, "voice-${System.nanoTime()}.wav")

    /** Post [file] (a WAV recording) as a voice comment at the prompt's point. */
    fun postVoice(prompt: VoicePrompt, file: File) {
        voicePrompt = null
        val at = prompt.at
        runTool(
            prompt.doc, "comment_add",
            mapOf(
                "page" to at.page + 1, "type" to "sound", "at" to listOf(at.x.toDouble(), at.y.toDouble()),
                "path" to file.absolutePath, "color" to toolPrefs.color(StyledTool.Note).hex(), "author" to author,
            ),
        ) { file.delete() }
    }

    /** Voice comment [c]'s recording as a WAV file to play, or null when it can't be read. */
    suspend fun voiceRecording(doc: OpenDocument, c: com.chethan616.clearpdf.core.CommentInfo): File? {
        val eng = engine ?: return null
        val f = File(getApplication<Application>().cacheDir, "voice-play.wav")
        return withContext(eng.commands) {
            runCatching { eng.session.saveSound(doc.id, c.page, c.index, f.absolutePath); f }.getOrNull()
        }
    }

    fun postReply(prompt: ReplyPrompt, text: String) {
        replyPrompt = null
        if (text.isBlank()) return
        runTool(prompt.doc, "comment_reply", mapOf("page" to prompt.comment.page.toInt() + 1, "index" to prompt.comment.index.toInt() + 1, "text" to text, "author" to author))
    }

    /** Put [text] on the clipboard (Android 13 and later confirm it themselves). */
    fun copyText(text: String) = copyText(text, R.string.msg_clip_comment)

    fun copyText(text: String, @androidx.annotation.StringRes label: Int) {
        val cm = getApplication<Application>().getSystemService(android.content.ClipboardManager::class.java)
        // the parameter `text` hides the text() function here: called by its full name
        cm?.setPrimaryClip(android.content.ClipData.newPlainText(com.chethan616.clearpdf.text(label), text))
        if (android.os.Build.VERSION.SDK_INT < 33) tell(com.chethan616.clearpdf.text(R.string.msg_copied))
    }

    /** Copy the selected text (when the document allows copying). */
    /**
     * The selected text handed to a translator the phone has (Google Translate, DeepL, a
     * dictionary…): the system's own list of apps that take text, so Artefact itself still asks
     * for no network access.
     */
    fun translateSelection(doc: OpenDocument) {
        if (!doc.info.allowsCopying) {
            tell(text(R.string.msg_copy_not_allowed))
            return
        }
        viewModelScope.launch {
            val picked = doc.selection.text()?.trim().orEmpty()
            if (picked.isEmpty()) return@launch
            // apps that process a piece of text (the selection toolbar's "Translate"), with the ones
            // that answer a plain translate request offered first
            val process = Intent(Intent.ACTION_PROCESS_TEXT).setType("text/plain")
                .putExtra(Intent.EXTRA_PROCESS_TEXT, picked).putExtra(Intent.EXTRA_PROCESS_TEXT_READONLY, true)
            val translate = Intent(Intent.ACTION_TRANSLATE).putExtra(Intent.EXTRA_TEXT, picked)
            intents.trySend(Intent.createChooser(process, text(R.string.viewer_translate)).putExtra(Intent.EXTRA_INITIAL_INTENTS, arrayOf(translate)))
            doc.selection.clear()
        }
    }

    fun copySelection(doc: OpenDocument) {
        if (!doc.info.allowsCopying) {
            tell(text(R.string.msg_copy_not_allowed))
            return
        }
        viewModelScope.launch {
            val text = doc.selection.text() ?: return@launch
            val cm = getApplication<Application>().getSystemService(android.content.ClipboardManager::class.java)
            cm?.setPrimaryClip(android.content.ClipData.newPlainText(com.chethan616.clearpdf.text(R.string.msg_clip_pdf_text), text))
            doc.selection.clear()
            if (android.os.Build.VERSION.SDK_INT < 33) tell(com.chethan616.clearpdf.text(R.string.msg_copied))
        }
    }

    // ---- Tool screens (Compress, Combine, Protect, Create, Crop, Recognize text, Scan, Redact, Organize) ----

    /** The full-screen tool over the app, if one is open. */
    var toolScreen by mutableStateOf<ToolScreen?>(null)

    /** The Pages screen is organizing (not just showing thumbnails). */
    var organizing by mutableStateOf(false)

    fun openCompress(doc: OpenDocument) { toolScreen = ToolScreen.Compress(doc) }
    fun openCombine(doc: OpenDocument?) {
        // like the reference, the open document is the first file
        if (doc != null && combineFiles.isEmpty()) {
            val uri = doc.source ?: Uri.fromFile(doc.file)
            combineFiles.add(PickedFile(uri, doc.name, doc.info.fileSize.toLong()))
        }
        toolScreen = ToolScreen.Combine(doc)
    }
    fun openProtect(doc: OpenDocument) { toolScreen = ToolScreen.Protect(doc) }
    /** Create PDF starts on its own page of sources (photos, files, a scan), as the reference's. */
    fun openCreate() { toolScreen = ToolScreen.Create }

    /** Create PDF opened straight on its text box (the Tools tab's Text to PDF). */
    var createTyping = false

    fun openCreateFromText() {
        createTyping = true
        toolScreen = ToolScreen.Create
    }
    fun openCrop(doc: OpenDocument) { toolScreen = ToolScreen.Crop(doc) }
    fun startScan() { toolScreen = ToolScreen.Scan }

    val importedOcr = ImportedOcr(getApplication())
    var ocrModels by mutableStateOf(importedOcr.installed())
        private set
    var ocrModel by mutableStateOf(ocrModels.find { it.code == appPrefs.getString("ocrModel", null) })
        private set
    fun selectOcrModel(model: SerbianModel?) {
        ocrModel = model
        appPrefs.edit().putString("ocrModel", model?.code).apply()
    }
    fun importOcrModel(uri: Uri) = viewModelScope.launch {
        try {
            val model = withContext(Dispatchers.IO) { importedOcr.import(uri) }
            ocrModels = importedOcr.installed()
            selectOcrModel(model)
        } catch (e: Exception) { tell(e.userMessage) }
    }
    fun removeOcrModel(model: SerbianModel) {
        if (importedOcr.remove(model)) {
            ocrModels = importedOcr.installed()
            if (model == ocrModel) selectOcrModel(null)
        }
    }

    var ocrLanguagePrompt by mutableStateOf<OpenDocument?>(null)
        private set

    fun recognizeText(doc: OpenDocument) {
        if (ocrModels.isEmpty()) runRecognition(doc, null) else ocrLanguagePrompt = doc
    }

    fun dismissOcrLanguage() { ocrLanguagePrompt = null }

    fun recognizeWithLanguage(model: SerbianModel?) {
        val doc = ocrLanguagePrompt ?: return
        dismissOcrLanguage()
        if (document?.id == doc.id) runRecognition(doc, model)
    }

    private fun runRecognition(doc: OpenDocument, selected: SerbianModel?) {
        val eng = engine ?: return
        viewModelScope.launch {
            if (selected != null) {
                busy = text(R.string.msg_busy_recognizing)
                try {
                    val count = importedOcr.recognize(eng, doc.id, selected)
                    refresh(doc)
                    if (count > 0uL) success = SuccessBanner(text(R.string.msg_ocr_done)) { undo(doc) }
                    else tell(text(R.string.msg_ocr_nothing))
                } catch (e: Exception) { tell(e.userMessage) }
                finally { busy = null }
                return@launch
            }
            busy = text(R.string.msg_busy_preparing_ocr)
            withContext(Dispatchers.IO) { runCatching { eng.prepareOcrModels(getApplication()) } }
            busy = null
            val status = runCatching { eng.tool("ocr_status") }.getOrNull()
            if (status?.optBoolean("available", false) != true) {
                tell(text(R.string.msg_ocr_not_installed))
                return@launch
            }
            busy = text(R.string.msg_busy_recognizing)
            try {
                val r = eng.tool("ocr_recognize", mapOf("doc" to doc.id))
                refresh(doc)
                val pages = r.optJSONArray("pages")
                val n = (0 until (pages?.length() ?: 0)).count { pages?.optJSONObject(it)?.has("skipped") == false }
                if (n > 0) {
                    success = SuccessBanner(text(R.string.msg_ocr_done)) { undo(doc) }
                } else {
                    tell(text(R.string.msg_ocr_nothing))
                }
            } catch (e: MobileException) {
                tell(e.userMessage)
            } finally {
                busy = null
            }
        }
    }

    /** A finished job's green banner over the viewer's bar, with Undo. */
    var success by mutableStateOf<SuccessBanner?>(null)

    /** A long-running job's message (a progress dialog over everything), or null. */
    var busy by mutableStateOf<String?>(null)

    // ---- Fill & Sign -------------------------------------------------------------------------

    /** The element a tap places. */
    var fillElement by mutableStateOf(com.chethan616.clearpdf.ui.viewer.FillElement.Text)

    /** Fill & Sign text waiting to be typed. */
    var fillTextPrompt by mutableStateOf<TextPrompt?>(null)

    val signatures = com.chethan616.clearpdf.ui.viewer.Signatures(app.filesDir)

    /** Bumped when a saved signature is cleared or replaced, so the panel redraws. */
    var signaturesChanged by mutableStateOf(0)

    /** A signature or initials being made. */
    var signaturePad by mutableStateOf<com.chethan616.clearpdf.ui.viewer.SignaturePad?>(null)

    /** A signature taken from an image (Image tab), before Done. */
    var importedSignature by mutableStateOf<android.graphics.Bitmap?>(null)

    /** Place [element] at [at] on its page. */
    fun placeFill(doc: OpenDocument, element: com.chethan616.clearpdf.ui.viewer.FillElement, at: PagePoint, text: String? = null) {
        if (element == FillElement.Box) {
            // a rounded box around what was tapped, in the Fill & Sign colour: drawn as one ink stroke
            val r = toolPrefs.fillTextSize
            runTool(doc, "comment_add", mapOf(
                "page" to at.page + 1, "type" to "ink",
                "strokes" to listOf(roundedBox(at.x, at.y, r * 4f, r * 2f, r * 0.6f)),
                "color" to androidx.compose.ui.graphics.Color(toolPrefs.fillColor).hex(), "width" to 1.5, "author" to author,
            ))
            return
        }
        val args = mutableMapOf<String, Any?>(
            "page" to at.page + 1, "type" to element.engineType, "at" to listOf(at.x.toDouble(), at.y.toDouble()), "author" to author,
        )
        when (element) {
            FillElement.Text -> args["text"] = text ?: return
            FillElement.Signature, FillElement.Initials -> args["path"] = signatures.fileFor(element == FillElement.Initials).absolutePath
            else -> Unit
        }
        runTool(doc, "fill_sign_add", args)
    }

    /** The outline of a [w] x [h] box with corners of radius [r], centred on ([cx], [cy]), as stroke points. */
    private fun roundedBox(cx: Float, cy: Float, w: Float, h: Float, r: Float): List<List<Double>> {
        val pts = mutableListOf<List<Double>>()
        val l = cx - w / 2f
        val t = cy - h / 2f
        val corners = listOf(Triple(l + w - r, t + r, -90f), Triple(l + w - r, t + h - r, 0f), Triple(l + r, t + h - r, 90f), Triple(l + r, t + r, 180f))
        for ((x, y, start) in corners) {
            for (k in 0..6) {
                val a = Math.toRadians((start + k * 15f).toDouble())
                pts += listOf(x + r * Math.cos(a), y + r * Math.sin(a))
            }
        }
        pts += pts.first()
        return pts
    }

    fun postFillText(prompt: TextPrompt, text: String) {
        fillTextPrompt = null
        if (text.isBlank()) return
        placeFill(prompt.doc, com.chethan616.clearpdf.ui.viewer.FillElement.Text, prompt.at, text)
    }

    /** A signature or initials was made: save it (if asked) and place it where the page was tapped. */
    fun finishSignature(pad: com.chethan616.clearpdf.ui.viewer.SignaturePad, bitmap: android.graphics.Bitmap, save: Boolean) {
        signaturePad = null
        importedSignature = null
        viewModelScope.launch {
            val target = if (save) signatures.fileFor(pad.initials) else File(getApplication<Application>().cacheDir, "sign-${System.nanoTime()}.png")
            withContext(Dispatchers.IO) { target.outputStream().use { bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) } }
            signaturesChanged++
                // placed where the page was tapped on a form: taps go back to filling its fields
                fillElement = if (pad.at != null && (pad.doc?.info?.fields ?: 0u) != 0u) FillElement.Text
                    else if (pad.initials) FillElement.Initials else FillElement.Signature
            val doc = pad.doc
            val at = pad.at
            if (doc != null && at != null) {
                runTool(doc, "fill_sign_add", mapOf(
                    "page" to at.page + 1, "type" to if (pad.initials) "initials" else "signature",
                    "at" to listOf(at.x.toDouble(), at.y.toDouble()), "path" to target.absolutePath, "author" to author,
                ))
            } else {
                tell(text(if (pad.initials) R.string.msg_place_initials else R.string.msg_place_signature))
            }
        }
    }

    /** An image chosen for a signature: made transparent where it is near white, then shown on the pad. */
    fun importSignatureImage(uri: Uri?, photo: File? = null) {
        if (uri == null) return
        viewModelScope.launch {
            importedSignature = withContext(Dispatchers.IO) {
                runCatching {
                    var src = getApplication<Application>().contentResolver.openInputStream(uri).use { android.graphics.BitmapFactory.decodeStream(it) } ?: return@runCatching null
                    if (photo != null) src = rotateForExif(photo, src)
                    val scale = minOf(1f, 1600f / maxOf(src.width, src.height))
                    val bmp = android.graphics.Bitmap.createScaledBitmap(src, (src.width * scale).toInt().coerceAtLeast(1), (src.height * scale).toInt().coerceAtLeast(1), true)
                        .copy(android.graphics.Bitmap.Config.ARGB_8888, true)
                    signatureFromPaper(bmp)
                }.getOrNull()
            }
            photo?.delete()
            if (importedSignature == null) tell(text(R.string.msg_image_unreadable))
        }
    }

    /**
     * Ink lifted off paper: transparent where the paper is, the ink kept, cropped to it. The paper's
     * brightness is read around every spot (a photo's paper is lit unevenly, greyer in a shadow or a
     * corner), so a shaded sheet comes out as clean as a scan (#186); null when there's no ink.
     */
    private fun signatureFromPaper(bmp: android.graphics.Bitmap): android.graphics.Bitmap? {
        val w = bmp.width
        val h = bmp.height
        val px = IntArray(w * h)
        bmp.getPixels(px, 0, w, 0, 0, w, h)
        val lum = IntArray(px.size) { val p = px[it]; (((p shr 16) and 0xFF) * 3 + ((p shr 8) and 0xFF) * 6 + (p and 0xFF)) / 10 }
        // the paper's level per cell: a bright percentile of the cell (ink is the dark minority)
        val cell = maxOf(16, maxOf(w, h) / 24)
        val cw = (w + cell - 1) / cell
        val chh = (h + cell - 1) / cell
        val level = FloatArray(cw * chh)
        val hist = IntArray(256)
        for (cy in 0 until chh) for (cx in 0 until cw) {
            hist.fill(0)
            var n = 0
            for (y in cy * cell until minOf(h, (cy + 1) * cell)) for (x in cx * cell until minOf(w, (cx + 1) * cell)) { hist[lum[y * w + x]]++; n++ }
            var acc = 0
            var v = 255
            while (v > 0) { acc += hist[v]; if (acc >= n * 0.2f) break; v-- }
            level[cy * cw + cx] = v.toFloat()
        }
        var minX = w; var minY = h; var maxX = -1; var maxY = -1
        for (y in 0 until h) {
            // the paper's level here, blended between the cells' centres
            val fy = ((y + 0.5f) / cell - 0.5f).coerceIn(0f, (chh - 1).toFloat())
            val y0 = fy.toInt(); val y1 = minOf(y0 + 1, chh - 1); val ty = fy - y0
            for (x in 0 until w) {
                val fx = ((x + 0.5f) / cell - 0.5f).coerceIn(0f, (cw - 1).toFloat())
                val x0 = fx.toInt(); val x1 = minOf(x0 + 1, cw - 1); val tx = fx - x0
                val top = level[y0 * cw + x0] * (1 - tx) + level[y0 * cw + x1] * tx
                val bottom = level[y1 * cw + x0] * (1 - tx) + level[y1 * cw + x1] * tx
                val paper = top * (1 - ty) + bottom * ty
                val i = y * w + x
                val dark = paper - lum[i]
                // a little under the paper is grain or shadow; well under it is ink, kept at full strength
                val a = ((dark - paper * 0.12f) * 255f / (paper * 0.28f).coerceAtLeast(12f)).toInt().coerceIn(0, 255)
                val p = px[i]
                px[i] = (a shl 24) or (p and 0xFFFFFF)
                if (a > 60) {
                    if (x < minX) minX = x; if (x > maxX) maxX = x
                    if (y < minY) minY = y; if (y > maxY) maxY = y
                }
            }
        }
        if (maxX < 0) return null
        bmp.setPixels(px, 0, w, 0, 0, w, h)
        val pad = maxOf(4, cell / 4)
        val l = (minX - pad).coerceAtLeast(0); val t = (minY - pad).coerceAtLeast(0)
        val r = (maxX + pad).coerceAtMost(w - 1); val b = (maxY + pad).coerceAtMost(h - 1)
        return android.graphics.Bitmap.createBitmap(bmp, l, t, r - l + 1, b - t + 1)
    }

    // ---- Digital signatures: signing with a digital ID, and what a document's signatures say ----

    /** The digital IDs the reader added or made (lazy: the engine's start may need them first). */
    val digitalIds by lazy { com.chethan616.clearpdf.engine.DigitalIds(app.filesDir) }

    /** The signers the reader chose to trust, given to the engine when it starts. */
    val trustedCerts by lazy { com.chethan616.clearpdf.engine.TrustedCertificates(app.filesDir) }

    /** The document a digital signature's box is being drawn on (Sign ▸ Sign with a digital ID). */
    var certPlacing by mutableStateOf<OpenDocument?>(null)

    /** Sign with a digital ID, open for where the signature goes. */
    var certSign by mutableStateOf<com.chethan616.clearpdf.ui.viewer.CertTarget?>(null)

    /** Why the last signing failed (a wrong password), shown on the Sign screen. */
    var certSignError by mutableStateOf<String?>(null)

    /** The digital ID chosen on the Sign screen. */
    var chosenId by mutableStateOf<com.chethan616.clearpdf.engine.DigitalId?>(null)

    /** A picked digital ID file, waiting for its password. */
    var idImport by mutableStateOf<com.chethan616.clearpdf.ui.viewer.IdImport?>(null)
        private set

    /** Create a digital ID is open. */
    var idCreate by mutableStateOf(false)

    /** An empty signature field was tapped: draw a signature there, or sign it with a digital ID. */
    var signFieldChoice by mutableStateOf<Pair<OpenDocument, com.chethan616.clearpdf.core.WidgetInfo>?>(null)

    /** Draw the box for a new digital signature on [doc], in Fill & Sign. */
    fun startCertPlacing(doc: OpenDocument) {
        if (!doc.info.readOnlyReason.isNullOrEmpty()) {
            tell(text(R.string.msg_sign_read_only))
            return
        }
        if (doc.controller.tool != ViewerTool.FillSign) enterTool(doc, ViewerTool.FillSign)
        doc.controller.signPanel = false
        selectedFill = null
        certPlacing = doc
    }

    /** The box was drawn: on to choosing the ID. */
    fun placeCert(doc: OpenDocument, page: Int, rect: FloatArray) {
        certPlacing = null
        openCertSign(com.chethan616.clearpdf.ui.viewer.CertTarget(doc, null, page, rect))
    }

    fun signFieldWithId(doc: OpenDocument, w: com.chethan616.clearpdf.core.WidgetInfo) {
        if (!doc.info.readOnlyReason.isNullOrEmpty()) {
            tell(text(R.string.sign_read_only_document))
            return
        }
        openCertSign(com.chethan616.clearpdf.ui.viewer.CertTarget(doc, w.field, w.page.toInt(), null))
    }

    /** A drawn (Fill & Sign) signature in signature field [w], as a tap on it did before digital IDs. */
    fun drawSignatureInField(doc: OpenDocument, w: com.chethan616.clearpdf.core.WidgetInfo) {
        signaturePad = com.chethan616.clearpdf.ui.viewer.SignaturePad(false, doc, PagePoint(w.page.toInt(), (w.rect[0] + w.rect[2]) / 2f - 40f, (w.rect[1] + w.rect[3]) / 2f - 10f))
    }

    private fun openCertSign(t: com.chethan616.clearpdf.ui.viewer.CertTarget) {
        certSignError = null
        val ids = digitalIds.all
        if (chosenId !in ids) chosenId = ids.lastOrNull()
        certSign = t
    }

    fun pickDigitalId() = pickFiles(FilePickKind.DigitalId)

    /** The digital ID file's password: add it (when the password opens it), or give up (null). */
    fun answerIdImport(password: String?) {
        val imp = idImport ?: return
        idImport = null
        if (password == null) {
            imp.file.delete()
            return
        }
        viewModelScope.launch {
            try {
                val info = withContext(Dispatchers.IO) { com.chethan616.clearpdf.core.digitalIdInfo(imp.file.absolutePath, password) }
                val problem = info.problem
                if (problem != null) {
                    imp.file.delete()
                    tell(text(R.string.msg_id_cannot_sign, problem))
                    return@launch
                }
                val id = withContext(Dispatchers.IO) { digitalIds.add(imp.file, info) }
                imp.file.delete()
                chosenId = id
                tell(text(R.string.msg_id_added, id.name))
            } catch (e: MobileException.WrongPassword) {
                idImport = com.chethan616.clearpdf.ui.viewer.IdImport(imp.file, imp.name, wrong = true)
            } catch (e: MobileException) {
                imp.file.delete()
                tell(text(R.string.msg_id_unusable, e.userMessage))
            }
        }
    }

    /** Make a self-signed digital ID (2048-bit RSA, valid 5 years) and choose it. */
    fun createDigitalId(name: String, email: String, organization: String, password: String) {
        val eng = engine ?: return
        viewModelScope.launch {
            busy = text(R.string.msg_busy_creating_id)
            val tmp = File(getApplication<Application>().cacheDir, "new-id-${System.nanoTime()}.p12")
            try {
                eng.tool("sign_id_create", mapOf(
                    "name" to name.trim(), "email" to email.trim().ifEmpty { null }, "organization" to organization.trim().ifEmpty { null },
                    "password" to password, "path" to tmp.absolutePath,
                ))
                val info = withContext(Dispatchers.IO) { com.chethan616.clearpdf.core.digitalIdInfo(tmp.absolutePath, password) }
                chosenId = withContext(Dispatchers.IO) { digitalIds.add(tmp, info) }
                idCreate = false
                tell(text(R.string.msg_id_created))
            } catch (e: MobileException) {
                tell(toolMessage(e, "sign_id_create"))
            } finally {
                tmp.delete()
                busy = null
            }
        }
    }

    fun removeDigitalId(id: com.chethan616.clearpdf.engine.DigitalId) {
        digitalIds.remove(id)
        if (chosenId == id) chosenId = digitalIds.all.lastOrNull()
    }

    /**
     * Sign [t]'s document with [id]: the engine signs it as it is now (with any changes not yet
     * saved) and the signed file replaces the working copy, then goes back where it came from.
     */
    fun signWithId(
        t: com.chethan616.clearpdf.ui.viewer.CertTarget,
        id: com.chethan616.clearpdf.engine.DigitalId,
        password: String,
        look: com.chethan616.clearpdf.ui.viewer.CertLook,
        reason: String,
        location: String,
    ) {
        val eng = engine ?: return
        val doc = t.doc
        viewModelScope.launch {
            busy = text(R.string.msg_busy_signing)
            try {
                val args = mutableMapOf<String, Any?>(
                    "doc" to doc.id, "id" to id.file.absolutePath, "password" to password, "out" to doc.file.absolutePath,
                    "reason" to reason.trim().ifEmpty { null }, "location" to location.trim().ifEmpty { null },
                )
                if (t.field != null) {
                    args["field"] = t.field
                } else {
                    args["page"] = t.page + 1
                    args["rect"] = t.rect?.map { it.toDouble() }
                }
                when (look) {
                    com.chethan616.clearpdf.ui.viewer.CertLook.Name -> Unit
                    com.chethan616.clearpdf.ui.viewer.CertLook.Typed -> args["graphic"] = mapOf("text" to id.name)
                    com.chethan616.clearpdf.ui.viewer.CertLook.Drawn -> args["graphic"] = mapOf("image" to signatures.signature.absolutePath)
                }
                eng.tool("sign_document", args)
                certSign = null
                certSignError = null
                if (doc.controller.tool == ViewerTool.FillSign) leaveTool(doc)
                refresh(doc)
                // the working copy is signed; the original gets it now, or a copy does
                doc.notWrittenBack = true
                if (save(doc, quiet = true)) {
                    tell(text(R.string.msg_signed_saved))
                } else {
                    tell(text(R.string.msg_signed_not_saved, doc.name), text(R.string.common_save_copy)) { saveCopyAs(doc) }
                }
            } catch (e: MobileException) {
                val m = toolMessage(e, "sign_document")
                certSignError = if (m.contains("password is incorrect", ignoreCase = true)) text(R.string.common_wrong_password) else m
            } finally {
                busy = null
            }
        }
    }

    /** A tool's refusal without the tool's name in front, as a sentence. */
    private fun toolMessage(e: Throwable, tool: String): String =
        e.userMessage.removePrefix("$tool: ").replaceFirstChar { it.uppercase() }.let { if (it.lastOrNull()?.isLetterOrDigit() == true) "$it." else it }

    /** What the document's signatures say (only asked for when it has signatures or signature fields). */
    private suspend fun loadSignatures(eng: Engine, doc: OpenDocument) {
        if (!doc.info.signed && doc.widgets.none { it.kind == "signature" }) {
            doc.signatures = emptyList()
            return
        }
        doc.signatures = runCatching { com.chethan616.clearpdf.ui.viewer.parseSignatures(eng.tool("sign_list", mapOf("doc" to doc.id))) }.getOrDefault(emptyList())
    }

    /** On opening a signed document: whether its signatures hold, with the details a tap away. */
    private fun announceSignatures(doc: OpenDocument) {
        val signed = doc.signatures.filter { it.signed }
        if (signed.isEmpty()) return
        val one = signed.singleOrNull()
        // the local `text` hides the text() function here: called by its full name
        val text = when {
            signed.any { it.status == "invalid" } -> com.chethan616.clearpdf.text(if (one != null) R.string.msg_sig_invalid else R.string.msg_sig_some_invalid)
            signed.all { it.status == "valid" } -> if (one != null) {
                one.signer?.let { com.chethan616.clearpdf.text(R.string.msg_sig_valid, it) } ?: com.chethan616.clearpdf.text(R.string.msg_sig_valid_unknown)
            } else {
                plural(R.plurals.msg_sig_all_valid, signed.size, signed.size)
            }
            one != null -> one.signer?.let { com.chethan616.clearpdf.text(R.string.msg_sig_unverified, it) } ?: com.chethan616.clearpdf.text(R.string.msg_sig_unverified_unknown)
            else -> com.chethan616.clearpdf.text(R.string.msg_sig_some_unverified)
        }
        tell(text, com.chethan616.clearpdf.text(R.string.msg_sig_details)) { doc.controller.sheet = com.chethan616.clearpdf.ui.viewer.ViewerSheet.Signatures }
    }

    /** Show signature [s] on its page, flashing its box. */
    fun showSignature(doc: OpenDocument, s: com.chethan616.clearpdf.ui.viewer.SignatureEntry) {
        val page = s.page ?: return
        val rect = s.rect ?: return
        doc.viewer.goToPage(page, (rect[1] - 60f).coerceAtLeast(0f))
        viewModelScope.launch {
            delay(250)
            doc.linkFlash = LinkFlash(page, rect)
            delay(600)
            doc.linkFlash = null
        }
    }

    /** Trust the certificate that made signature [s], on this device: signatures by it then validate. */
    fun trustSigner(doc: OpenDocument, s: com.chethan616.clearpdf.ui.viewer.SignatureEntry) {
        val eng = engine ?: return
        val sha = s.cert?.sha256 ?: return
        viewModelScope.launch {
            try {
                val der = eng.command { signerCertificate(doc.id, s.field) } ?: return@launch
                withContext(Dispatchers.IO) { trustedCerts.add(der, sha) }
                applyTrust(eng)
                loadSignatures(eng, doc)
                tell(s.signer?.let { text(R.string.msg_signer_trusted, it) } ?: text(R.string.msg_signer_trusted_unknown))
            } catch (e: MobileException) {
                tell(e.userMessage)
            }
        }
    }

    fun untrustSigner(doc: OpenDocument, s: com.chethan616.clearpdf.ui.viewer.SignatureEntry) {
        val eng = engine ?: return
        val sha = s.cert?.sha256 ?: return
        viewModelScope.launch {
            withContext(Dispatchers.IO) { trustedCerts.remove(sha) }
            runCatching { applyTrust(eng) }
            loadSignatures(eng, doc)
        }
    }

    /** Give the engine the trusted signers' certificates (it revalidates open documents). */
    private suspend fun applyTrust(eng: Engine) {
        val paths = withContext(Dispatchers.IO) { trustedCerts.files().map { it.absolutePath } }
        eng.tool("sign_trust", mapOf("clear" to true, "paths" to paths))
        // The engine redraws trusted signature appearances under a new generation; refresh the
        // document so Compose/page caches request the new pixels and signature state.
        document?.let { refresh(it) }
    }

    // ---- Edit PDF ----------------------------------------------------------------------------

    var editMode by mutableStateOf(com.chethan616.clearpdf.ui.viewer.EditMode.Select)

    /** The paragraph tapped once (outlined), and the one open in the editor. */
    var editSelection by mutableStateOf<com.chethan616.clearpdf.ui.viewer.Paragraph?>(null)
    var editing by mutableStateOf<com.chethan616.clearpdf.ui.viewer.Paragraph?>(null)

    suspend fun loadParagraphs(doc: OpenDocument, page: Int) {
        val eng = engine ?: return
        if (doc.paragraphsGen != doc.info.generation.toLong()) {
            doc.paragraphs.clear()
            doc.paragraphsGen = doc.info.generation.toLong()
        }
        if (doc.paragraphs.containsKey(page)) return
        val r = runCatching { eng.tool("text_paragraphs", mapOf("doc" to doc.id, "page" to page + 1)) }.getOrNull() ?: return
        if (doc.paragraphsGen != doc.info.generation.toLong()) return
        val arr = r.optJSONArray("paragraphs") ?: return
        doc.paragraphs[page] = (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val rect = o.optJSONArray("rect") ?: return@mapNotNull null
            val font = o.optString("font")
            com.chethan616.clearpdf.ui.viewer.Paragraph(
                // the rows the source ended on purpose (a heading, a line of its own) stay their own
                // lines, so typing at the end never pulls them together (#144)
                page = page, number = o.optInt("paragraph"), text = o.optString("edit_text").ifEmpty { o.optString("text") },
                box = FloatArray(4) { k -> rect.optDouble(k).toFloat() }, font = font, size = o.optDouble("size", 12.0).toFloat(),
                bold = if (o.has("bold")) o.optBoolean("bold") else font.contains("Bold", true) || font.contains("Black", true) || font.contains("Heavy", true),
                italic = if (o.has("italic")) o.optBoolean("italic") else font.contains("Italic", true) || font.contains("Oblique", true),
                color = o.optString("color").takeIf { it.startsWith("#") },
                runs = styleRuns(o, o.optString("edit_text").ifEmpty { o.optString("text") }),
            )
        }
        if (document !== doc) return
        editSelection?.takeIf { it.page == page }?.let { sel -> editSelection = doc.paragraphs[page]?.firstOrNull { it.number == sel.number } }
        editing?.takeIf { it.page == page }?.let { sel -> editing = doc.paragraphs[page]?.firstOrNull { it.number == sel.number } }
    }

    /** A tap in Edit PDF: finish typing, place new text, or select the paragraph or picture under it. */
    fun editTap(doc: OpenDocument, at: PagePoint?) {
        editing?.let { commitInlineEdit(doc) }
        editImage = null
        if (at == null) {
            editSelection = null
            return
        }
        if (editMode == com.chethan616.clearpdf.ui.viewer.EditMode.AddText) {
            editMode = com.chethan616.clearpdf.ui.viewer.EditMode.Select
            editSelection = null
            addTextPrompt = TextPrompt(doc, at)
            return
        }
        if (editMode == com.chethan616.clearpdf.ui.viewer.EditMode.AddImage) {
            editMode = com.chethan616.clearpdf.ui.viewer.EditMode.Select
            editSelection = null
            addImageAt(doc, at)
            return
        }
        val hit = doc.paragraphs[at.page].orEmpty().firstOrNull { p -> at.x in (p.box[0] - 4)..(p.box[2] + 4) && at.y in (p.box[1] - 4)..(p.box[3] + 4) }
        editSelection = hit
        if (hit == null) selectImageAt(doc, at)
    }

    /** The picture selected in Edit PDF. */
    var editImage by mutableStateOf<com.chethan616.clearpdf.ui.viewer.EditImage?>(null)

    /** Formatting the engine doesn't report back, kept per paragraph (page to number) while editing. */
    val editFont = androidx.compose.runtime.mutableStateMapOf<Pair<Int, Int>, String>()
    val editAlign = androidx.compose.runtime.mutableStateMapOf<Pair<Int, Int>, String>()
    val editUnderline = androidx.compose.runtime.mutableStateMapOf<Pair<Int, Int>, Boolean>()

    /** Typing in a paragraph: whether it opened with everything selected, and the text so far. */
    var editSelectAll = false
    var editDraft: String? = null

    fun startInlineEdit(para: com.chethan616.clearpdf.ui.viewer.Paragraph, selectAll: Boolean) {
        editSelectAll = selectAll
        editDraft = para.text
        editSelection = para
        editing = para
    }

    /** Write the paragraph being typed in into the page (when it changed) and stop typing. */
    fun commitInlineEdit(doc: OpenDocument) {
        val para = editing ?: return
        val text = editDraft ?: para.text
        editing = null
        editDraft = null
        if (text != para.text) runTool(doc, "text_edit", mapOf("page" to para.page + 1, "paragraph" to para.number, "text" to text))
    }

    private fun paraArgs(para: com.chethan616.clearpdf.ui.viewer.Paragraph) = mapOf<String, Any?>("page" to para.page + 1, "paragraph" to para.number)

    /** Make [para] a list of [style] (or plain again), with any typing so far. */
    fun listParagraph(doc: OpenDocument, para: com.chethan616.clearpdf.ui.viewer.Paragraph, style: com.chethan616.clearpdf.ui.viewer.ListStyle) {
        val typing = editing != null && editing?.number == para.number && editing?.page == para.page
        val base = if (typing) editDraft ?: para.text else para.text
        val text = com.chethan616.clearpdf.ui.viewer.ListStyle.apply(base, style)
        if (text == base) return
        if (typing) editDraft = text
        runTool(doc, "text_edit", paraArgs(para) + ("text" to text))
    }

    /** A formatting change to [para], applied to the page at once (with any typing so far). */
    fun styleParagraph(doc: OpenDocument, para: com.chethan616.clearpdf.ui.viewer.Paragraph, style: Map<String, Any?>) {
        val typed = editDraft?.takeIf { editing != null && it != para.text }
        runTool(doc, "text_edit", paraArgs(para) + style + (if (typed != null) mapOf("text" to typed) else emptyMap()))
    }

    /** The part of the paragraph being typed in that is selected (null: none, or a bare caret). */
    var editRange by mutableStateOf<androidx.compose.ui.text.TextRange?>(null)

    /** The bold and italic words of the paragraph being typed in, following the typing (#127). */
    var editRuns by mutableStateOf<List<com.chethan616.clearpdf.ui.viewer.StyleRun>>(emptyList())

    /**
     * A paragraph's style runs from the engine (UTF-8 byte ranges of its editor text) as character
     * ranges of its text. The two differ only where rows break (a newline for a space); anything
     * else (a hyphen joined across rows) and the runs are left out rather than misplaced.
     */
    private fun styleRuns(o: org.json.JSONObject, text: String): List<com.chethan616.clearpdf.ui.viewer.StyleRun> {
        val arr = o.optJSONArray("runs") ?: return emptyList()
        if (arr.length() == 0) return emptyList()
        val editor = o.optString("editor_text")
        if (editor.replace('\n', ' ') != text.replace('\n', ' ')) return emptyList()
        // byte offset to character offset
        val total = editor.toByteArray(Charsets.UTF_8).size
        val charAt = IntArray(total + 1)
        var b = 0
        editor.forEachIndexed { i, ch ->
            val n = ch.toString().toByteArray(Charsets.UTF_8).size
            for (k in 0 until n) charAt[b + k] = i
            b += n
        }
        charAt[total] = editor.length
        return (0 until arr.length()).mapNotNull { i ->
            val r = arr.optJSONObject(i) ?: return@mapNotNull null
            val range = r.optJSONArray("range") ?: return@mapNotNull null
            val s = range.optInt(0).coerceIn(0, total)
            val e = range.optInt(1).coerceIn(s, total)
            com.chethan616.clearpdf.ui.viewer.StyleRun(charAt[s], charAt[e], r.optBoolean("bold"), r.optBoolean("italic"))
        }
    }

    /**
     * Bold (or, when they all are already, un-bold) only the words selected while reading (#127): the
     * paragraph under the selection is found, the selected words in it, and just those characters
     * change face; the rest of the paragraph keeps its own.
     */
    fun boldSelection(doc: OpenDocument, page: Int, rects: List<FloatArray>) {
        viewModelScope.launch {
            val picked = doc.selection.text()?.trim().orEmpty()
            doc.selection.clear()
            if (picked.isEmpty() || rects.isEmpty()) return@launch
            loadParagraphs(doc, page)
            val paras = doc.paragraphs[page].orEmpty()
            val r0 = rects.first()
            val cx = (r0[0] + r0[2]) / 2f
            val cy = (r0[1] + r0[3]) / 2f
            fun inside(p: com.chethan616.clearpdf.ui.viewer.Paragraph) = cx >= p.box[0] - 2f && cx <= p.box[2] + 2f && cy >= p.box[1] - 2f && cy <= p.box[3] + 2f
            // the selected words where they are in the paragraph (lines broken anywhere in between)
            val words = picked.split(Regex("\\s+")).filter { it.isNotEmpty() }
            val pattern = Regex(words.joinToString("\\s+") { Regex.escape(it) })
            val para = paras.filter(::inside).firstOrNull { pattern.containsMatchIn(it.text) }
                ?: paras.firstOrNull { pattern.containsMatchIn(it.text) }
            if (para == null) {
                tell(text(R.string.viewer_bold_not_found))
                return@launch
            }
            // the first place the words are in the paragraph
            val match = pattern.findAll(para.text).firstOrNull() ?: return@launch
            val range = androidx.compose.ui.text.TextRange(match.range.first, match.range.last + 1)
            editing = null
            editRuns = para.runs
            val bold = !rangeStyled(para, range)
            styleRange(doc, para, range, bold = bold, italic = rangeStyled(para, range, italic = true))
        }
    }

    /** Whether every character of [range] in [para] (as being typed) is bold (or, with [italic], slanted). */
    fun rangeStyled(para: com.chethan616.clearpdf.ui.viewer.Paragraph, range: androidx.compose.ui.text.TextRange, italic: Boolean = false): Boolean {
        val words = editDraft?.takeIf { editing != null } ?: para.text
        val chars = com.chethan616.clearpdf.ui.viewer.StyleRun.perChar(editRuns, words.length, para.bold, para.italic)
        val from = range.min.coerceIn(0, words.length)
        val to = range.max.coerceIn(from, words.length)
        if (from == to) return if (italic) para.italic else para.bold
        return (from until to).all { if (italic) chars[it].second else chars[it].first }
    }

    /**
     * Bold or slanted, only the words selected in the paragraph being typed in: the rest keeps its
     * face. The engine takes the selection as a byte range of the paragraph's text, in one of its
     * three built-in families (the paragraph's own kind: serif, monospaced, else sans).
     */
    fun styleRange(doc: OpenDocument, para: com.chethan616.clearpdf.ui.viewer.Paragraph, range: androidx.compose.ui.text.TextRange, bold: Boolean, italic: Boolean) {
        val words = editDraft?.takeIf { editing != null } ?: para.text
        val start = range.min.coerceIn(0, words.length)
        val end = range.max.coerceIn(start, words.length)
        if (start == end) return
        val bytes = { upTo: Int -> words.substring(0, upTo).toByteArray(Charsets.UTF_8).size }
        // In the text's own face unless a family was chosen for the paragraph: the engine takes the
        // page's own bold or italic of it, else draws the same glyphs stroked or slanted, so the
        // words keep their widths and the paragraph its rows (#158; a standard family re-wrapped it).
        val one = buildMap<String, Any?> {
            put("range", listOf(bytes(start), bytes(end)))
            editFont[para.page to para.number]?.let { put("font", it) }
            put("bold", bold)
            put("italic", italic)
        }
        // the editor shows it at once; the page follows from the engine
        val chars = com.chethan616.clearpdf.ui.viewer.StyleRun.perChar(editRuns, words.length, para.bold, para.italic)
        for (i in start until end) chars[i] = bold to italic
        editRuns = com.chethan616.clearpdf.ui.viewer.StyleRun.of(chars).ifEmpty {
            // all one style now, but maybe not the paragraph's own: say so explicitly
            if (chars.isNotEmpty() && chars[0] != (para.bold to para.italic)) listOf(com.chethan616.clearpdf.ui.viewer.StyleRun(0, chars.size, chars[0].first, chars[0].second)) else emptyList()
        }
        runTool(doc, "text_edit", paraArgs(para) + mapOf("text" to words, "ranges" to listOf(one)))
    }

    /** Move [para] by ([dx], [dy]) points (right and down on screen). */
    fun moveParagraph(doc: OpenDocument, para: com.chethan616.clearpdf.ui.viewer.Paragraph, dx: Float, dy: Float) {
        runTool(doc, "text_edit", paraArgs(para) + mapOf("dx" to dx.toDouble(), "dy" to -dy.toDouble()))
    }

    /** Rewrap [para] to [width] points, moving it [shift] points right first (dragged from the left). */
    fun resizeParagraph(doc: OpenDocument, para: com.chethan616.clearpdf.ui.viewer.Paragraph, width: Float, shift: Float) {
        val args = paraArgs(para) + ("width" to width.toDouble()) + (if (shift != 0f) mapOf("dx" to shift.toDouble()) else emptyMap())
        runTool(doc, "text_edit", args)
    }

    /** Delete a whole paragraph: a whole element, so it asks first (deleting its characters does not). */
    fun deleteParagraph(doc: OpenDocument, para: com.chethan616.clearpdf.ui.viewer.Paragraph) {
        ask(ConfirmRequest(
            title = text(R.string.confirm_delete_text),
            confirm = text(R.string.common_delete),
            dismiss = text(R.string.common_cancel),
            destructive = true,
            icon = LucideIcons.Trash2,
        )) {
            editSelection = null
            editing = null
            runTool(doc, "text_edit", paraArgs(para) + ("text" to ""))
        }
    }

    /** The page's colour just outside [para], for typing over it. */
    suspend fun paperColor(doc: OpenDocument, para: com.chethan616.clearpdf.ui.viewer.Paragraph): androidx.compose.ui.graphics.Color? {
        val eng = engine ?: return null
        val x = (para.box[0] - 4f).coerceAtLeast(0f).toInt().toUInt()
        val y = (para.box[1] - 4f).coerceAtLeast(0f).toInt().toUInt()
        val img = runCatching {
            withContext(eng.thumbnails) { eng.session.renderPage(doc.id, para.page.toUInt(), 1f, com.chethan616.clearpdf.core.TileRect(x, y, 2u, 2u)) }
        }.getOrNull() ?: return null
        val px = img.rgba
        if (px.size < 4) return null
        return androidx.compose.ui.graphics.Color(px[0].toInt() and 0xff, px[1].toInt() and 0xff, px[2].toInt() and 0xff)
    }

    private fun selectImageAt(doc: OpenDocument, at: PagePoint) {
        viewModelScope.launch { imageUnder(doc, at)?.let { editImage = it } }
    }

    /** The picture drawn under [at], topmost first, if any. */
    private suspend fun imageUnder(doc: OpenDocument, at: PagePoint): com.chethan616.clearpdf.ui.viewer.EditImage? {
        val eng = engine ?: return null
        val r = runCatching { eng.tool("page_images", mapOf("doc" to doc.id, "page" to at.page + 1)) }.getOrNull() ?: return null
        val arr = r.optJSONArray("images") ?: return null
        for (i in arr.length() - 1 downTo 0) {
            val o = arr.optJSONObject(i) ?: continue
            val rect = (o.optJSONArray("visible_rect") ?: o.optJSONArray("rect")) ?: continue
            val box = FloatArray(4) { k -> rect.optDouble(k).toFloat() }
            if (at.x in box[0]..box[2] && at.y in box[1]..box[3]) {
                val full = o.optJSONArray("rect") ?: rect
                return com.chethan616.clearpdf.ui.viewer.EditImage(at.page, o.optInt("image"), FloatArray(4) { k -> full.optDouble(k).toFloat() })
            }
        }
        return null
    }

    /** The menu a long press on an empty part of a page opens. */
    var pageMenu by mutableStateOf<com.chethan616.clearpdf.ui.viewer.PageMenu?>(null)

    /**
     * A long press where no word is: on a picture, Edit PDF with the picture selected (the
     * reference's picture menu leads to editing it); elsewhere, the page menu at that point.
     */
    fun longPressPage(doc: OpenDocument, at: PagePoint, screen: androidx.compose.ui.geometry.Offset) {
        val eng = engine ?: return
        viewModelScope.launch {
            val img = imageUnder(doc, at)
            if (img != null) {
                enterTool(doc, com.chethan616.clearpdf.ui.viewer.ViewerTool.Edit)
                if (doc.controller.tool == com.chethan616.clearpdf.ui.viewer.ViewerTool.Edit) editImage = img
                return@launch
            }
            val glyphs = runCatching { withContext(eng.commands) { eng.session.glyphCount(doc.id, at.page.toUInt()) } }.getOrDefault(1u)
            pageMenu = com.chethan616.clearpdf.ui.viewer.PageMenu(doc, at, screen, pageHasText = glyphs > 0u)
        }
    }

    /** Put [img] in [rect] (points): a move or a resize. */
    fun placeImage(doc: OpenDocument, img: com.chethan616.clearpdf.ui.viewer.EditImage, rect: FloatArray) {
        editImage = img.copy(rect = rect)
        runTool(doc, "image_edit", mapOf("page" to img.page + 1, "image" to img.number, "action" to "move", "rect" to rect.map { it.toDouble() }))
    }

    fun turnImage(doc: OpenDocument, img: com.chethan616.clearpdf.ui.viewer.EditImage, quarters: Int) {
        runTool(doc, "image_edit", mapOf("page" to img.page + 1, "image" to img.number, "action" to "rotate", "quarters" to quarters)) {
            // the turned picture keeps its centre; read its new box
            selectImageAt(doc, PagePoint(img.page, (img.rect[0] + img.rect[2]) / 2f, (img.rect[1] + img.rect[3]) / 2f))
        }
    }

    /** Delete a picture: a whole element, so it asks first, as a paragraph does. */
    fun deleteImage(doc: OpenDocument, img: com.chethan616.clearpdf.ui.viewer.EditImage) {
        ask(ConfirmRequest(
            title = text(R.string.confirm_delete_image),
            confirm = text(R.string.common_delete),
            dismiss = text(R.string.common_cancel),
            destructive = true,
            icon = LucideIcons.Trash2,
        )) {
            editImage = null
            runTool(doc, "image_edit", mapOf("page" to img.page + 1, "image" to img.number, "action" to "delete"))
        }
    }

    /** New page text being typed in Edit PDF (Add text). */
    var addTextPrompt by mutableStateOf<TextPrompt?>(null)

    fun postAddText(prompt: TextPrompt, text: String) {
        addTextPrompt = null
        if (text.isBlank()) return
        runTool(prompt.doc, "page_add_text", mapOf(
            "page" to prompt.at.page + 1, "text" to text, "at" to listOf(prompt.at.x.toDouble(), prompt.at.y.toDouble()),
            "size" to 12.0, "font" to "helvetica",
        ))
    }

    /** Add image: the activity picks a picture, then [addImage] places it on the current page. */
    val imagePicks = Channel<OpenDocument>(Channel.BUFFERED)
    private var imageFor: OpenDocument? = null

    /** Where the picture being picked goes (centred there); null: the current page as before. */
    private var imageAt: PagePoint? = null

    fun pickEditImage(doc: OpenDocument) {
        imageFor = doc
        imagePicks.trySend(doc)
    }

    /** Add image at a tapped point (Edit PDF's Add image mode, or the page menu): first, from where. */
    fun addImageAt(doc: OpenDocument, at: PagePoint) {
        imageSource = doc to at
    }

    /** Asking where the picture comes from (photos or the camera), as the reference's menu does. */
    var imageSource by mutableStateOf<Pair<OpenDocument, PagePoint>?>(null)

    fun addImageFrom(camera: Boolean) {
        val (doc, at) = imageSource ?: return
        imageSource = null
        imageAt = at
        if (!camera) {
            pickEditImage(doc)
            return
        }
        imageFor = doc
        val dir = File(getApplication<Application>().cacheDir, "camera").apply { mkdirs() }
        val f = File(dir, "image-${System.nanoTime()}.jpg")
        shotFile = f
        imageShot = true
        cameraShots.trySend(f)
    }

    /** The camera's photo is for Add image, not a scan. */
    private var imageShot = false

    fun addImage(uri: Uri?) {
        val doc = imageFor ?: return
        imageFor = null
        if (uri == null) return
        viewModelScope.launch {
            try {
                val name = files.displayName(uri).removeSuffix(".pdf")
                val f = File(getApplication<Application>().cacheDir, "image-${System.nanoTime()}-${name}")
                withContext(Dispatchers.IO) {
                    getApplication<Application>().contentResolver.openInputStream(uri).use { input ->
                        requireNotNull(input) { text(R.string.msg_picture_unreadable) }
                        f.outputStream().use { input.copyTo(it) }
                    }
                }
                if (name.lowercase().endsWith(".gif")) {
                    tell(text(R.string.msg_gif_not_supported))
                    return@launch
                }
                val eng = engine ?: return@launch
                val at = imageAt
                imageAt = null
                val args = mutableMapOf<String, Any?>("doc" to doc.id, "page" to (at?.page ?: doc.viewer.currentPage) + 1, "path" to f.absolutePath)
                // centred on the tapped point, a third of the page wide, kept on the page
                val page = at?.let { doc.info.pages.getOrNull(it.page) }
                val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
                android.graphics.BitmapFactory.decodeFile(f.absolutePath, bounds)
                if (at != null && page != null && bounds.outWidth > 0 && bounds.outHeight > 0) {
                    var w = page.width / 3f
                    var h = w * bounds.outHeight / bounds.outWidth
                    if (h > page.height / 2f) {
                        h = page.height / 2f
                        w = h * bounds.outWidth / bounds.outHeight
                    }
                    val x0 = (at.x - w / 2f).coerceIn(0f, (page.width - w).coerceAtLeast(0f))
                    val y0 = (at.y - h / 2f).coerceIn(0f, (page.height - h).coerceAtLeast(0f))
                    args["rect"] = listOf(x0, y0, x0 + w, y0 + h).map { it.toDouble() }
                }
                eng.tool("page_add_image", args)
                refresh(doc)
            } catch (e: Exception) {
                tell(e.userMessage)
            }
        }
    }

    // ---- Forms -------------------------------------------------------------------------------

    /** The field being filled in. */
    var fieldEdit by mutableStateOf<com.chethan616.clearpdf.ui.viewer.FieldEdit?>(null)

    /** The top bar's Reset and arrows while a text field is filled. */
    var fieldActions by mutableStateOf<com.chethan616.clearpdf.ui.viewer.FieldActions?>(null)

    /**
     * A tap at [at]: fill the form field there, if any (a check box or radio button toggles at
     * once). Returns whether there was one.
     */
    fun tapField(doc: OpenDocument, at: PagePoint?): Boolean {
        if (at == null || doc.widgets.isEmpty()) return false
        val w = doc.widgets.firstOrNull { w ->
            w.page.toInt() == at.page && w.rect.size == 4 && at.x in w.rect[0]..w.rect[2] && at.y in w.rect[1]..w.rect[3]
        } ?: return false
        if (w.readOnly) return true
        if (!doc.info.allowsFormFilling) {
            tell(text(R.string.msg_tool_blocked_security))
            return true
        }
        when (w.kind) {
            "checkbox" -> fillField(doc, w.field, !w.on)
            "radio" -> w.export?.let { fillField(doc, w.field, it) }
            "text", "combo", "list" -> fieldEdit = com.chethan616.clearpdf.ui.viewer.FieldEdit(doc, w)
            // a signed field shows its signature's details; an empty one offers a drawn or a digital signature
            "signature" -> if (doc.signatures.any { it.field == w.field && it.signed }) {
                doc.controller.sheet = com.chethan616.clearpdf.ui.viewer.ViewerSheet.Signatures
            } else {
                signFieldChoice = doc to w
            }
            "button" -> pressButton(doc, w)
            else -> return false
        }
        return true
    }

    /**
     * A form button: does what its release action says, as far as a reader does on a phone:
     * clear the form (or the fields it names), open a web address after asking, go to a page, or
     * run its script. Sending the form online isn't done.
     */
    private fun pressButton(doc: OpenDocument, w: com.chethan616.clearpdf.core.WidgetInfo) {
        val eng = engine ?: return
        viewModelScope.launch {
            val r = runCatching { eng.tool("form_actions", mapOf("doc" to doc.id, "field" to w.field)) }.getOrNull() ?: return@launch
            val acts = r.optJSONArray("actions") ?: return@launch
            val all = (0 until acts.length()).mapNotNull { acts.optJSONObject(it) }
            val act = all.firstOrNull { it.optString("trigger") == "mouse_up" } ?: all.firstOrNull() ?: return@launch
            when {
                act.has("reset") -> {
                    val names = act.optJSONArray("reset")?.let { a -> (0 until a.length()).map { a.optString(it) } }.orEmpty()
                    runTool(doc, "form_reset", if (names.isEmpty()) emptyMap() else mapOf("fields" to names)) { tell(text(R.string.msg_form_cleared)) }
                }
                act.has("url") -> linkPrompt = act.optString("url")
                act.has("page") -> doc.viewer.goToPage((act.optInt("page") - 1).coerceIn(0, doc.pageCount - 1))
                act.has("submit") -> tell(text(R.string.msg_button_submit))
                act.has("javascript") -> runTool(doc, "js_run", mapOf("field" to w.field, "script" to act.optString("javascript"))) { scriptOutput(doc, it) }
            }
        }
    }

    fun fillField(doc: OpenDocument, field: String, value: Any) {
        val eng = engine ?: return
        viewModelScope.launch {
            try {
                val r = eng.tool("form_fill", mapOf("doc" to doc.id, "values" to mapOf(field to value)))
                refresh(doc)
                scriptOutput(doc, r)
            } catch (e: MobileException) {
                // the field refused the value (its format, or its own script's check): said in a
                // dialog, in the form's own words
                showScriptAlert(e.userMessage)
            }
        }
    }

    /** What a form's scripts said (their alerts), shown one at a time. */
    val scriptAlerts = androidx.compose.runtime.mutableStateListOf<String>()

    private fun showScriptAlert(message: String) {
        // a script that alerts in a loop can't queue dialogs without end
        if (message.isNotBlank() && scriptAlerts.size < MAX_SCRIPT_ALERTS) scriptAlerts.add(message)
    }

    fun dismissScriptAlert() {
        if (scriptAlerts.isNotEmpty()) scriptAlerts.removeAt(0)
    }

    /**
     * What a form's scripts said and asked of the viewer, from a tool's result: alerts are shown, a
     * page is shown, a web address asks first and printing prints; sending the form online isn't done.
     */
    private fun scriptOutput(doc: OpenDocument, r: JSONObject) {
        // a script that failed: kept out of sight, as the reference keeps it, but in the log
        r.optString("error").takeIf { it.isNotEmpty() && it != "null" }?.let { android.util.Log.w("Artefact", "form script: $it") }
        r.optJSONArray("alerts")?.let { a -> for (i in 0 until a.length()) showScriptAlert(a.optString(i)) }
        val requests = r.optJSONArray("requests") ?: return
        for (i in 0 until requests.length()) {
            val q = requests.optJSONObject(i) ?: continue
            when {
                q.has("page") -> doc.viewer.goToPage((q.optInt("page") - 1).coerceIn(0, doc.pageCount - 1))
                q.has("url") -> linkPrompt = q.optString("url")
                q.has("print") -> print(doc)
                q.has("submit") -> tell(text(R.string.msg_button_submit))
            }
        }
    }

    /** Move to the next (or previous) fillable text or choice field in reading order. */
    fun nextField(doc: OpenDocument, from: com.chethan616.clearpdf.core.WidgetInfo, forward: Boolean) {
        val fillable = doc.widgets.filter { !it.readOnly && (it.kind == "text" || it.kind == "combo" || it.kind == "list") }
        val i = fillable.indexOfFirst { it.field == from.field && it.page == from.page && it.rect == from.rect }
        val next = fillable.getOrNull(if (forward) i + 1 else i - 1)
        fieldEdit = next?.let {
            if (it.page.toInt() != doc.viewer.currentPage) doc.viewer.goToPage(it.page.toInt(), (it.rect[1] - 60f).coerceAtLeast(0f))
            com.chethan616.clearpdf.ui.viewer.FieldEdit(doc, it)
        }
    }

    // ---- Tool jobs: each runs on the phone and saves its result into Downloads ---------------

    /** File pickers for the activity: what the files are for, the types, and whether several may be picked. */
    val filePicks = Channel<FilePickKind>(Channel.BUFFERED)

    /** Photos for Scan: the activity has the camera app write each into this file. */
    val cameraShots = Channel<File>(Channel.BUFFERED)

    /** The files gathered for Combine, in order. */
    val combineFiles = androidx.compose.runtime.mutableStateListOf<PickedFile>()

    /** The pages scanned so far. */
    val scanPages = androidx.compose.runtime.mutableStateListOf<ScanPage>()

    /** The scan's file name (without .pdf), set when its first page is taken and changeable before saving. */
    var scanName by mutableStateOf("")
    private var shotFile: File? = null
    private var retakeIndex: Int? = null

    // A scan Android closed the app in the middle of, while the camera app was in front, carries on
    // when the photo comes back (#38): what it needs is kept in the saved state, read when it's saved.
    private var scanRestoring: String? = null
    private val scanRestore: kotlinx.coroutines.Job? = saved.get<android.os.Bundle>(SCAN_STATE)?.getString(SCAN_STATE)?.let { text ->
        ScanSession.decode(text)?.let { restoreScan(text, it) }
    }

    init {
        saved.setSavedStateProvider(SCAN_STATE) {
            android.os.Bundle().apply { putString(SCAN_STATE, scanRestoring ?: scanSession()?.encode()) }
        }
    }

    /** The scan in progress (or the Add image photo being taken); null when there is none. */
    private fun scanSession(): ScanSession? {
        if (shotFile == null && scanPages.isEmpty()) return null
        return ScanSession(shotFile?.path, retakeIndex, imageShot, scanName, scanPages.map { ScanSession.Page(it.file.path, it.corners, it.found) })
    }

    private fun restoreScan(text: String, session: ScanSession): kotlinx.coroutines.Job {
        scanRestoring = text
        shotFile = session.shot?.let(::File)
        retakeIndex = session.retake
        imageShot = session.forImage
        scanName = session.name
        return viewModelScope.launch {
            val pages = withContext(Dispatchers.IO) {
                session.pages.mapNotNull { p -> File(p.path).let { f -> scanThumb(f)?.let { ScanPage(f, it, p.corners, p.found) } } }
            }
            scanPages.addAll(pages)
            scanRestoring = null
            // back on the Scan screen with its pages (with none, it would open the camera itself)
            if (pages.isNotEmpty() && toolScreen == null) toolScreen = ToolScreen.Scan
        }
    }

    /** A scanned photo, small and upright, for the Scan screen; null when it can't be read. */
    private fun scanThumb(f: File): androidx.compose.ui.graphics.ImageBitmap? {
        val opts = android.graphics.BitmapFactory.Options().apply { inSampleSize = 4 }
        return android.graphics.BitmapFactory.decodeFile(f.absolutePath, opts)?.let { rotateForExif(f, it) }?.asImageBitmap()
    }

    /**
     * What [page] will look like saved with [filter]: the same straightening and clean-up the save
     * runs (`page_enhance_camera`), on the page's quarter-size picture in a throwaway document, so it
     * takes a moment, not the seconds the full photo would. Null when it couldn't be made.
     */
    suspend fun scanPreview(page: com.chethan616.clearpdf.ui.ScanPage, filter: com.chethan616.clearpdf.ui.ScanFilter): androidx.compose.ui.graphics.ImageBitmap? {
        val eng = engine ?: return null
        return withContext(Dispatchers.IO) {
            runCatching {
                val src = File(getApplication<Application>().cacheDir, "camera/preview-${page.file.nameWithoutExtension}.jpg")
                if (!src.isFile) {
                    src.parentFile?.mkdirs()
                    src.outputStream().use { page.thumb.asAndroidBitmap().compress(android.graphics.Bitmap.CompressFormat.JPEG, 92, it) }
                }
                val id = eng.tool("doc_create", mapOf("from" to "images", "paths" to listOf(src.absolutePath), "name" to "Preview")).optLong("doc")
                try {
                    val size = eng.tool("doc_info", mapOf("doc" to id)).optJSONArray("pages")?.optJSONObject(0) ?: return@runCatching null
                    val (w, h) = size.optDouble("width") to size.optDouble("height")
                    if (!(filter == com.chethan616.clearpdf.ui.ScanFilter.Original && page.corners.contentEquals(com.chethan616.clearpdf.ui.ScanPage.WHOLE))) {
                        val corners = page.corners.mapIndexed { k, v -> v * if (k % 2 == 0) w else h }
                        eng.tool("page_enhance_camera", mapOf("doc" to id, "page" to 1, "corners" to corners, "mode" to filter.mode, "level" to filter.level))
                    }
                    val scale = (900.0 / maxOf(w, h)).toFloat().coerceIn(0.2f, 4f)
                    val img = withContext(eng.renders) { eng.session.renderPage(id.toULong(), 0u, scale, null) }
                    img.toBitmap().asImageBitmap()
                } finally {
                    runCatching { eng.tool("doc_close", mapOf("doc" to id, "discard_changes" to true)) }
                }
            }.getOrNull()
        }
    }

    /** Scan's pages go into this document at this (1-based) position instead of a new PDF. */
    var insertScanAt: Pair<OpenDocument, Int>? = null
    private var insertFileAt: Pair<OpenDocument, Int>? = null

    fun pickFiles(kind: FilePickKind) {
        filePicks.trySend(kind)
    }

    /** Files picked for [kind]. */
    fun onFilesPicked(kind: FilePickKind, uris: List<Uri>) {
        if (uris.isEmpty()) return
        when (kind) {
            FilePickKind.Combine -> viewModelScope.launch {
                val picked = withContext(Dispatchers.IO) { uris.map { u -> PickedFile(u, files.displayNameRaw(u), files.size(u)) } }
                combineFiles.addAll(picked.filter { p -> combineFiles.none { it.uri == p.uri } })
                if (toolScreen !is ToolScreen.Combine) toolScreen = ToolScreen.Combine(null)
            }
            FilePickKind.Create -> createFrom(uris)
            FilePickKind.Insert -> {
                val (doc, at) = insertFileAt ?: return
                insertFileAt = null
                viewModelScope.launch {
                    val f = withContext(Dispatchers.IO) { copyIn(uris.first()) }
                    runTool(doc, "page_insert_file", mapOf("path" to f.absolutePath, "at" to at)) { tell(text(R.string.msg_page_added)) }
                }
            }
            FilePickKind.PdfTab -> openForReading(uris.first(), asTab = true)
            FilePickKind.Open -> openForReading(uris.first())
            FilePickKind.DigitalId -> viewModelScope.launch {
                val uri = uris.first()
                val picked = withContext(Dispatchers.IO) { runCatching { copyIn(uri) }.getOrNull() }
                if (picked == null) tell(text(R.string.msg_that_file_unreadable))
                else idImport = com.chethan616.clearpdf.ui.viewer.IdImport(picked, picked.name, wrong = false)
            }
        }
    }

    fun pickInsertFile(doc: OpenDocument, at: Int) {
        insertFileAt = doc to at
        pickFiles(FilePickKind.Insert)
    }

    /** A copy of a picked file in the app's cache, under its own name. */
    private fun copyIn(uri: Uri): File {
        val dir = File(getApplication<Application>().cacheDir, "picked/${System.nanoTime()}").apply { mkdirs() }
        val out = File(dir, files.displayNameRaw(uri))
        getApplication<Application>().contentResolver.openInputStream(uri).use { input ->
            requireNotNull(input) { text(R.string.msg_named_file_unreadable, out.name) }
            out.outputStream().use { input.copyTo(it) }
        }
        return out
    }

    /** Run [block] with the busy dialog showing [message]; failures are told in a snackbar. */
    private fun job(message: String, block: suspend (Engine) -> Unit) {
        val eng = engine ?: return
        viewModelScope.launch {
            busy = message
            try {
                block(eng)
            } catch (e: Exception) {
                tell(e.userMessage)
            } finally {
                busy = null
            }
        }
    }

    /** Put [file] into Downloads as [name] and say so, with Open. */
    private suspend fun deliver(file: File, name: String, mime: String = "application/pdf") {
        val uri = withContext(Dispatchers.IO) { files.saveToDownloads(file, name, mime).also { file.delete() } }
        val size = withContext(Dispatchers.IO) { files.size(uri) }
        val saved = size?.let { text(R.string.msg_saved_downloads_size, name, com.chethan616.clearpdf.ui.viewer.formatSize(it)) } ?: text(R.string.msg_saved_downloads, name)
        if (mime == "application/pdf") tell(saved, text(R.string.common_open)) { openForReading(uri) }
        else tell(saved, text(R.string.common_open)) {
            intents.trySend(Intent.createChooser(Intent(Intent.ACTION_VIEW).setDataAndType(uri, mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), null))
        }
    }

    private fun tempFile(ext: String) = File(getApplication<Application>().cacheDir, "out-${System.nanoTime()}.$ext")

    /** Compress PDF at [level] (0 high, 1 medium, 2 low compression). */
    fun compress(doc: OpenDocument, level: Int) = job(text(R.string.msg_busy_compressing)) { eng ->
        val (ppi, above, quality) = when (level) {
            0 -> Triple(72, 108, 40)
            2 -> Triple(300, 450, 80)
            else -> Triple(150, 225, 60)
        }
        val images = mapOf("downsample" to true, "ppi" to ppi, "above_ppi" to above, "compression" to "jpeg", "quality" to quality)
        val out = tempFile("pdf")
        eng.tool("doc_optimize", mapOf(
            "doc" to doc.id, "path" to out.absolutePath, "color" to images, "gray" to images,
            "discard_thumbnails" to true, "remove_unreferenced_dests" to true,
        ))
        toolScreen = null
        if (out.length() >= doc.info.fileSize.toLong()) {
            // as the reference: nothing is saved when the file can't get any smaller
            out.delete()
            tell(text(R.string.msg_compress_no_gain))
            return@job
        }
        deliver(out, "${doc.title}_compressed.pdf")
    }

    /** Combine the gathered files, in order, into [name].pdf. */
    fun combine(name: String) = job(text(R.string.msg_busy_combining)) { eng ->
        val paths = withContext(Dispatchers.IO) { combineFiles.map { copyIn(it.uri).absolutePath } }
        val out = tempFile("pdf")
        eng.tool("doc_combine", mapOf("paths" to paths, "out" to out.absolutePath))
        toolScreen = null
        combineFiles.clear()
        deliver(out, DocumentFiles.safeName(name))
    }

    /**
     * A protected copy of [doc] with [password] as its open password. The copy is made from a
     * second, temporary engine document, so the open one keeps its file and history.
     */
    fun protect(doc: OpenDocument, password: String) = job(text(R.string.msg_busy_setting_password)) { eng ->
        save(doc)
        val out = tempFile("pdf")
        val copy = eng.tool("doc_open", mapOf("path" to doc.file.absolutePath, "password" to doc.password)).optLong("doc")
        try {
            eng.tool("doc_protect", mapOf("doc" to copy, "open_password" to password))
            eng.tool("doc_save", mapOf("doc" to copy, "path" to out.absolutePath, "full" to true))
        } finally {
            runCatching { eng.tool("doc_close", mapOf("doc" to copy, "discard_changes" to true)) }
        }
        toolScreen = null
        deliver(out, "${doc.title}_protected.pdf")
    }

    /**
     * A copy of [doc] with its password and restrictions removed for good, saved to Downloads: it
     * opens without asking from then on. Only a document already opened with its password gets
     * here (the engine holds it), so nothing is broken into; a file whose security the engine
     * can't lift (a certificate's, say) says so.
     */
    fun removePassword(doc: OpenDocument) = job(text(R.string.msg_busy_removing_password)) { _ ->
        save(doc)
        val out = unlockedCopy(doc) ?: error(text(R.string.msg_unlock_failed))
        toolScreen = null
        deliver(out, "${doc.title}_unlocked.pdf")
    }

    /**
     * A form that is only drawn (lines to write on, boxes to tick, no fields of its own): the
     * engine looks for those places and makes real fields of them, which Fill & Sign then fills
     * like any form's.
     */
    fun detectFields(doc: OpenDocument) {
        if (doc.info.readOnlyReason != null || (!doc.info.allowsFormFilling && !doc.info.allowsAnnotation)) {
            tell(doc.info.readOnlyReason ?: text(R.string.msg_tool_blocked_security))
            return
        }
        busy = text(R.string.msg_busy_finding_fields)
        runTool(doc, "form_detect_fields") { r ->
            busy = null
            val found = r.optJSONArray("fields")?.length() ?: 0
            if (found == 0) tell(text(R.string.msg_no_fields_found))
            else tell(getApplication<Application>().resources.getQuantityString(R.plurals.msg_fields_found, found, found))
        }
    }

    /** A file made for the user (a mind map's picture or PDF) put into Downloads, and said so. */
    fun deliverFile(file: File, name: String, mime: String) {
        viewModelScope.launch { runCatching { deliver(file, name, mime) }.onFailure { tell(it.userMessage) } }
    }

    /** Crop [page] (or every page) to [rect] as fractions of each displayed page. */
    fun crop(doc: OpenDocument, page: Int?, rect: FloatArray) {
        val args = mutableMapOf<String, Any?>("rect_fractions" to rect.map { it.toDouble() })
        if (page != null) args["pages"] = listOf(page + 1)
        // a page's shape is not something to change without being asked: a mistaken crop has to be
        // undone from the document's history, which is not where a reader looks (F9)
        ask(ConfirmRequest(
            title = text(if (page == null) R.string.confirm_crop_all else R.string.confirm_crop_page),
            confirm = text(R.string.common_tool_crop),
            dismiss = text(R.string.common_cancel),
            icon = LucideIcons.Crop,
        )) {
            runTool(doc, "page_set_box", args) {
                toolScreen = null
                tell(text(if (page == null) R.string.msg_crop_all else R.string.msg_crop_page))
            }
        }
    }

    fun saveHighlights(doc: OpenDocument, markdown: Boolean, notes: Boolean) = job(text(R.string.export_highlights)) { eng ->
        val content = eng.command { exportHighlights(doc.id, markdown, notes) }
        if (content.isBlank()) error(text(R.string.export_highlights_empty))
        val ext = if (markdown) "md" else "txt"
        val out = tempFile(ext)
        withContext(Dispatchers.IO) { out.writeText(content) }
        deliver(out, "${doc.title.removeSuffix(".pdf")}-highlights.$ext", if (markdown) "text/markdown" else "text/plain")
    }

    /** Export [doc] as a Word, RTF, Excel or PowerPoint document. */
    fun exportDocument(doc: OpenDocument, ext: String) = job(text(R.string.msg_busy_exporting_to, ext.uppercase())) { eng ->
        val out = tempFile(ext)
        if (ext == "txt") {
            // the words of every page, in reading order, a blank line between pages
            val pages = (0 until doc.pageCount).map { p -> eng.command { pagePlainText(doc.id, p.toUInt()) }.trim() }
            if (pages.all { it.isEmpty() }) error(text(R.string.msg_no_text_to_export))
            withContext(Dispatchers.IO) { out.writeText(pages.joinToString("\n\n")) }
        } else {
            eng.tool("doc_export_office", mapOf("doc" to doc.id, "path" to out.absolutePath))
        }
        toolScreen = null
        val mime = when (ext) {
            "txt" -> "text/plain"
            "docx" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
            "rtf" -> "application/rtf"
            "xlsx" -> "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
            "pptx" -> "application/vnd.openxmlformats-officedocument.presentationml.presentation"
            else -> "text/html"
        }
        deliver(out, "${doc.title}.$ext", mime)
    }

    /** Every page of [doc] as an image (200 dpi) in Pictures/ClearPDF. */
    /** Export to images: the format chosen, while its pages are being picked in the page grid. */
    var imageExport by mutableStateOf<String?>(null)

    /** The image format last exported to, offered first next time (as the reference remembers it). */
    val lastImageFormat: String get() = appPrefs.getString("imageFormat", "jpg") ?: "jpg"

    /** Export to images: remember the format, then pick the pages in the page grid (Save or Share there). */
    fun exportImages(doc: OpenDocument, ext: String) {
        appPrefs.edit().putString("imageFormat", ext).apply()
        toolScreen = null
        imageExport = ext
        organizing = true
        doc.controller.pagesOpen = true
    }

    /**
     * [doc] split into several PDFs (#170): [every] pages a part (1: single pages), or at its top-level
     * bookmarks; the parts are saved to Downloads, or handed to the share sheet.
     */
    fun splitDocument(doc: OpenDocument, every: Int, bookmarks: Boolean, share: Boolean) = job(text(R.string.msg_busy_splitting)) { eng ->
        val dir = File(getApplication<android.app.Application>().cacheDir, "split-${System.nanoTime()}").apply { mkdirs() }
        try {
            val args = buildMap<String, Any?> {
                put("doc", doc.id)
                put("out_dir", dir.absolutePath)
                if (bookmarks) put("bookmarks", true) else put("every", every.coerceAtLeast(1))
            }
            val r = eng.tool("doc_split", args)
            val parts = r.optJSONArray("files") ?: org.json.JSONArray()
            val made = (0 until parts.length()).map { i -> File(parts.getJSONObject(i).getString("path")).let { it to it.name } }
            toolScreen = null
            if (made.isEmpty()) return@job
            if (share) {
                val uris = withContext(Dispatchers.IO) { files.shareableAll(made) }
                intents.trySend(Intent.createChooser(sendIntent(uris, "application/pdf"), null))
            } else {
                withContext(Dispatchers.IO) { for ((f, name) in made) files.saveToDownloads(f, name) }
                tell(plural(R.plurals.msg_split_saved, made.size, made.size))
            }
        } finally {
            if (!share) dir.deleteRecursively()
        }
    }

    fun copyPageImages(doc: OpenDocument, pages: List<Int>, share: Boolean = false) {
        if (busy != null || !doc.info.allowsCopying || pages.isEmpty() || pages.any { it !in 0 until doc.pageCount }) return
        job(text(R.string.msg_busy_exporting_images)) { eng ->
            val app = getApplication<Application>()
            val dir = withContext(Dispatchers.IO) {
                val root = File(app.cacheDir, "clipboard")
                val cutoff = System.currentTimeMillis() - 24L * 60 * 60 * 1000
                root.listFiles()?.filter { it.lastModified() < cutoff }?.forEach { it.deleteRecursively() }
                File(root, java.util.UUID.randomUUID().toString()).apply { check(mkdirs()) }
            }
            try {
                val uris = pages.sorted().mapIndexed { index, page ->
                    busy = text(R.string.msg_busy_exporting_page, index + 1, pages.size)
                    val size = doc.info.pages[page]
                    val scale = minOf(200f / 72f, 3072f / maxOf(size.width, size.height, 1f))
                    val out = File(dir, "page-${page + 1}.png")
                    renderPageImage(eng, doc, page, scale, "png", out)
                    androidx.core.content.FileProvider.getUriForFile(app, "${app.packageName}.files", out)
                }
                val send = sendIntent(uris, "image/png")
                if (share) {
                    intents.send(Intent.createChooser(send, null))
                } else {
                    val clipboard = requireNotNull(app.getSystemService(android.content.ClipboardManager::class.java))
                    clipboard.setPrimaryClip(requireNotNull(send.clipData))
                    if (android.os.Build.VERSION.SDK_INT < 33) tell(text(R.string.msg_copied))
                }
            } catch (e: Exception) {
                dir.deleteRecursively()
                throw e
            }
            if (doc.pickingImagesToCopy) {
                doc.pickingImagesToCopy = false
                doc.controller.pagesOpen = false
            }
        }
    }

    private suspend fun renderPageImage(eng: Engine, doc: OpenDocument, page: Int, scale: Float, ext: String, out: File) {
        val img = withContext(eng.renders) { eng.session.renderPage(doc.id, page.toUInt(), scale, null) }
        withContext(Dispatchers.IO) {
            val bmp = img.toBitmap()
            // JPEG has no transparency: put the page on white
            val flat = if (ext == "png") bmp else android.graphics.Bitmap.createBitmap(bmp.width, bmp.height, android.graphics.Bitmap.Config.ARGB_8888).also {
                val c = android.graphics.Canvas(it)
                c.drawColor(android.graphics.Color.WHITE)
                c.drawBitmap(bmp, 0f, 0f, null)
            }
            check(out.outputStream().use { flat.compress(if (ext == "png") android.graphics.Bitmap.CompressFormat.PNG else android.graphics.Bitmap.CompressFormat.JPEG, 90, it) }) { text(R.string.files_error_save_image) }
        }
    }

    /** Pictures of [pages] (0-based) at 200 dpi, saved to Pictures/ClearPDF or handed to the share sheet. */
    fun writeImages(doc: OpenDocument, ext: String, pages: List<Int>, share: Boolean) = job(text(R.string.msg_busy_exporting_images)) { eng ->
        val mime = if (ext == "png") "image/png" else "image/jpeg"
        val made = mutableListOf<Pair<File, String>>()
        for ((n, i) in pages.withIndex()) {
            busy = text(R.string.msg_busy_exporting_page, n + 1, pages.size)
            val out = tempFile(ext)
            renderPageImage(eng, doc, i, 200f / 72f, ext, out)
            made += out to "${doc.title}_${i + 1}.$ext"
        }
        imageExport = null
        organizing = false
        doc.controller.pagesOpen = false
        if (share) {
            val uris = try {
                withContext(Dispatchers.IO) { files.shareableAll(made) }
            } finally {
                made.forEach { it.first.delete() }
            }
            intents.trySend(Intent.createChooser(sendIntent(uris, mime), null))
        } else {
            withContext(Dispatchers.IO) {
                for ((f, name) in made) {
                    files.saveToPictures(f, name, mime)
                    f.delete()
                }
            }
            tell(plural(R.plurals.msg_images_saved, made.size, made.size))
        }
    }

    /** Create PDF from picked files (images, text, Office documents, PDFs), combined in order, then open it. */
    private fun createFrom(picked: List<Uri>) = job(text(R.string.msg_busy_creating_pdf)) { eng ->
        // at most 12 files at once, as the reference allows
        if (picked.size > MAX_CREATE_FILES) tell(plural(R.plurals.msg_create_first_files, MAX_CREATE_FILES, MAX_CREATE_FILES))
        val uris = picked.take(MAX_CREATE_FILES)
        val paths = withContext(Dispatchers.IO) { uris.map { copyIn(it).absolutePath } }
        val out = tempFile("pdf")
        eng.tool("doc_create_multiple", mapOf("paths" to paths, "out" to out.absolutePath, "mode" to "combine"))
        val name = files.displayNameRaw(uris.first()).substringBeforeLast('.') + ".pdf"
        val uri = withContext(Dispatchers.IO) { files.saveToDownloads(out, DocumentFiles.safeName(name)).also { out.delete() } }
        tell(text(R.string.msg_saved_downloads, name))
        openForReading(uri)
    }

    /**
     * Text to PDF: [words] (typed or pasted; Markdown headings, lists and emphasis are set as such)
     * laid out as pages by the Word engine and saved to Downloads as "[name].pdf", then opened.
     */
    fun createFromText(name: String, words: String) = job(text(R.string.msg_busy_creating_pdf)) { eng ->
        val title = name.trim().ifEmpty { words.lineSequence().firstOrNull { it.isNotBlank() }.orEmpty().trim().trimStart('#', ' ').take(40) }.ifEmpty { "Text" }
        val dir = File(getApplication<Application>().cacheDir, "text-${System.nanoTime()}").apply { mkdirs() }
        val source = File(dir, "text.md")
        val out = tempFile("pdf")
        try {
            withContext(Dispatchers.IO) { source.writeText(words) }
            eng.command {
                val doc = open(source.absolutePath, null)
                try {
                    exportOffice(doc.id, "pdf", out.absolutePath)
                } finally {
                    runCatching { close(doc.id, true) }
                }
            }
            val file = DocumentFiles.safeName("$title.pdf")
            val uri = withContext(Dispatchers.IO) { files.saveToDownloads(out, file) }
            tell(text(R.string.msg_saved_downloads, file))
            openForReading(uri)
        } finally {
            out.delete()
            dir.deleteRecursively()
        }
    }

    /** Pages [pages] (0-based) of [doc] as a new PDF in Downloads. */
    fun extractPages(doc: OpenDocument, pages: List<Int>) = job(text(R.string.msg_busy_extracting)) { eng ->
        val out = tempFile("pdf")
        eng.tool("page_extract", mapOf("doc" to doc.id, "pages" to pages.map { it + 1 }, "out" to out.absolutePath))
        deliver(out, "Pages from ${doc.title}.pdf")
    }

    // ---- Scan ---------------------------------------------------------------------------------

    fun takeScanPhoto(retake: Int? = null) {
        val dir = File(getApplication<Application>().cacheDir, "camera").apply { mkdirs() }
        val f = File(dir, "scan-${System.nanoTime()}.jpg")
        shotFile = f
        retakeIndex = retake
        cameraShots.trySend(f)
    }

    fun retakeScan(index: Int) = takeScanPhoto(index)

    /** The camera app came back: [ok] when it took the photo. */
    /** A signature on paper, photographed (#186): its paper made transparent as an image's is. */
    private var signatureShot = false

    fun takeSignaturePhoto() {
        val dir = File(getApplication<Application>().cacheDir, "camera").apply { mkdirs() }
        val f = File(dir, "sign-${System.nanoTime()}.jpg")
        shotFile = f
        signatureShot = true
        cameraShots.trySend(f)
    }

    fun onScanPhoto(ok: Boolean) {
        val f = shotFile ?: return
        shotFile = null
        if (signatureShot) {
            signatureShot = false
            if (ok && f.isFile && f.length() > 0L) importSignatureImage(Uri.fromFile(f), photo = f)
            return
        }
        if (imageShot) {
            imageShot = false
            // after Android closed the app, the document the picture was for isn't open any more
            if (!ok || !f.isFile || f.length() == 0L || imageFor == null) {
                f.delete()
                imageFor = null
                imageAt = null
                return
            }
            // turned upright as the camera meant it (the page keeps no orientation tag), then placed
            viewModelScope.launch {
                val upright = withContext(Dispatchers.IO) {
                    runCatching {
                        val bmp = android.graphics.BitmapFactory.decodeFile(f.absolutePath)?.let { rotateForExif(f, it) } ?: return@runCatching f
                        val out = File(f.parentFile, "upright-${f.name}")
                        out.outputStream().use { bmp.compress(android.graphics.Bitmap.CompressFormat.JPEG, 90, it) }
                        out
                    }.getOrDefault(f)
                }
                addImage(Uri.fromFile(upright))
            }
            return
        }
        if (!ok || !f.isFile || f.length() == 0L) {
            viewModelScope.launch {
                scanRestore?.join()
                if (scanPages.isEmpty()) toolScreen = null
            }
            return
        }
        viewModelScope.launch {
            val r = retakeIndex
            retakeIndex = null
            addScanPage(f, r)
        }
    }

    /** Photos from the gallery, as pages of the scan (#188): edges found as for the camera's. */
    private var photosForScan = false

    fun pickScanPhotos() {
        photosForScan = true
        photoPicks.trySend(Unit)
    }

    private fun addScanPhotos(uris: List<Uri>) = viewModelScope.launch {
        val dir = File(getApplication<Application>().cacheDir, "camera").apply { mkdirs() }
        for (u in uris) {
            val f = File(dir, "scan-${System.nanoTime()}.jpg")
            val ok = withContext(Dispatchers.IO) {
                runCatching {
                    val cr = getApplication<Application>().contentResolver
                    if (cr.getType(u) == "image/jpeg") cr.openInputStream(u)!!.use { i -> f.outputStream().use { i.copyTo(it) } }
                    else {
                        // PNG, HEIC, WebP: kept as a JPEG, as the camera's, for the engine to read
                        val bmp = cr.openInputStream(u)!!.use { android.graphics.BitmapFactory.decodeStream(it) }!!
                        f.outputStream().use { bmp.compress(android.graphics.Bitmap.CompressFormat.JPEG, 92, it) }
                        bmp.recycle()
                    }
                    f.length() > 0
                }.getOrDefault(false)
            }
            if (ok) addScanPage(f, null) else tell(text(R.string.common_file_unreadable))
        }
    }

    private suspend fun addScanPage(f: File, r: Int?) {
        run {
            // the pages taken before Android closed the app come first
            scanRestore?.join()
            val thumb = withContext(Dispatchers.IO) { scanThumb(f) } ?: return
            val page = ScanPage(f, thumb)
            if (r != null && r in scanPages.indices) scanPages[r] = page else scanPages.add(page)
            if (scanName.isBlank()) scanName = "Scan " + java.text.SimpleDateFormat("yyyy-MM-dd HH.mm.ss", java.util.Locale.US).format(java.util.Date())
            if (toolScreen != ToolScreen.Scan) toolScreen = ToolScreen.Scan
            // the document's edges in the photo, shown on the page and moved in Crop; the whole
            // photo is kept when none are found
            // (the engine may still be starting when the app was closed and opened again)
            val found = (engine ?: application.engine.await().getOrNull())?.let { eng -> runCatching { eng.tool("photo_find_document", mapOf("path" to f.absolutePath)) }.getOrNull() }
                ?.takeIf { it.optBoolean("found") }?.optJSONArray("corners")?.takeIf { it.length() == 8 }
                ?.let { a -> FloatArray(8) { a.optDouble(it).toFloat() } }
            val at = scanPages.indexOfFirst { it.file == f }
            if (found != null && at >= 0) scanPages[at] = scanPages[at].copy(corners = found, found = found)
        }
    }

    private fun rotateForExif(f: File, bmp: android.graphics.Bitmap): android.graphics.Bitmap {
        val deg = runCatching {
            when (androidx.exifinterface.media.ExifInterface(f.absolutePath).getAttributeInt(androidx.exifinterface.media.ExifInterface.TAG_ORIENTATION, 1)) {
                androidx.exifinterface.media.ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                androidx.exifinterface.media.ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                androidx.exifinterface.media.ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                else -> 0f
            }
        }.getOrDefault(0f)
        if (deg == 0f) return bmp
        val m = android.graphics.Matrix().apply { postRotate(deg) }
        return android.graphics.Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
    }

    fun discardScan() {
        scanPages.forEach { it.file.delete() }
        scanPages.clear()
        scanName = ""
        insertScanAt = null
        toolScreen = null
    }

    /** Save the scanned pages as a PDF with [filter]'s look (or insert them where Organize asked). */
    fun saveScan(filter: ScanFilter) = job(text(R.string.msg_busy_saving_scan)) { eng ->
        val pages = scanPages.toList()
        val paths = pages.map { it.file.absolutePath }
        val created = eng.tool("doc_create", mapOf("from" to "images", "paths" to paths, "name" to "Scan"))
        val id = created.optLong("doc")
        try {
            // each page keeps the part inside its corners, straightened, with the look; a whole
            // photo in Original stays as it was taken
            val sizes = eng.tool("doc_info", mapOf("doc" to id)).optJSONArray("pages")
            for ((i, page) in pages.withIndex()) {
                if (page.corners.contentEquals(ScanPage.WHOLE) && filter == ScanFilter.Original) continue
                val size = sizes?.optJSONObject(i) ?: continue
                val (w, h) = size.optDouble("width") to size.optDouble("height")
                val corners = page.corners.mapIndexed { k, v -> v * if (k % 2 == 0) w else h }
                busy = text(R.string.msg_busy_cleaning_page, i + 1, pages.size)
                runCatching { eng.tool("page_enhance_camera", mapOf("doc" to id, "page" to i + 1, "corners" to corners, "mode" to filter.mode, "level" to filter.level)) }
            }
            // the scan's words become text, searchable and selectable, when text recognition is installed
            val selectedModel = ocrModel
            if (selectedModel != null) {
                busy = text(R.string.msg_busy_recognizing)
                importedOcr.recognize(eng, id.toULong(), selectedModel)
            } else {
                withContext(Dispatchers.IO) { runCatching { eng.prepareOcrModels(getApplication()) } }
                if (runCatching { eng.tool("ocr_status") }.getOrNull()?.optBoolean("available", false) == true) {
                    busy = text(R.string.msg_busy_recognizing)
                    runCatching { eng.tool("ocr_recognize", mapOf("doc" to id)) }
                }
            }
            // the document's own title is its name (not the first photo's file name)
            val title = scanName.trim().ifEmpty { "Scan " + java.text.SimpleDateFormat("yyyy-MM-dd HH.mm.ss", java.util.Locale.US).format(java.util.Date()) }
            runCatching { eng.tool("doc_set_info", mapOf("doc" to id, "key" to "Title", "value" to title)) }
            val out = tempFile("pdf")
            eng.tool("doc_save", mapOf("doc" to id, "path" to out.absolutePath, "full" to true))
            val target = insertScanAt
            insertScanAt = null
            val chosen = scanName.trim()
            scanPages.forEach { it.file.delete() }
            scanPages.clear()
            scanName = ""
            toolScreen = null
            if (target != null) {
                runTool(target.first, "page_insert_file", mapOf("path" to out.absolutePath, "at" to target.second)) { tell(text(R.string.msg_page_added)) }
            } else {
                val stamp = java.text.SimpleDateFormat("yyyy-MM-dd HH.mm.ss", java.util.Locale.US).format(java.util.Date())
                val name = DocumentFiles.safeName(chosen.ifEmpty { "Scan $stamp" })
                val uri = withContext(Dispatchers.IO) { files.saveToDownloads(out, name).also { out.delete() } }
                tell(text(R.string.msg_saved_downloads, name))
                openForReading(uri)
            }
        } finally {
            runCatching { eng.tool("doc_close", mapOf("doc" to id, "discard_changes" to true)) }
        }
    }

    // ---- Notes, lists and voice memos ----------------------------------------------------------

    val notes = com.chethan616.clearpdf.notes.Notes.shared(app)

    /** The note open in the editor. */
    private var openNoteState by mutableStateOf<String?>(null)

    /** The note open to edit. A locked one asks who it is first (#187), once until the app locks again. */
    var openNote: String?
        get() = openNoteState
        set(id) {
            if (id != null && id in lockedNotes && id !in unlockedNotes) {
                authRequests.trySend(AuthAsk(text(R.string.lock_note_open)) { unlockedNotes.add(id); openNoteState = id })
                return
            }
            openNoteState = id
        }

    // ---- App lock and locked notes (#187) ------------------------------------------------------

    class AuthAsk(val title: String, val then: () -> Unit)

    /** Asks for the fingerprint, face or phone PIN (MainActivity shows Android's prompt). */
    val authRequests = Channel<AuthAsk>(Channel.CONFLATED)

    var appLock by mutableStateOf(appPrefs.getBoolean("appLock", false))
        private set

    /** Covered until it's unlocked: from the start, and after a while away. */
    // (only with a screen lock to check against: without one the cover flashed up and went at once)
    var locked by mutableStateOf(appPrefs.getBoolean("appLock", false) && AppLock.canLock(app))
        private set

    var lockedNotes by mutableStateOf(appPrefs.getStringSet("lockedNotes", emptySet()).orEmpty().toSet())
        private set
    private val unlockedNotes = HashSet<String>()
    private var awaySince = 0L

    fun unlock() {
        authRequests.trySend(AuthAsk(text(R.string.lock_unlock_title)) { locked = false })
    }

    fun updateAppLock(on: Boolean) {
        if (on && !AppLock.canLock(getApplication())) return tell(text(R.string.lock_needs_screen_lock))
        // turning it on or off is the owner's to do: asked either way
        authRequests.trySend(AuthAsk(text(R.string.lock_unlock_title)) {
            appLock = on
            appPrefs.edit().putBoolean("appLock", on).apply()
        })
    }

    fun toggleNoteLock(id: String) {
        val on = id !in lockedNotes
        if (on && !AppLock.canLock(getApplication())) return tell(text(R.string.lock_needs_screen_lock))
        val apply = {
            lockedNotes = if (on) lockedNotes + id else lockedNotes - id
            appPrefs.edit().putStringSet("lockedNotes", lockedNotes).apply()
            if (!on) unlockedNotes.remove(id)
            com.chethan616.clearpdf.widget.Widgets.refreshAll(getApplication())
        }
        // locking needs no proof; taking a lock off does
        if (on) apply() else authRequests.trySend(AuthAsk(text(R.string.lock_note_open)) { apply() })
    }

    fun onAppStopped() {
        awaySince = android.os.SystemClock.elapsedRealtime()
    }

    /** Back after a minute or more away (not a quick trip to the camera or a file picker): locked again. */
    fun onAppStarted() {
        if (awaySince != 0L && android.os.SystemClock.elapsedRealtime() - awaySince > 60_000L) {
            if (appLock && AppLock.canLock(getApplication())) locked = true
            unlockedNotes.clear()
            if (openNoteState in lockedNotes) closeNote()
        }
        awaySince = 0L
    }

    /** The Word document being edited (typing and formatting with WordCraft), if one is. */
    var wordEditing by mutableStateOf<OpenDocument?>(null)

    /** Where the caret (or the selection) is in [wordEditing]. */
    var wordCaret by mutableStateOf<com.chethan616.clearpdf.core.WordCaret?>(null)

    /** The paragraph open for editing in place (as a PDF's paragraph is), and its text as typed. */
    var wordPara by mutableStateOf<com.chethan616.clearpdf.core.WordParagraph?>(null)
    var wordDraft by mutableStateOf("")

    /** WordCraft's formatting at the caret (`bold`, `italic`, ... as `format.state` gives it). */
    var wordFormat by mutableStateOf(org.json.JSONObject())

    /** Start editing Word document [doc]: a tap places the caret, the keyboard types. */
    fun startWordEdit(doc: OpenDocument) {
        wordEditing = doc
        wordCaret = null
        wordPara = null
        doc.selection.clear()
        doc.controller.barsVisible = true
        // the keyboard waits for a place to type: a tap on the page puts the caret there
        tell(text(R.string.word_tap_to_type))
    }

    /** Leave editing; the changes are saved with the document (as on closing it). */
    fun stopWordEdit() {
        val doc = wordEditing ?: return
        viewModelScope.launch {
            commitWordPara(doc)
            wordEditing = null
            wordCaret = null
            save(doc, quiet = true)
        }
    }

    /** The open paragraph's new text into the document (one undoable change), and the box closed. */
    private suspend fun commitWordPara(doc: OpenDocument) {
        val para = wordPara ?: return
        val eng = engine ?: return
        val text = wordDraft
        wordPara = null
        if (text == para.text) return
        runCatching { eng.command { wordCommand(doc.id, "text.insert", Engine.toJson(mapOf("text" to text)).toString()) } }
            .onFailure { tell(it.userMessage) }
        refresh(doc)
    }

    /** Run WordCraft command [command] on [doc], then show its result: the pages, caret and formatting. */
    fun wordRun(doc: OpenDocument, command: String, params: Map<String, Any?> = emptyMap()) {
        val eng = engine ?: return
        viewModelScope.launch {
            val json = Engine.toJson(params).toString()
            runCatching { eng.command { wordCommand(doc.id, command, json) } }
                .onSuccess { refresh(doc); refreshWordCaret(doc) }
                .onFailure { tell(it.userMessage) }
        }
    }

    /** A tap on [doc]'s page while editing: the caret goes there ([extend]: the selection grows to it). */
    fun wordTap(doc: OpenDocument, at: com.chethan616.clearpdf.ui.viewer.PagePoint) {
        val eng = engine ?: return
        viewModelScope.launch {
            // the paragraph open before goes in first, then the one tapped opens in its box
            commitWordPara(doc)
            val para = runCatching { eng.command { wordParagraphAt(doc.id, at.page.toUInt(), at.x, at.y) } }.getOrNull() ?: return@launch
            refreshWordCaret(doc)
            wordDraft = para.text
            wordPara = para
        }
    }

    /** A long press while editing: the word there is selected (to format or replace it). */
    fun wordSelectWord(doc: OpenDocument, at: com.chethan616.clearpdf.ui.viewer.PagePoint) {
        val eng = engine ?: return
        viewModelScope.launch {
            val place = Engine.toJson(mapOf("page" to at.page, "x" to at.x, "y" to at.y)).toString()
            runCatching {
                eng.command {
                    wordCommand(doc.id, "caret.set", place)
                    wordCommand(doc.id, "select.word", "")
                }
            }.onFailure { tell(it.userMessage) }
            refreshWordCaret(doc)
        }
    }

    private suspend fun refreshWordCaret(doc: OpenDocument) {
        val eng = engine ?: return
        wordCaret = runCatching { eng.command { wordCaret(doc.id) } }.getOrNull()
        wordFormat = runCatching { org.json.JSONObject(eng.command { wordCommand(doc.id, "format.state", "") }) }.getOrDefault(org.json.JSONObject())
    }

    /** A presentation shown full screen, slide by slide. */
    var presenting by mutableStateOf<OpenDocument?>(null)

    /**
     * Write office document [doc] as [format] (`pdf`, `docx`, …) with its own engine and save it to
     * Downloads, offering to open it.
     */
    fun exportOffice(doc: OpenDocument, format: String) {
        val eng = engine ?: return
        viewModelScope.launch {
            val out = tempFile(format)
            val name = "${doc.title}.$format"
            runCatching { eng.command { exportOffice(doc.id, format, out.absolutePath) } }
                .onSuccess { deliver(out, name, DocumentTypes.mimeOf(name)) }
                .onFailure { tell(it.userMessage) }
        }
    }

    /** A note's picture being edited (note id, picture name), over everything. */
    var editingPhoto by mutableStateOf<Pair<String, String>?>(null)

    /** A mind map file (OPML) opened, shown as a map over everything. */
    internal var previewingMap by mutableStateOf<OpenedMap?>(null)

    /** The map preview closed: back to the app that opened the file, if one did. */
    fun closeMap() {
        val map = previewingMap ?: return
        previewingMap = null
        if (map.fromOtherApp) leave.trySend(Unit)
    }

    /** A Markdown file opened as a note, over everything (#136). */
    var editingMarkdown by mutableStateOf<OpenedMarkdown?>(null)
        private set

    /** The file's text as UTF-8, or null when it isn't (or is too large to write as a note): it opens as pages then. */
    private fun markdownText(file: File): String? {
        if (file.length() > MAX_MARKDOWN) return null
        val bytes = file.readBytes()
        return runCatching {
            java.nio.charset.StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
                .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT)
                .decode(java.nio.ByteBuffer.wrap(bytes)).toString()
        }.getOrNull()
    }

    /**
     * Write [source] into [md]'s working copy, then back over the file it came from when the app
     * may write there. Returns whether it reached the original.
     */
    suspend fun saveMarkdown(md: OpenedMarkdown, source: String): Boolean = markdownSaves.withLock {
        withContext(Dispatchers.IO) { writeMarkdown(md, source) }
    }

    /** One save at a time: the one as you go and the one on closing write the same file. */
    private val markdownSaves = kotlinx.coroutines.sync.Mutex()

    /** The working copy written, then copied over where the note came from when the app may write there. */
    private fun writeMarkdown(md: OpenedMarkdown, source: String): Boolean = runCatching {
        when (md.uri.scheme) {
            "content" -> com.chethan616.clearpdf.ui.notes.MarkdownSave.save(md.file, source, md.writable) { files.writeBack(it, md.uri) }
            "file" -> {
                val target = File(requireNotNull(md.uri.path))
                com.chethan616.clearpdf.ui.notes.MarkdownSave.save(md.file, source, writable = true) {
                    if (target.canonicalPath != it.canonicalPath) it.copyTo(target, overwrite = true)
                }
            }
            // nowhere else to write it: the app's own copy is the note
            else -> com.chethan616.clearpdf.ui.notes.MarkdownSave.save(md.file, source, writable = true) {}
        }
    }.getOrDefault(false)

    /** A note whose changes its file can't take, waiting for Save a copy or Discard: the note and its text. */
    var markdownReadOnly by mutableStateOf<Pair<OpenedMarkdown, String>?>(null)
        private set

    /** The note whose copy is being saved (Save a copy's place is being picked). */
    private var copyMarkdown: OpenedMarkdown? = null

    /**
     * Close the Markdown note: its changes are saved where it came from first, as documents are.
     * Where the app can't write there, the note stays open under "save a copy?" instead of losing
     * them. Then back to the app that opened it, if one did.
     */
    fun closeMarkdown(md: OpenedMarkdown, source: String) {
        if (editingMarkdown != md) return
        viewModelScope.launch {
            if (source != md.text && !saveMarkdown(md, source)) {
                markdownReadOnly = md to source
                return@launch
            }
            leaveMarkdown(md)
        }
    }

    private fun leaveMarkdown(md: OpenedMarkdown) {
        if (editingMarkdown == md) editingMarkdown = null
        refreshRecents()
        if (md.fromOtherApp) leave.trySend(Unit)
    }

    /** The read-only prompt's answer for a note: keep the changes in a copy, drop them, or (null) go back to it. */
    fun answerMarkdownReadOnly(saveCopy: Boolean?) {
        val (md, _) = markdownReadOnly ?: return
        markdownReadOnly = null
        when (saveCopy) {
            null -> return
            false -> leaveMarkdown(md)
            true -> {
                copyMarkdown = md
                saveCopyRequests.trySend(DocumentFiles.safeName(md.name))
            }
        }
    }

    /** Save a copy's place for a note (null: cancelled, the note stays open). The working copy has every change. */
    private fun markdownCopyTo(target: Uri?): Boolean {
        val md = copyMarkdown ?: return false
        copyMarkdown = null
        if (target == null) return true
        viewModelScope.launch {
            runCatching { withContext(Dispatchers.IO) { files.writeBack(md.file, target) } }
                .onSuccess {
                    tell(text(R.string.msg_saved_copy))
                    leaveMarkdown(md)
                }
                .onFailure { tell(it.userMessage) }
        }
        return true
    }

    /** The note's file to another app, as it is now. */
    fun shareMarkdown(md: OpenedMarkdown, source: String) {
        handOut {
            saveMarkdown(md, source)
            val uri = withContext(Dispatchers.IO) { files.shareable(md.file, md.name) }
            sendIntent(listOf(uri), "text/markdown")
        }
    }

    /** The note opened as pages by the Word engine instead (to print it or keep it as a PDF). */
    fun openMarkdownAsPages(md: OpenedMarkdown, source: String) {
        val eng = engine ?: return
        viewModelScope.launch {
            saveMarkdown(md, source)
            editingMarkdown = null
            opening = true
            try {
                openFile(eng, md.uri, md.file, null, asPages = true)
            } finally {
                opening = false
            }
        }
    }

    /** A picture file opened (from Files, Recent or another app), in the photo editor over everything. */
    var editingImage by mutableStateOf<OpenedImage?>(null)

    /** The photo editor closed on an opened picture: back to the app that opened it, if one did. */
    fun closeImage() {
        val image = editingImage ?: return
        editingImage = null
        if (image.fromOtherApp) leave.trySend(Unit)
    }

    /**
     * The edited picture [file] of [image], saved to Downloads beside the original (which is left as
     * it was) as "<name> edited.jpg".
     */
    suspend fun saveEditedImage(image: OpenedImage, file: File) {
        val name = DocumentFiles.safeName("${image.file.name.substringBeforeLast('.')} edited.jpg")
        withContext(Dispatchers.IO) { files.saveToDownloads(file, name, "image/jpeg") }
        tell(text(R.string.msg_saved_downloads, name))
    }

    /** The desk's dock is turning into the open note's toolbar: the toolbar waits, unseen, until it has. */
    var noteBarHidden by mutableStateOf(false)

    /** The note toolbar's glass, measured, for the dock to become. */
    var noteBarSize by mutableStateOf(androidx.compose.ui.unit.IntSize.Zero)

    /** Where the note's toolbar ends, in window px (it rides up with the keyboard). Read while drawing. */
    var noteBarBottom by androidx.compose.runtime.mutableFloatStateOf(0f)

    /** Files other apps open show in Quick Preview's floating card first (else straight in the viewer). */
    var quickPreview by mutableStateOf(appPrefs.getBoolean("quickPreview", true))
        private set

    fun updateQuickPreview(on: Boolean) {
        quickPreview = on
        appPrefs.edit().putBoolean("quickPreview", on).apply()
    }

    /** The welcome pages were seen (first run shows them). */
    var onboarded by mutableStateOf(appPrefs.getBoolean("onboarded", false))
        private set

    /** This build's version name (3.0.0-beta.12), as What's new names it. */
    val appVersionName: String = runCatching {
        app.packageManager.getPackageInfo(app.packageName, 0).versionName
    }.getOrNull().orEmpty()

    /**
     * What's new: shown once after an update (never on a fresh install, whose welcome already shows
     * everything), and again from Settings > About.
     */
    var whatsNewOpen by mutableStateOf(
        appPrefs.getBoolean("onboarded", false) && appVersionName.isNotEmpty() && appPrefs.getString("whatsNewSeen", null) != appVersionName,
    )
        private set

    fun openWhatsNew() {
        settingsOpen = false
        whatsNewOpen = true
    }

    fun closeWhatsNew() {
        whatsNewOpen = false
        appPrefs.edit().putString("whatsNewSeen", appVersionName).apply()
    }

    fun finishOnboarding() {
        onboarded = true
        appPrefs.edit().putBoolean("onboarded", true).putString("whatsNewSeen", appVersionName).apply()
        seedNotes()
    }

    fun showWelcomeAgain() {
        settingsOpen = false
        onboarded = false
    }

    /** A fresh desk gets a welcome note and a small list, so it shows what it's for. */
    fun seedNotes() {
        viewModelScope.launch {
            snapshotFlow { notes.loaded }.first { it }
            if (!notes.isFresh || notes.all.isNotEmpty()) return@launch
            // the list last, so it's the newest: it leads the desk, as in the design
            notes.create(com.chethan616.clearpdf.notes.NoteKind.Text, text(R.string.seed_note_title), text(R.string.seed_note_body))
            delay(5)
            notes.create(
                com.chethan616.clearpdf.notes.NoteKind.List, text(R.string.seed_list_title),
                items = listOf(
                    com.chethan616.clearpdf.notes.checkItem(text(R.string.seed_list_1)),
                    com.chethan616.clearpdf.notes.checkItem(text(R.string.seed_list_2)),
                    com.chethan616.clearpdf.notes.checkItem(text(R.string.seed_list_3)),
                ),
            )
        }
    }

    /** A new note (or list) straight into the editor. */
    fun newNote(kind: com.chethan616.clearpdf.notes.NoteKind) {
        if (kind == com.chethan616.clearpdf.notes.NoteKind.Map) return newMindMap(null)
        val items = if (kind == com.chethan616.clearpdf.notes.NoteKind.List) listOf(com.chethan616.clearpdf.notes.checkItem("")) else emptyList()
        openNote = notes.create(kind, items = items).id
    }

    /** A new mind-map note (of [from], a note's outline seen as a map, or an empty centre) opened to work on. */
    internal fun newMindMap(from: com.chethan616.clearpdf.ui.notes.MindDoc?) {
        val doc = from ?: com.chethan616.clearpdf.ui.notes.MindDoc(com.chethan616.clearpdf.ui.notes.MindNode(""))
        val note = doc.asNote()
        notes.add(note)
        openNote = note.id
    }

    fun closeNote() {
        val id = openNote ?: return
        openNote = null
        val note = notes.get(id)
        if (note != null && note.thought != 0L && note.updated == note.created) {
            // a thought read but not written on isn't kept; the editor finishes leaving first
            viewModelScope.launch {
                delay(700)
                val still = notes.get(id)
                if (openNote != id && still != null && still.updated == still.created) notes.delete(id)
            }
        } else {
            notes.prune(id)
        }
    }

    /** Run [action] once the microphone is allowed (asking for it first if need be). */
    fun withMic(action: () -> Unit) {
        val app = getApplication<Application>()
        if (androidx.core.content.ContextCompat.checkSelfPermission(app, android.Manifest.permission.RECORD_AUDIO) == android.content.pm.PackageManager.PERMISSION_GRANTED) {
            action()
        } else {
            pendingMic = action
            micRequests.trySend(Unit)
        }
    }

    internal var pendingMic: (() -> Unit)? = null

    /** A picture for the open note: from the photo picker, or the camera. */
    val notePhotoPicks = Channel<Unit>(Channel.CONFLATED)
    val noteCameraShots = Channel<File>(Channel.CONFLATED)
    private var noteShot: File? = null

    fun pickNotePhoto() {
        notePhotoPicks.trySend(Unit)
    }

    /** Asks for an audio file to bring onto the desk as a voice note. */
    val audioPicks = Channel<Unit>(Channel.CONFLATED)

    fun pickAudio() {
        audioPicks.trySend(Unit)
    }

    /**
     * An audio file (m4a, mp3, wav, ogg…) copied into the notes as a voice note of its own: it
     * plays, renames, pins and deletes like one recorded here. Its length is read from the file;
     * its wave is drawn even (the sound isn't analysed).
     */
    fun onAudioPicked(uri: Uri?) {
        uri ?: return
        viewModelScope.launch {
            val note = withContext(Dispatchers.IO) {
                runCatching {
                    val resolver = getApplication<Application>().contentResolver
                    val name = resolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                        if (c.moveToFirst() && !c.isNull(0)) c.getString(0) else null
                    }.orEmpty()
                    val known = setOf("m4a", "mp3", "wav", "aac", "ogg", "opus", "flac", "amr", "3gp", "mp4")
                    val ext = name.substringAfterLast('.', "").lowercase().takeIf { it in known } ?: when (resolver.getType(uri)) {
                        "audio/mpeg" -> "mp3"
                        "audio/wav", "audio/x-wav" -> "wav"
                        "audio/ogg" -> "ogg"
                        else -> "m4a"
                    }
                    val f = notes.newMedia(ext)
                    resolver.openInputStream(uri)?.use { input -> f.outputStream().use { input.copyTo(it) } } ?: error("unreadable")
                    val retriever = android.media.MediaMetadataRetriever()
                    val ms = try {
                        retriever.setDataSource(f.absolutePath)
                        retriever.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
                    } finally {
                        runCatching { retriever.release() }
                    }
                    if (ms <= 0L) {
                        f.delete()
                        error("not audio")
                    }
                    com.chethan616.clearpdf.notes.Note(
                        java.util.UUID.randomUUID().toString(), com.chethan616.clearpdf.notes.NoteKind.Voice,
                        title = name.substringBeforeLast('.').take(80), audio = f.name, durationMs = ms,
                        wave = List(48) { i -> 0.35f + 0.3f * kotlin.math.abs(kotlin.math.sin(i * 0.9f)) },
                    )
                }.getOrNull()
            }
            if (note == null) tell(text(R.string.common_file_unreadable))
            else {
                notes.add(note)
                tell(text(R.string.voice_imported))
            }
        }
    }

    /** Save a snapshot of the current desk library to a document chosen in Settings. */
    fun exportLibrary(uri: Uri) {
        if (busy != null) return
        viewModelScope.launch {
            busy = text(R.string.settings_export_library)
            try {
                check(notes.loaded && folders.loaded)
                val libraryNotes = notes.all
                val libraryFolders = folders.all
                val app = getApplication<Application>()
                val protectedNotes = AppLock.lockedNotes(app)
                withContext(Dispatchers.IO) {
                    com.chethan616.clearpdf.notes.exportLibrary(app, uri, libraryNotes, libraryFolders, protectedNotes)
                }
                tell(text(R.string.msg_saved_copy))
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                tell(text(R.string.settings_export_library_failed))
            } finally {
                busy = null
            }
        }
    }

    /** A voice note's recording saved to Downloads under its name, in the format it is kept in. */
    fun exportVoice(note: com.chethan616.clearpdf.notes.Note) {
        val audio = note.audio ?: return
        viewModelScope.launch {
            runCatching {
                var source = notes.file(audio)
                var ext = audio.substringAfterLast('.', "wav").lowercase()
                // a recording is kept as WAV: it leaves as m4a (AAC), which every player and chat app takes
                var converted: File? = null
                if (ext == "wav") {
                    val m4a = tempFile("m4a")
                    if (withContext(Dispatchers.IO) { com.chethan616.clearpdf.notes.wavToM4a(source, m4a) }) {
                        converted = m4a
                        source = m4a
                        ext = "m4a"
                    }
                }
                val mime = when (ext) {
                    "wav" -> "audio/wav"
                    "mp3" -> "audio/mpeg"
                    "ogg", "opus" -> "audio/ogg"
                    "flac" -> "audio/flac"
                    else -> "audio/mp4"
                }
                val name = (note.title.ifBlank { text(R.string.voice_export_name) }).replace(Regex("""[\\/:*?"<>|]"""), " ").trim() + ".$ext"
                withContext(Dispatchers.IO) {
                    // saveToDownloads takes the file it is given: hand it a copy
                    val copy = tempFile(ext)
                    source.copyTo(copy, overwrite = true)
                    try {
                        files.saveToDownloads(copy, name, mime)
                    } finally {
                        copy.delete()
                        converted?.delete()
                    }
                }
                tell(text(R.string.msg_saved_downloads, name))
            }.onFailure { tell(it.userMessage) }
        }
    }

    fun takeNotePhoto() {
        val f = notes.newMedia("jpg")
        noteShot = f
        noteCameraShots.trySend(f)
    }

    /** The Tools tab's Edit photo: a picture is asked for, then opened in the photo editor. */
    private var photoToolPending = false

    /** The edited picture also goes to Downloads when the editor was opened as a tool. */
    var photoSaveCopy = false

    fun pickPhotoToEdit() {
        photoToolPending = true
        notePhotoPicks.trySend(Unit)
    }

    /** A copy of the picture just edited, saved to Downloads (only after [pickPhotoToEdit]). */
    suspend fun savePhotoCopy(file: File) {
        if (!photoSaveCopy) return
        val name = "Artefact photo ${java.text.SimpleDateFormat("yyyy-MM-dd HH-mm-ss", java.util.Locale.ROOT).format(java.util.Date())}.jpg"
        withContext(Dispatchers.IO) { files.saveToDownloads(file, name, "image/jpeg") }
        photoSaveCopy = false
        tell(text(R.string.msg_saved_downloads, name))
    }

    fun onNotePhoto(uri: Uri?) {
        if (photoToolPending) {
            // a picture for the editor: it is kept as a note of its own on the desk, and edited there
            photoToolPending = false
            uri ?: return
            viewModelScope.launch {
                val name = notes.importImage(uri) ?: return@launch tell(text(R.string.common_file_unreadable))
                val note = com.chethan616.clearpdf.notes.Note(java.util.UUID.randomUUID().toString(), com.chethan616.clearpdf.notes.NoteKind.Text, images = listOf(name))
                notes.add(note)
                photoSaveCopy = true
                editingPhoto = note.id to name
            }
            return
        }
        val id = openNote ?: return
        uri ?: return
        viewModelScope.launch {
            val name = notes.importImage(uri) ?: return@launch tell(text(R.string.common_file_unreadable))
            notes.get(id)?.let { notes.put(it.copy(images = it.images + name)) }
        }
    }

    fun onNoteCamera(ok: Boolean) {
        val f = noteShot ?: return
        noteShot = null
        val id = openNote
        if (!ok || id == null || !f.isFile || f.length() == 0L) {
            f.delete()
            return
        }
        notes.get(id)?.let { notes.put(it.copy(images = it.images + f.name)) }
    }

    // ---- Home, Files, Search -----------------------------------------------------------------

    var homeTab by mutableStateOf(com.chethan616.clearpdf.ui.home.HomeTab.Home)
    var settingsOpen by mutableStateOf(false)
    internal var savedLinksOpen by mutableStateOf(false)
    internal val savedLinks by lazy { com.chethan616.clearpdf.notes.SavedLinks.shared(app) }

    /** The file whose menu is open (from its ⋯ or a long press), and where its glass grows from. */
    var fileMenu by mutableStateOf<com.chethan616.clearpdf.ui.desk.FileMenuAt?>(null)

    /** A file being renamed or about to be deleted (asked once its menu has folded away). */
    var fileRenaming by mutableStateOf<com.chethan616.clearpdf.ui.home.FileRow?>(null)
    var fileDeleting by mutableStateOf<com.chethan616.clearpdf.ui.home.FileRow?>(null)
    var showLicences by mutableStateOf(false)
    var filesShowLocal by mutableStateOf(false)

    /** Files opens on Starred (the Starred widget asked). */
    var filesShowStarred by mutableStateOf(false)

    /** The owner's name, shown small above Today's greeting (Settings ▸ Your name); empty: none. */
    var ownerName by mutableStateOf(appPrefs.getString("ownerName", "").orEmpty())
        private set

    fun updateOwnerName(name: String) {
        ownerName = name.trim()
        appPrefs.edit().putString("ownerName", ownerName).apply()
    }

    /** The desk's own pages open over it (Today, Thought of the day), the last one showing. */
    val deskPages = androidx.compose.runtime.mutableStateListOf<com.chethan616.clearpdf.ui.home.DeskPage>()

    /** Open desk page [p] over the desk (or bring it forward). */
    fun openDeskPage(p: com.chethan616.clearpdf.ui.home.DeskPage) {
        deskPages.remove(p)
        deskPages.add(p)
        homeTab = com.chethan616.clearpdf.ui.home.HomeTab.Home
    }

    /** Back from the desk page showing. */
    fun closeDeskPage() {
        if (deskPages.isNotEmpty()) deskPages.removeAt(deskPages.lastIndex)
    }

    /** Bumped when the desk's hand-made order changes (the desk reads it again). */
    var deskOrderVersion by mutableStateOf(0)
        private set

    /** The order the user dragged [filter]'s cards into (their keys), or empty: the desk's own. */
    fun deskOrder(filter: com.chethan616.clearpdf.ui.home.DeskFilter): List<String> =
        appPrefs.getString("deskOrder_${filter.name}", null)?.split('\n')?.filter { it.isNotBlank() }.orEmpty()

    /** Keep [keys] as [filter]'s order (a card dropped in a new place). */
    fun saveDeskOrder(filter: com.chethan616.clearpdf.ui.home.DeskFilter, keys: List<String>) {
        appPrefs.edit().putString("deskOrder_${filter.name}", keys.joinToString("\n")).apply()
        deskOrderVersion++
    }

    /** The desk turns to this shelf (asked from a desk page), then forgets it. */
    var deskShelf by mutableStateOf<com.chethan616.clearpdf.ui.home.DeskFilter?>(null)

    // ---- Folders (#192) ------------------------------------------------------------------------

    /** The folders on the desk: one list for the whole app, as the notes are. */
    val folders = com.chethan616.clearpdf.notes.Folders.shared(app)

    /** The folder open over the desk (its id), or null. */
    var openFolder by mutableStateOf<String?>(null)
        private set

    /** Open folder [id]'s page over the desk. */
    fun openFolderPage(id: String) {
        if (folders.get(id) == null) return
        deskPages.clear()
        homeTab = com.chethan616.clearpdf.ui.home.HomeTab.Home
        openFolder = id
    }

    fun closeFolder() {
        openFolder = null
    }

    /** A folder being named (a new one, or one renamed), asked once the menu that asked has folded away. */
    var folderNaming by mutableStateOf<com.chethan616.clearpdf.ui.home.FolderNaming?>(null)

    /** The folder picker: what is being put in a folder, and where it unfolds from. */
    var folderPicking by mutableStateOf<com.chethan616.clearpdf.ui.home.FolderPick?>(null)

    /** The folder whose icon is being chosen, or the one about to be deleted (their ids). */
    var folderIconFor by mutableStateOf<String?>(null)
    var folderDeleting by mutableStateOf<String?>(null)

    /** The folder a picture is being picked for (the photo picker is open). */
    var folderPictureFor: String? = null

    /** The folder [target] is in, if it is in one. */
    fun folderOf(target: com.chethan616.clearpdf.ui.home.FolderTarget): com.chethan616.clearpdf.notes.Folder? = when (target) {
        is com.chethan616.clearpdf.ui.home.FolderTarget.OfNote -> notes.get(target.id)?.folder?.takeIf { it.isNotEmpty() }?.let(folders::get)
        is com.chethan616.clearpdf.ui.home.FolderTarget.OfFile -> folders.holding(target.row.key)
    }

    /**
     * [target] into folder [id]: a note moves off the desk into it (when it was written stays as it
     * was), a document is listed in it. A word says where it went, with the way there.
     */
    fun putInFolder(target: com.chethan616.clearpdf.ui.home.FolderTarget, id: String) {
        val f = folders.get(id) ?: return
        if (folderOf(target)?.id == id) return
        val note = target is com.chethan616.clearpdf.ui.home.FolderTarget.OfNote
        when (target) {
            is com.chethan616.clearpdf.ui.home.FolderTarget.OfNote -> notes.moveToFolder(target.id, id)
            is com.chethan616.clearpdf.ui.home.FolderTarget.OfFile ->
                folders.add(id, com.chethan616.clearpdf.notes.FolderFile(target.row.key, target.row.name, target.row.size))
        }
        if (openFolder != id) tell(text(if (note) R.string.folder_moved else R.string.folder_added, f.name), text(R.string.common_open)) { openFolderPage(id) }
    }

    /** [target] out of its folder: a note goes back on the desk, a document leaves the folder's list. */
    fun takeOutOfFolder(target: com.chethan616.clearpdf.ui.home.FolderTarget) {
        when (target) {
            is com.chethan616.clearpdf.ui.home.FolderTarget.OfNote -> notes.moveToFolder(target.id, "")
            is com.chethan616.clearpdf.ui.home.FolderTarget.OfFile -> folders.remove(target.row.key)
        }
    }

    /** A new folder called [name]: [then] goes into it, or else it opens. */
    fun newFolder(name: String, then: com.chethan616.clearpdf.ui.home.FolderTarget?) {
        if (name.isBlank()) return
        val f = folders.create(name)
        if (then != null) putInFolder(then, f.id) else openFolderPage(f.id)
    }

    /** Folder [id] gone. What was in it goes back to the desk: no note or document is deleted. */
    fun deleteFolder(id: String) {
        notes.emptyFolder(id)
        folders.delete(id)
        appPrefs.edit().remove("deskOrder_folder_$id").apply()
        if (openFolder == id) openFolder = null
    }

    /** A new note (a list, a mind map) made in folder [id], straight into the editor. */
    fun newNoteIn(kind: com.chethan616.clearpdf.notes.NoteKind, id: String) {
        if (kind == com.chethan616.clearpdf.notes.NoteKind.Map) {
            val note = com.chethan616.clearpdf.ui.notes.MindDoc(com.chethan616.clearpdf.ui.notes.MindNode("")).asNote().copy(folder = id)
            notes.add(note)
            openNote = note.id
            return
        }
        val items = if (kind == com.chethan616.clearpdf.notes.NoteKind.List) listOf(com.chethan616.clearpdf.notes.checkItem("")) else emptyList()
        openNote = notes.create(kind, items = items, folder = id).id
    }

    /** The picture picked for [folderPictureFor]'s icon, copied in beside the notes' pictures. */
    fun onFolderPicture(uri: Uri?) {
        val id = folderPictureFor ?: return
        folderPictureFor = null
        uri ?: return
        viewModelScope.launch {
            val name = notes.importImage(uri) ?: return@launch tell(text(R.string.common_file_unreadable))
            if (folders.get(id) != null) folders.setIcon(id, name) else withContext(Dispatchers.IO) { notes.file(name).delete() }
        }
    }

    /** The order the user dragged folder [id]'s cards into (their keys), or empty: the folder's own. */
    fun folderOrder(id: String): List<String> =
        appPrefs.getString("deskOrder_folder_$id", null)?.split('\n')?.filter { it.isNotBlank() }.orEmpty()

    fun saveFolderOrder(id: String, keys: List<String>) {
        appPrefs.edit().putString("deskOrder_folder_$id", keys.joinToString("\n")).apply()
        deskOrderVersion++
    }

    /**
     * Folder [f]'s documents as the desk shows them: Recent's own row for each one it knows, else one
     * made from what the folder kept of it (a document Recent let go of, or one only on the phone).
     */
    fun folderRows(f: com.chethan616.clearpdf.notes.Folder): List<com.chethan616.clearpdf.ui.home.FileRow> {
        val known = knownRows().associateBy { it.key }
        return f.files.map { d ->
            known[d.uri] ?: com.chethan616.clearpdf.ui.home.FileRow(d.uri, d.name, thumbPathFor(d.uri), locationOf(d.uri), d.added, d.size, false) { openForReading(Uri.parse(d.uri)) }
        }
    }

    /** Files opens on Recent (the Recent card or widget asked). */
    var filesShowRecent by mutableStateOf(false)

    /** Lists as a grid instead of rows (remembered). */
    private var gridViewState by mutableStateOf(appPrefs.getBoolean("gridView", false))
    var gridView: Boolean
        get() = gridViewState
        set(v) {
            gridViewState = v
            appPrefs.edit().putBoolean("gridView", v).apply()
        }

    /** Starred: 0 by date, 1 by name. */
    private var starSortState by mutableStateOf(appPrefs.getInt("starSort", 0))
    var starSort: Int
        get() = starSortState
        set(v) {
            starSortState = v
            appPrefs.edit().putInt("starSort", v).apply()
        }

    /** Bumped when a preference shown on screen changes outside Compose state. */
    var prefsChanged by mutableStateOf(0)

    val thumbnails = com.chethan616.clearpdf.engine.Thumbnails(app)

    var localFiles by mutableStateOf<List<com.chethan616.clearpdf.engine.LocalPdf>>(emptyList())
        private set
    var scanning by mutableStateOf(false)
        private set
    var hasFileAccess by mutableStateOf(com.chethan616.clearpdf.engine.LocalFiles.hasAccess(app))
        private set
    private var lastScan = 0L

    /** The app's version, as the About page shows it. */
    val appVersion: String = runCatching { app.packageManager.getPackageInfo(app.packageName, 0).versionName }.getOrNull() ?: "?"

    /** Look for the PDFs on the phone (at most every half minute unless [force]d). */
    fun scanLocal(force: Boolean = false) {
        hasFileAccess = com.chethan616.clearpdf.engine.LocalFiles.hasAccess(getApplication())
        val now = System.currentTimeMillis()
        if (!force && now - lastScan < 30_000 && localFiles.isNotEmpty()) return
        lastScan = now
        viewModelScope.launch {
            scanning = true
            localFiles = withContext(Dispatchers.IO) { com.chethan616.clearpdf.engine.LocalFiles.scan(getApplication()) }
            scanning = false
        }
    }

    /** Adding a folder to On this device: the activity opens the system's folder picker. */
    val accessRequests = Channel<Unit>(Channel.CONFLATED)

    fun requestFileAccess() {
        accessRequests.trySend(Unit)
    }

    /** The folders On this device lists, with their names. */
    fun localFolders(): List<Pair<Uri, String>> {
        val app = getApplication<Application>()
        return com.chethan616.clearpdf.engine.LocalFiles.folders(app).map { it to com.chethan616.clearpdf.engine.LocalFiles.folderName(app, it) }
    }

    /** A folder chosen in the picker: list its PDFs from now on. */
    fun addLocalFolder(tree: Uri) {
        com.chethan616.clearpdf.engine.LocalFiles.addFolder(getApplication(), tree)
        hasFileAccess = com.chethan616.clearpdf.engine.LocalFiles.hasAccess(getApplication())
        scanLocal(force = true)
    }

    /** Stop listing [tree]. */
    fun removeLocalFolder(tree: Uri) {
        com.chethan616.clearpdf.engine.LocalFiles.removeFolder(getApplication(), tree)
        hasFileAccess = com.chethan616.clearpdf.engine.LocalFiles.hasAccess(getApplication())
        scanLocal(force = true)
    }

    /** Back from the access page (or the app resumed): look again. */
    /** A note a home screen widget asked for, opened once the notes have loaded. */
    fun openNoteFromWidget(id: String) {
        viewModelScope.launch {
            snapshotFlow { notes.loaded }.first { it }
            if (notes.get(id) != null) openNote = id
        }
    }

    fun onResumed() {
        pdfRecentsCards = appPrefs.getBoolean(PDF_RECENTS_CARDS, false)
        notes.reload()
        val had = hasFileAccess
        hasFileAccess = com.chethan616.clearpdf.engine.LocalFiles.hasAccess(getApplication())
        if (hasFileAccess && !had) scanLocal(force = true)
        refreshRecents()
    }

    /** What [uri]'s thumbnail is drawn from: the file itself, the app's working copy, or the document. */
    private fun thumbPathFor(uri: String): String? {
        val u = Uri.parse(uri)
        return when (u.scheme) {
            "file" -> u.path
            else -> files.existingCopy(u)?.absolutePath ?: uri
        }
    }

    /**
     * Recent's rows, made once per change of the list: making one looks for the file's working copy
     * on disk and its place, which the desk and Files must not do again on every recomposition.
     */
    fun recentRows(): List<com.chethan616.clearpdf.ui.home.FileRow> {
        val all = knownRows()
        recentOnlyMemo?.let { (from, rows) -> if (from === all) return rows }
        val keep = recentList.filter { !it.starOnly }.map { it.uri }.toHashSet()
        val rows = all.filter { it.key in keep }
        recentOnlyMemo = all to rows
        return rows
    }

    private var recentOnlyMemo: Pair<List<com.chethan616.clearpdf.ui.home.FileRow>, List<com.chethan616.clearpdf.ui.home.FileRow>>? = null

    /** Every file Recent knows: those read lately and those only starred. */
    private fun knownRows(): List<com.chethan616.clearpdf.ui.home.FileRow> {
        val list = recentList
        recentRowsMemo?.let { (from, rows) -> if (from === list) return rows }
        val rows = list.map { r ->
            com.chethan616.clearpdf.ui.home.FileRow(r.uri, r.name, thumbPathFor(r.uri), locationOf(r.uri), r.opened, r.size, r.starred) { openForReading(Uri.parse(r.uri)) }
        }
        recentRowsMemo = list to rows
        return rows
    }

    private var recentRowsMemo: Pair<List<RecentFile>, List<com.chethan616.clearpdf.ui.home.FileRow>>? = null

    fun starredRows(): List<com.chethan616.clearpdf.ui.home.FileRow> = knownRows().filter { it.starred }.let { l ->
        if (starSort == 1) l.sortedBy { it.name.lowercase() } else l.sortedByDescending { it.date }
    }

    fun localRows(): List<com.chethan616.clearpdf.ui.home.FileRow> {
        // a file opened from another app is known by a different address than the scan's path,
        // so stars are matched by the file itself (name and size)
        val stars = recentList.filter { it.starred }.flatMap { listOf(it.uri, sameFile(it.name, it.size)) }.toSet()
        return localFiles.map { f ->
            val key = f.uri.toString()
            com.chethan616.clearpdf.ui.home.FileRow(key, f.name, f.path ?: key, f.folder, f.modified, f.size, key in stars || sameFile(f.name, f.size) in stars) { openForReading(f.uri) }
        }
    }

    private fun sameFile(name: String, size: Long) = "$name|$size"

    /** Files whose names contain [query]: the phone's and Recent's, each file once. */
    fun searchFiles(query: String): List<com.chethan616.clearpdf.ui.home.FileRow> {
        val q = query.trim().lowercase()
        val all = localRows() + recentRows()
        return all.filter { q in it.name.lowercase() }.distinctBy { it.key }.distinctBy { sameFile(it.name, it.size) }
    }

    /** Where [uri] lives, as Files names it ("Downloads", "This device" …). */
    fun locationOfDocument(uri: String): String = locationOf(uri)

    private fun locationOf(uri: String): String = runCatching { files.displayLocation(Uri.parse(uri)) }.getOrDefault(text(R.string.files_location_this_device))

    fun clearRecents() {
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                // starred files stay: the stars live with them
                val keep = recents.list().filter { it.starred }
                recents.clear()
                keep.reversed().forEach { recents.touch(it) }
            }
            refreshRecents()
        }
    }

    fun removeRecent(key: String) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { recents.remove(setOf(key)) }
            refreshRecents()
        }
    }

    /** What to do with the next PDF opened from a tool tile (Home, Tools). */
    private var pendingTool: com.chethan616.clearpdf.ui.home.FileTool? = null

    /** A tool that starts by choosing a PDF: pick one, open it, then start the tool. */
    fun toolForFile(tool: com.chethan616.clearpdf.ui.home.FileTool) {
        pendingTool = tool
        pickFiles(FilePickKind.Open)
    }

    /** Open [row] and start [tool] on it. */
    fun openFor(row: com.chethan616.clearpdf.ui.home.FileRow, tool: com.chethan616.clearpdf.ui.home.FileTool) {
        pendingTool = tool
        row.open()
    }

    /** A document just opened: start the tool it was opened for, if any. */
    private fun startPendingTool(doc: OpenDocument) {
        val t = pendingTool ?: return
        pendingTool = null
        when (t) {
            FileTool.Edit -> enterTool(doc, ViewerTool.Edit)
            FileTool.ReadAloud -> startReadAloud(doc)
            FileTool.FillSign -> enterTool(doc, ViewerTool.FillSign)
            FileTool.Comment -> enterTool(doc, ViewerTool.Comment)
            FileTool.Organize -> { organizing = true; doc.controller.pagesOpen = true }
            FileTool.Compress -> openCompress(doc)
            FileTool.Export -> openExport(doc)
            FileTool.Split -> if (doc.isOffice) tell(text(R.string.msg_split_pdf_only)) else toolScreen = ToolScreen.Split(doc)
            FileTool.Protect -> openProtect(doc)
            FileTool.Crop -> openCrop(doc)
            FileTool.Ocr -> recognizeText(doc)
            FileTool.ToText -> exportDocument(doc, "txt")
            FileTool.FindFields -> detectFields(doc)
            FileTool.Unlock -> if (doc.info.encrypted) removePassword(doc) else tell(text(R.string.msg_no_password))
        }
    }

    /** A file row's local file, for sharing and the like: the file itself, or a fresh copy. */
    private suspend fun localFileOf(row: com.chethan616.clearpdf.ui.home.FileRow): File? = withContext(Dispatchers.IO) {
        val u = Uri.parse(row.key)
        runCatching { if (u.scheme == "file") File(requireNotNull(u.path)) else files.workingCopy(u) }.getOrNull()
    }

    /** Files ticked in Home's lists (a long press starts it), keyed by where they are. */
    val selectedFiles = androidx.compose.runtime.mutableStateMapOf<String, com.chethan616.clearpdf.ui.home.FileRow>()

    fun toggleSelected(row: com.chethan616.clearpdf.ui.home.FileRow) {
        if (selectedFiles.remove(row.key) == null) selectedFiles[row.key] = row
    }

    /** Several PDFs to the share sheet at once. */
    fun shareFiles(rows: List<com.chethan616.clearpdf.ui.home.FileRow>) {
        handOut {
            val local = rows.mapNotNull { r -> localFileOf(r)?.let { it to r.name } }
            if (local.isEmpty()) error(text(R.string.msg_files_unreadable))
            sendIntent(withContext(Dispatchers.IO) { files.shareableAll(local) })
        }
    }

    /** Combine the ticked files, in the order shown. */
    fun combineSelected(rows: List<com.chethan616.clearpdf.ui.home.FileRow>) {
        combineFiles.clear()
        rows.take(12).forEach { combineFiles.add(PickedFile(Uri.parse(it.key), it.name, it.size)) }
        toolScreen = ToolScreen.Combine(null)
    }

    fun removeRecents(rows: List<com.chethan616.clearpdf.ui.home.FileRow>) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { recents.remove(rows.map { it.key }.toSet()) }
            refreshRecents()
        }
    }

    fun shareFile(row: com.chethan616.clearpdf.ui.home.FileRow) {
        handOut {
            val f = localFileOf(row) ?: error(text(R.string.common_file_unreadable))
            sendIntent(listOf(withContext(Dispatchers.IO) { files.shareable(f, row.name) }))
        }
    }

    fun printFile(row: com.chethan616.clearpdf.ui.home.FileRow) {
        viewModelScope.launch {
            val f = localFileOf(row) ?: return@launch tell(text(R.string.common_file_unreadable))
            prints.trySend(f to row.name)
        }
    }

    fun openWith(row: com.chethan616.clearpdf.ui.home.FileRow) {
        handOut {
            val f = localFileOf(row) ?: error(text(R.string.common_file_unreadable))
            val uri = withContext(Dispatchers.IO) { files.shareable(f, row.name) }
            Intent(Intent.ACTION_VIEW).setDataAndType(uri, DocumentTypes.mimeOf(row.name)).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    fun renameFile(row: com.chethan616.clearpdf.ui.home.FileRow, newName: String) {
        viewModelScope.launch {
            // an office document keeps its extension when the new name leaves it out
            val typed = newName.trim()
            val wordExt = row.name.substringAfterLast('.', "").takeIf { DocumentTypes.isOfficeName(row.name) }
            val name = DocumentFiles.safeName(if (wordExt != null && !DocumentTypes.isOfficeName(typed)) "$typed.$wordExt" else typed)
            val u = Uri.parse(row.key)
            val ok = withContext(Dispatchers.IO) {
                runCatching {
                    when {
                        u.scheme == "file" -> {
                            val f = File(requireNotNull(u.path))
                            val target = File(f.parentFile, name)
                            require(!target.exists()) { text(R.string.msg_rename_exists, name) }
                            require(f.renameTo(target)) { text(R.string.msg_rename_failed) }
                            recents.remove(setOf(row.key))
                            recents.touch(RecentFile(Uri.fromFile(target).toString(), name, System.currentTimeMillis(), 0, target.length()))
                            bookmarkStore.move(row.key, Uri.fromFile(target).toString())
                            Uri.fromFile(target).toString()
                        }
                        // what the tools saved to Downloads: MediaStore entries keep their address when renamed
                        u.authority == android.provider.MediaStore.AUTHORITY -> {
                            val values = android.content.ContentValues().apply { put(android.provider.MediaStore.MediaColumns.DISPLAY_NAME, name) }
                            require(getApplication<Application>().contentResolver.update(u, values, null, null) > 0) { text(R.string.msg_rename_not_here) }
                            recents.update(row.key) { it.copy(name = name) }
                            row.key
                        }
                        else -> {
                            val renamed = android.provider.DocumentsContract.renameDocument(getApplication<Application>().contentResolver, u, name)
                                ?: error(text(R.string.msg_rename_not_here))
                            recents.remove(setOf(row.key))
                            recents.touch(RecentFile(renamed.toString(), name, System.currentTimeMillis(), 0, files.size(renamed) ?: 0))
                            bookmarkStore.move(row.key, renamed.toString())
                            renamed.toString()
                        }
                    }
                }
            }
            // in a folder it stays there, under its new name (#192)
            ok.onSuccess { folders.renamed(row.key, it, name) }.onFailure { tell(it.userMessage) }
            refreshRecents()
            scanLocal(force = true)
        }
    }

    fun duplicateFile(row: com.chethan616.clearpdf.ui.home.FileRow) {
        viewModelScope.launch {
            val f = localFileOf(row) ?: return@launch tell(text(R.string.common_file_unreadable))
            // the copy keeps the file's own type: "Report copy.docx", not "Report.docx copy.pdf" (#185)
            val ext = row.name.substringAfterLast('.', "").ifEmpty { "pdf" }
            val name = row.name.substringBeforeLast('.') + " copy." + ext
            val copy = withContext(Dispatchers.IO) { File(getApplication<Application>().cacheDir, "dup-${System.nanoTime()}.$ext").also { f.copyTo(it, overwrite = true) } }
            val uri = withContext(Dispatchers.IO) { files.saveToDownloads(copy, name, com.chethan616.clearpdf.engine.DocumentTypes.mimeOf(name)).also { copy.delete() } }
            tell(text(R.string.msg_duplicated, name), text(R.string.common_open)) { openForReading(uri) }
            scanLocal(force = true)
        }
    }

    private var copyRow: com.chethan616.clearpdf.ui.home.FileRow? = null

    fun saveFileCopy(row: com.chethan616.clearpdf.ui.home.FileRow) {
        copyRow = row
        saveCopyRequests.trySend(row.name)
    }

    /** The place chosen for a file row's Save a copy. */
    fun rowCopyTo(target: Uri?): Boolean {
        val row = copyRow ?: return false
        copyRow = null
        if (target == null) return true
        viewModelScope.launch {
            val f = localFileOf(row) ?: return@launch tell(text(R.string.common_file_unreadable))
            runCatching { withContext(Dispatchers.IO) { files.writeBack(f, target) } }
                .onSuccess { tell(text(R.string.msg_saved_copy)) }.onFailure { tell(it.userMessage) }
        }
        return true
    }

    val trash = com.chethan616.clearpdf.engine.RecentlyDeleted(files.createdDir, File(app.noBackupFilesDir, "trash"), app.contentResolver)
    var trashOpen by mutableStateOf(false)
    var trashEntries by mutableStateOf(emptyList<com.chethan616.clearpdf.engine.RecentlyDeleted.Entry>())
        private set

    fun refreshTrash() {
        viewModelScope.launch {
            runCatching { withContext(Dispatchers.IO) { trash.entries() } }
                .onSuccess { trashEntries = it }.onFailure { tell(it.userMessage) }
        }
    }

    init {
        refreshTrash()
        com.chethan616.clearpdf.engine.TrashCleanup.schedule(app)
    }

    fun restoreTrash(entry: com.chethan616.clearpdf.engine.RecentlyDeleted.Entry) {
        viewModelScope.launch {
            runCatching {
                val target = withContext(Dispatchers.IO) { trash.restore(entry) }
                val key = target.toString()
                val name = files.displayNameRaw(target)
                val size = files.size(target) ?: 0L
                if (folders.get(entry.folder) != null) folders.add(entry.folder, com.chethan616.clearpdf.notes.FolderFile(key, name, size))
                withContext(Dispatchers.IO) {
                    recents.touch(RecentFile(key, name, System.currentTimeMillis(), 0, size, starred = entry.starred))
                }
                refreshRecents()
                scanLocal(force = true)
                tell(text(R.string.trash_restored, name))
            }.onFailure { tell(it.userMessage) }
            refreshTrash()
        }
    }

    fun eraseTrash(entry: com.chethan616.clearpdf.engine.RecentlyDeleted.Entry) {
        viewModelScope.launch {
            runCatching { withContext(Dispatchers.IO) { trash.delete(entry) } }.onFailure { tell(it.userMessage) }
            refreshTrash()
        }
    }

    fun deleteFile(row: com.chethan616.clearpdf.ui.home.FileRow) {
        viewModelScope.launch {
            val u = Uri.parse(row.key)
            if (trash.manages(u)) {
                if (windows.any { window -> window.openDocuments.any { it.source == u } }) {
                    tell(text(R.string.trash_close_first))
                    return@launch
                }
                val folder = folders.holding(row.key)?.id
                runCatching {
                    val entry = withContext(Dispatchers.IO) { trash.move(u, folder, row.starred, if (u.scheme == "file") null else row.name) }
                    withContext(Dispatchers.IO) { recents.remove(setOf(row.key)) }
                    folders.remove(row.key)
                    tell(text(R.string.trash_moved, row.name), text(R.string.common_undo)) { restoreTrash(entry) }
                }.onFailure { tell(it.userMessage) }
                refreshTrash()
                refreshRecents()
                scanLocal(force = true)
                return@launch
            }
            val ok = withContext(Dispatchers.IO) {
                runCatching {
                    when {
                        u.scheme == "file" -> require(File(requireNotNull(u.path)).delete()) { text(R.string.msg_delete_failed) }
                        u.authority == android.provider.MediaStore.AUTHORITY ->
                            require(getApplication<Application>().contentResolver.delete(u, null, null) > 0) { text(R.string.msg_delete_failed) }
                        else -> require(android.provider.DocumentsContract.deleteDocument(getApplication<Application>().contentResolver, u)) { text(R.string.msg_delete_failed) }
                    }
                    recents.remove(setOf(row.key))
                }
            }
            ok.onFailure { tell(it.userMessage) }.onSuccess { folders.remove(row.key); tell(text(R.string.msg_file_deleted, row.name)) }
            refreshRecents()
            scanLocal(force = true)
        }
    }

    /** Photos: pick pictures and make them into a PDF (Create PDF from the photo picker). */
    val photoPicks = Channel<Unit>(Channel.CONFLATED)

    fun pickPhotosToPdf() {
        photoPicks.trySend(Unit)
    }

    fun onPhotosPicked(uris: List<Uri>) {
        if (photosForScan) {
            photosForScan = false
            if (uris.isNotEmpty()) addScanPhotos(uris)
            return
        }
        if (uris.isNotEmpty()) onFilesPicked(FilePickKind.Create, uris)
    }

    // ---- Form auto-suggestions -----------------------------------------------------------------

    var formSuggestions by mutableStateOf(appPrefs.getBoolean("formSuggestions", true))
        private set

    fun updateFormSuggestions(on: Boolean) {
        formSuggestions = on
        appPrefs.edit().putBoolean("formSuggestions", on).apply()
    }

    /** Words typed into form fields before, newest first. */
    fun suggestionsFor(prefix: String): List<String> {
        if (!formSuggestions || prefix.isBlank()) return emptyList()
        val all = appPrefs.getString("suggestions", "").orEmpty().split('\n').filter { it.isNotBlank() }
        return all.filter { it.startsWith(prefix, ignoreCase = true) && !it.equals(prefix, ignoreCase = true) }.take(3)
    }

    fun rememberSuggestion(value: String) {
        if (!formSuggestions || value.isBlank() || value.length > 200) return
        val all = appPrefs.getString("suggestions", "").orEmpty().split('\n').filter { it.isNotBlank() && it != value }
        appPrefs.edit().putString("suggestions", (listOf(value) + all).take(200).joinToString("\n")).apply()
    }

    fun clearFormSuggestions() {
        appPrefs.edit().remove("suggestions").apply()
        tell(text(R.string.msg_suggestions_cleared))
    }

    // ---- Selecting a comment ------------------------------------------------------------------

    /** The comment tapped: its panel shows over the viewer. */
    var selectedComment by mutableStateOf<Pair<OpenDocument, com.chethan616.clearpdf.core.CommentInfo>?>(null)

    /** A tap at [at]: select the comment there (the top one), if any. */
    fun tapComment(doc: OpenDocument, at: PagePoint?): Boolean {
        if (at == null) return false
        val hit = doc.comments.lastOrNull { c ->
            c.page.toInt() == at.page && c.replyTo == null && c.state == null && c.rect.size == 4 &&
                at.x in (c.rect[0] - 4)..(c.rect[2] + 4) && at.y in (c.rect[1] - 4)..(c.rect[3] + 4)
        } ?: return false
        selectedComment = doc to hit
        return true
    }

    private fun commentArgs(c: com.chethan616.clearpdf.core.CommentInfo) = mapOf("page" to c.page.toInt() + 1, "index" to c.index.toInt() + 1)

    fun deleteComment(doc: OpenDocument, c: com.chethan616.clearpdf.core.CommentInfo) {
        selectedComment = null
        runTool(doc, "comment_delete", commentArgs(c))
    }

    fun eraseInk(
        doc: OpenDocument,
        page: Int,
        path: List<androidx.compose.ui.geometry.Offset>,
        radius: Float,
        onDone: (Boolean) -> Unit,
        onError: () -> Unit,
    ) {
        runTool(
            doc, "comment_erase",
            mapOf(
                "page" to page + 1,
                "path" to path.map { listOf(it.x.toDouble(), it.y.toDouble()) },
                "radius" to radius.toDouble(),
            ),
            onError = onError,
        ) { result -> onDone(!result.has("erased")) }
    }

    fun undoDrawErase(doc: OpenDocument) {
        runTool(doc, "edit_undo")
    }

    fun redoDrawErase(doc: OpenDocument) {
        runTool(doc, "edit_redo")
    }

    fun recolorComment(doc: OpenDocument, c: com.chethan616.clearpdf.core.CommentInfo, color: androidx.compose.ui.graphics.Color) {
        runTool(doc, "comment_edit", commentArgs(c) + ("color" to color.hex())) { reselect(doc, c) }
    }

    /** Change a comment's opacity or line width (one undo step each). */
    fun styleComment(doc: OpenDocument, c: com.chethan616.clearpdf.core.CommentInfo, style: Map<String, Any?>) {
        runTool(doc, "comment_edit", commentArgs(c) + style) { reselect(doc, c) }
    }

    fun editCommentText(doc: OpenDocument, c: com.chethan616.clearpdf.core.CommentInfo, text: String) {
        runTool(doc, "comment_edit", commentArgs(c) + ("contents" to text)) { reselect(doc, c) }
    }

    fun moveComment(doc: OpenDocument, c: com.chethan616.clearpdf.core.CommentInfo, dx: Float, dy: Float) {
        runTool(doc, "comment_edit", commentArgs(c) + ("move" to listOf(dx.toDouble(), dy.toDouble()))) { reselect(doc, c) }
    }

    /** Put a comment in a new rectangle (points, top-left origin): a resize. */
    fun resizeComment(doc: OpenDocument, c: com.chethan616.clearpdf.core.CommentInfo, rect: List<Float>) {
        runTool(doc, "comment_edit", commentArgs(c) + ("rect" to rect.map { it.toDouble() })) { reselect(doc, c) }
    }

    /** Move or resize a Fill & Sign element, keeping it selected. */
    fun moveFill(doc: OpenDocument, c: com.chethan616.clearpdf.core.CommentInfo, dx: Float, dy: Float) {
        runTool(doc, "comment_edit", commentArgs(c) + ("move" to listOf(dx.toDouble(), dy.toDouble()))) {
            selectedFill = doc.comments.firstOrNull { it.page == c.page && it.index == c.index }
        }
    }

    fun resizeFill(doc: OpenDocument, c: com.chethan616.clearpdf.core.CommentInfo, rect: List<Float>) {
        runTool(doc, "comment_edit", commentArgs(c) + ("rect" to rect.map { it.toDouble() })) {
            selectedFill = doc.comments.firstOrNull { it.page == c.page && it.index == c.index }
        }
    }

    /** After an edit the comment is read again (same page and position). */
    private fun reselect(doc: OpenDocument, c: com.chethan616.clearpdf.core.CommentInfo) {
        val again = doc.comments.firstOrNull { it.page == c.page && it.index == c.index }
        selectedComment = again?.let { doc to it }
    }

    /** The Fill & Sign element tapped (its menu shows over it). */
    var selectedFill by mutableStateOf<com.chethan616.clearpdf.core.CommentInfo?>(null)

    /** Make a Fill & Sign element [factor] times bigger, about its top-left corner. */
    fun scaleFill(doc: OpenDocument, c: com.chethan616.clearpdf.core.CommentInfo, factor: Float) {
        if (c.rect.size < 4) return
        val w = (c.rect[2] - c.rect[0]) * factor
        val h = (c.rect[3] - c.rect[1]) * factor
        if (w < 3f || h < 3f || w > 2000f || h > 2000f) return
        val rect = listOf(c.rect[0], c.rect[1], c.rect[0] + w, c.rect[1] + h).map { it.toDouble() }
        runTool(doc, "comment_edit", commentArgs(c) + ("rect" to rect)) {
            selectedFill = doc.comments.firstOrNull { it.page == c.page && it.index == c.index }
        }
    }

    /**
     * Page [page]'s text reflowed into paragraphs from its text layer: lines are joined until one
     * ends a sentence well short of the line width, or a heading-like short line stands alone.
     */
    suspend fun reflowParagraphs(doc: OpenDocument, page: Int): List<com.chethan616.clearpdf.ui.viewer.Paragraph> {
        val eng = engine ?: return emptyList()
        val text = runCatching { eng.command { pagePlainText(doc.id, page.toUInt()) } }.getOrDefault("")
        val lines = text.lines().map { it.trim() }
        if (lines.none { it.isNotEmpty() }) return emptyList()
        val longest = lines.maxOf { it.length }.coerceAtLeast(1)
        val out = mutableListOf<com.chethan616.clearpdf.ui.viewer.Paragraph>()
        val current = StringBuilder()
        fun flush() {
            if (current.isNotBlank()) {
                out += com.chethan616.clearpdf.ui.viewer.Paragraph(page, out.size + 1, current.toString().trim(), floatArrayOf(0f, 0f, 0f, 0f), "", 12f, false, false, null)
            }
            current.clear()
        }
        for (line in lines) {
            if (line.isEmpty()) {
                flush()
                continue
            }
            // a hyphen at a line's end joins the word across it
            if (current.endsWith("-")) current.setLength(current.length - 1) else if (current.isNotEmpty()) current.append(' ')
            current.append(line)
            val short = line.length < longest * 0.6
            if (short && (line.last() in ".!?:" || line.length < longest * 0.35)) flush()
        }
        flush()
        return out
    }

    // Last in the class: initializers and init blocks run in source order, and this coroutine can run
    // straight away (a started engine) or on another thread, so every property must exist first.
    init {
        // Remove generated quote notes that were never edited. The editable starter note remains.
        viewModelScope.launch {
            snapshotFlow { notes.loaded }.first { it }
            migrateStarterList()
            val res = getApplication<Application>().resources
            notes.all.filter { it.thought != 0L }.forEach { n ->
                val seed = com.chethan616.clearpdf.notes.thoughtFor(res, n.thought)
                val untouched = (n.title == seed.quote && n.body == seed.reflection) || (n.title.isBlank() && n.body.isBlank())
                if (untouched && n.images.isEmpty() && n.audio == null) notes.delete(n.id)
            }
        }
        viewModelScope.launch {
            application.engine.await().onSuccess { engine = it }.onFailure { engineProblem = it.userMessage }
            refreshRecents()
            // the signers the reader trusts, before any signature is checked
            // (a document opened from another app meanwhile is checked again)
            engine?.let { eng ->
                if (withContext(Dispatchers.IO) { trustedCerts.files().isNotEmpty() }) {
                    runCatching { applyTrust(eng) }
                    document?.let { loadSignatures(eng, it) }
                }
            }
        }
    }

    /** Upgrade only the untouched demo checklist from older installs, leaving user lists alone. */
    private fun migrateStarterList() {
        if (appPrefs.getBoolean("starterListMigrated", false)) return
        val legacy = listOf(
            listOf("Shopping List", "Vegetables", "Fruits", "Grocery"),
            listOf("قائمة التسوق", "خضروات", "فواكه", "بقالة"),
            listOf("Einkaufsliste", "Gemüse", "Obst", "Lebensmittel"),
            listOf("Lista de la compra", "Verduras", "Fruta", "Despensa"),
            listOf("Liste de courses", "Légumes", "Fruits", "Épicerie"),
            listOf("Lista della spesa", "Verdure", "Frutta", "Dispensa"),
            listOf("Lista de compras", "Legumes", "Fruta", "Mercearia"),
            listOf("Lista de compras", "Legumes", "Frutas", "Mercado"),
            listOf("Список покупок", "Овощи", "Фрукты", "Продукты"),
        )
        val title = text(R.string.seed_list_title)
        val taskLabels = listOf(text(R.string.seed_list_1), text(R.string.seed_list_2), text(R.string.seed_list_3))
        notes.all.filter { it.kind == com.chethan616.clearpdf.notes.NoteKind.List && it.items.size == 3 && it.body.isBlank() && it.images.isEmpty() }.forEach { note ->
            val old = legacy.firstOrNull { seed -> note.title == seed[0] && note.items.map { it.text } == seed.drop(1) }
            if (old != null) notes.put(note.copy(title = title, items = note.items.mapIndexed { index, item -> item.copy(text = taskLabels[index], done = false) }))
        }
        appPrefs.edit().putBoolean("starterListMigrated", true).apply()
    }
}

/** The most files Create PDF converts at once. */
private const val MAX_CREATE_FILES = 12

/** A green banner saying a job worked, with the way to undo it. */
class SuccessBanner(val text: String, val undo: (() -> Unit)?)

/** The largest Markdown file opened as a note (8 MB); a larger one opens as pages. */
private const val MAX_MARKDOWN = 8L shl 20

/**
 * A Markdown file opened as a note: where it came from, its working copy and name, its text as
 * opened, whether another app handed it over, whether the app may write back to it, when it was
 * last changed, and the folder it sits in when the app can see it (for its pictures).
 */
class OpenedMarkdown(
    val uri: Uri,
    val file: File,
    val name: String,
    val text: String,
    val fromOtherApp: Boolean,
    val writable: Boolean,
    val modified: Long,
    val folder: File?,
)

/** A picture file opened in the photo editor: where it came from, its working copy, and whether another app handed it over. */
data class OpenedImage(val uri: Uri, val file: File, val fromOtherApp: Boolean)

/** A mind map file (OPML) opened to look at: where it came from, its name, the map, and whether another app handed it over. */
internal data class OpenedMap(val uri: Uri, val name: String, val doc: com.chethan616.clearpdf.ui.notes.MindDoc, val fromOtherApp: Boolean)
