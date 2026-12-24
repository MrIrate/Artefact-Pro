package com.chethan616.clearpdf

import android.app.ActivityManager
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.print.PageRange
import android.print.PrintAttributes
import android.print.PrintDocumentAdapter
import android.print.PrintDocumentInfo
import android.print.PrintManager
import android.provider.Settings
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.LaunchedEffect
import androidx.core.content.FileProvider
import androidx.core.content.IntentCompat
import androidx.lifecycle.lifecycleScope
import com.chethan616.clearpdf.engine.DocumentTypes
import com.chethan616.clearpdf.ui.ClearApp
import com.chethan616.clearpdf.ui.AppViewModel
import com.chethan616.clearpdf.ui.FilePickKind
import com.chethan616.clearpdf.ui.glass.GlassSettings
import java.io.File
import java.io.FileOutputStream
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * The main window is a single task for the launcher, widgets and external opens. [WindowActivity]
 * also uses this viewer for split screen and for PDFs with their own card in Android Recents.
 */
open class MainActivity : ComponentActivity() {

    override fun attachBaseContext(newBase: android.content.Context) {
        super.attachBaseContext(com.chethan616.clearpdf.ui.utils.AppLocale.wrap(newBase))
    }

    // where the last touch went down: a document opened by it zooms out of that spot
    override fun dispatchTouchEvent(ev: android.view.MotionEvent): Boolean {
        if (ev.actionMasked == android.view.MotionEvent.ACTION_DOWN) {
            com.chethan616.clearpdf.ui.LastTouch.x = ev.rawX
            com.chethan616.clearpdf.ui.LastTouch.y = ev.rawY
        }
        return super.dispatchTouchEvent(ev)
    }
    companion object {
        /** Set by Quick Preview's Expand: the document came from another app through the preview. */
        const val EXTRA_FROM_PREVIEW = "com.chethan616.clearpdf.FROM_PREVIEW"

        /** With [EXTRA_FROM_PREVIEW]: the copy Quick Preview made, opened when the original can't be read. */
        const val EXTRA_LOCAL_COPY = "com.chethan616.clearpdf.LOCAL_COPY"
    }

    private val vm: AppViewModel by viewModels()

    /** Browse: any PDF a document provider offers, opened with write access when it allows. */
    private val pickPdf = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let { vm.openForReading(it) } }

    private var pickKind = FilePickKind.Open
    private val pickMany = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris -> vm.onFilesPicked(pickKind, uris) }
    private val pickOne = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> vm.onFilesPicked(pickKind, listOfNotNull(uri)) }

    // Save a copy as the file's own type (#185): opened as a PDF save, the picker added ".pdf" to a Word
    // document's name and stored it as a PDF ("Report.docx.pdf"), which nothing could open
    private val saveCopy = registerForActivityResult(object : ActivityResultContracts.CreateDocument("application/pdf") {
        override fun createIntent(context: android.content.Context, input: String): Intent =
            super.createIntent(context, input).setType(com.chethan616.clearpdf.engine.DocumentTypes.mimeOf(input))
    }) { uri -> vm.copyTo(uri) }
    private val takePhoto = registerForActivityResult(ActivityResultContracts.TakePicture()) { ok -> vm.onScanPhoto(ok) }
    private val pickImage = registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri -> vm.addImage(uri) }
    private val pickSignature = registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri -> vm.importSignatureImage(uri) }
    private val pickPhotos = registerForActivityResult(ActivityResultContracts.PickMultipleVisualMedia()) { uris -> vm.onPhotosPicked(uris) }
    private val pickFolder = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri -> uri?.let(vm::addLocalFolder) }
    private val micPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted -> vm.onMicPermission(granted) }
    private val pickNotePhoto = registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri -> vm.onNotePhoto(uri) }
    private val pickAudio = registerForActivityResult(ActivityResultContracts.GetContent()) { uri -> vm.onAudioPicked(uri) }
    private val takeNotePhoto = registerForActivityResult(ActivityResultContracts.TakePicture()) { ok -> vm.onNoteCamera(ok) }

    private var pendingCameraUri: Uri? = null
    private var pendingNoteCamera = false
    private val photoPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val uri = pendingCameraUri
        pendingCameraUri = null
        if (granted && uri != null) launchSafely { (if (pendingNoteCamera) takeNotePhoto else takePhoto).launch(uri) }
        else {
            if (pendingNoteCamera) vm.onNoteCamera(false) else vm.onScanPhoto(false)
            vm.tell(getString(R.string.main_error_not_allowed))
        }
    }

    private var launchingPdfTabPicker = false
    private val pickTab = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        launchingPdfTabPicker = false
        vm.onFilesPicked(FilePickKind.PdfTab, listOfNotNull(uri))
    }

    private fun requestPhoto(uri: Uri, note: Boolean) {
        if (checkSelfPermission(android.Manifest.permission.CAMERA) == android.content.pm.PackageManager.PERMISSION_GRANTED) {
            launchSafely { (if (note) takeNotePhoto else takePhoto).launch(uri) }
        } else {
            pendingCameraUri = uri
            pendingNoteCamera = note
            photoPermission.launch(android.Manifest.permission.CAMERA)
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString("pendingCameraUri", pendingCameraUri?.toString())
        outState.putBoolean("pendingNoteCamera", pendingNoteCamera)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        // transparent system bars with no contrast scrim: every screen paints the bands behind the
        // status bar and the navigation buttons itself, in its own colours (AppRoot)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.auto(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.auto(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT),
        )
        window.isNavigationBarContrastEnforced = false
        super.onCreate(savedInstanceState)
        pendingCameraUri = savedInstanceState?.getString("pendingCameraUri")?.let(Uri::parse)
        pendingNoteCamera = savedInstanceState?.getBoolean("pendingNoteCamera") == true
        com.chethan616.clearpdf.ui.utils.AppLocale.migrateLegacyLocale(this)
        if (savedInstanceState == null || (this is WindowActivity && vm.document == null && vm.passwordRequest == null)) {
            openFromIntent(intent)
        }
        collectRequests()
        if (savedInstanceState == null) vm.offerCrashReport(this)
        GlassSettings.load(this)
        setContent {
            if (this is WindowActivity) {
                val name = vm.document?.info?.name
                LaunchedEffect(name) { if (name != null) labelDocumentTask(name) }
            }
            ClearApp(
                vm,
                onBrowse = { launchSafely { pickPdf.launch(DocumentTypes.PICKABLE) } },
                onPickSignatureImage = { launchSafely { pickSignature.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) } },
            )
        }
        // the glass shaders compile one per idle moment, so the first glass on screen doesn't pay for it
        if (savedInstanceState == null) android.os.Looper.myQueue().addIdleHandler { com.kyant.backdrop.GlassShaderWarmup.next() }
    }

    /** The view model's requests that need the activity: other apps, pickers, the camera, printing. */
    private fun collectRequests() {
        lifecycleScope.launch { for (i in vm.intents) launchSafely { startActivity(i) } }
        // Close the document's window, or return to the app that handed it to the main viewer.
        lifecycleScope.launch {
            for (u in vm.leave) {
                if (this@MainActivity is WindowActivity) finishAndRemoveTask() else finish()
            }
        }
        lifecycleScope.launch { for ((file, name) in vm.prints) print(file, name) }
        lifecycleScope.launch { for (name in vm.saveCopyRequests) launchSafely { saveCopy.launch(name) } }
        lifecycleScope.launch { for (ask in vm.authRequests) com.chethan616.clearpdf.ui.AppLock.ask(this@MainActivity, ask.title, then = ask.then) }
        lifecycleScope.launch {
            for (kind in vm.filePicks) {
                pickKind = kind
                launchSafely {
                    when (kind) {
                        FilePickKind.Combine -> pickMany.launch(arrayOf("application/pdf", "image/*", "text/plain") + OFFICE_TYPES)
                        FilePickKind.Create -> pickMany.launch(arrayOf("image/*", "text/plain", "application/pdf") + OFFICE_TYPES)
                        FilePickKind.Insert -> pickOne.launch(arrayOf(DocumentTypes.PDF))
                        FilePickKind.PdfTab -> {
                            pickTab.launch(arrayOf(DocumentTypes.PDF))
                            launchingPdfTabPicker = true
                        }
                        FilePickKind.Open -> pickOne.launch(DocumentTypes.PICKABLE)
                        // .p12 / .pfx: providers type them as PKCS #12, or not at all
                        FilePickKind.DigitalId -> pickOne.launch(arrayOf("application/x-pkcs12", "application/pkcs12", "application/octet-stream"))
                    }
                }
            }
        }
        lifecycleScope.launch {
            for (f in vm.cameraShots) {
                val uri = FileProvider.getUriForFile(this@MainActivity, "$packageName.files", f)
                requestPhoto(uri, note = false)
            }
        }
        lifecycleScope.launch { for (d in vm.imagePicks) launchSafely { pickImage.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) } }
        lifecycleScope.launch { for (u in vm.photoPicks) launchSafely { pickPhotos.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) } }
        lifecycleScope.launch { for (u in vm.notePhotoPicks) launchSafely { pickNotePhoto.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) } }
        lifecycleScope.launch { for (u in vm.audioPicks) launchSafely { pickAudio.launch("audio/*") } }
        lifecycleScope.launch {
            for (f in vm.noteCameraShots) {
                val uri = FileProvider.getUriForFile(this@MainActivity, "$packageName.files", f)
                requestPhoto(uri, note = true)
            }
        }
        // the folder picker opens at Documents, where PDFs usually are (Download itself can't be chosen)
        val documents = android.provider.DocumentsContract.buildDocumentUri("com.android.externalstorage.documents", "primary:Documents")
        lifecycleScope.launch { for (u in vm.accessRequests) launchSafely { pickFolder.launch(documents) } }
        lifecycleScope.launch {
            for (u in vm.micRequests) {
                // refused before: explain first (the reference's order); otherwise Android's own prompt
                if (shouldShowRequestPermissionRationale(android.Manifest.permission.RECORD_AUDIO)) vm.micRationale = true
                else launchSafely { micPermission.launch(android.Manifest.permission.RECORD_AUDIO) }
            }
        }
        // keep the screen on while reading, if asked, until half an hour without a touch
        lifecycleScope.launch {
            while (true) {
                val on = vm.keepScreenOn && vm.document != null && System.currentTimeMillis() - lastTouch < 30L * 60 * 1000
                if (on) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                delay(5_000)
            }
        }
    }

    private var lastTouch = System.currentTimeMillis()

    // a keyboard (or desktop mode): keys the viewer takes when no text field has them
    override fun onKeyDown(keyCode: Int, event: android.view.KeyEvent): Boolean =
        vm.viewerKey(keyCode, event.isCtrlPressed) || super.onKeyDown(keyCode, event)

    // Split screen with a second window (#152): both are resumed at once, so coming back to this one
    // is no resume; what the other window changed in Recent shows when this one is touched again.
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus && isInMultiWindowMode) vm.reloadRecentList()
    }

    override fun onUserInteraction() {
        super.onUserInteraction()
        lastTouch = System.currentTimeMillis()
    }

    private inline fun launchSafely(block: () -> Unit) {
        try {
            block()
        } catch (e: ActivityNotFoundException) {
            vm.tell(getString(R.string.main_error_no_app))
        } catch (e: SecurityException) {
            vm.tell(getString(R.string.main_error_not_allowed))
        }
    }

    override fun onPause() {
        super.onPause()
        if (!launchingPdfTabPicker) vm.onPause()
        launchingPdfTabPicker = false
    }

    override fun onResume() {
        super.onResume()
        vm.onResumed()
    }

    override fun onStart() {
        super.onStart()
        vm.onAppStarted()
        // with the app locked, the recent apps screen shows no picture of what's open (#187)
        if (android.os.Build.VERSION.SDK_INT >= 33) setRecentsScreenshotEnabled(!vm.appLock)
    }

    override fun onStop() {
        super.onStop()
        vm.onAppStopped()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        openFromIntent(intent)
    }

    /** A PDF another app opens with ClearPDF, or shares to it, opens in the viewer. */
    private fun openFromIntent(intent: Intent?) {
        val uri: Uri? = when (intent?.action) {
            Intent.ACTION_VIEW -> intent.data
            Intent.ACTION_SEND -> IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
            Intent.ACTION_SEND_MULTIPLE -> IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)?.firstOrNull()
            else -> null
        }
        // from Quick Preview: its own copy when Android didn't pass the original on
        val local = intent?.getStringExtra(EXTRA_LOCAL_COPY)?.let(::File)?.takeIf { it.isFile && it.canonicalPath.startsWith(filesDir.canonicalPath) }
        val fromPreview = intent?.getBooleanExtra(EXTRA_FROM_PREVIEW, false) == true
        intent?.getStringExtra(com.chethan616.clearpdf.widget.EXTRA_OPEN_NOTE)?.let(vm::openNoteFromWidget)
        intent?.getStringExtra(com.chethan616.clearpdf.widget.EXTRA_OPEN_RECENT)?.let { vm.openForReading(Uri.parse(it)) }
        if (intent?.getBooleanExtra(com.chethan616.clearpdf.widget.EXTRA_OPEN_FILES, false) == true) {
            vm.filesShowRecent = true
            vm.homeTab = com.chethan616.clearpdf.ui.home.HomeTab.Files
        }
        if (intent?.getBooleanExtra(com.chethan616.clearpdf.widget.EXTRA_OPEN_STARRED, false) == true) {
            vm.filesShowStarred = true
            vm.homeTab = com.chethan616.clearpdf.ui.home.HomeTab.Files
        }
        val source = uri ?: local?.let(Uri::fromFile) ?: return
        val previewCopy = local.takeIf { uri != null }
        if (this is WindowActivity) vm.openDocumentWindow(source, previewCopy, fromPreview)
        else vm.openForReading(source, fromOtherApp = true, copy = previewCopy, fromPreview = fromPreview)
    }

    @Suppress("DEPRECATION")
    private fun labelDocumentTask(name: String) {
        setTaskDescription(
            if (Build.VERSION.SDK_INT >= 33) ActivityManager.TaskDescription.Builder().setLabel(name).build()
            else ActivityManager.TaskDescription(name),
        )
    }

    /** Hand [file] to Android's print framework. */
    private fun print(file: File, name: String) {
        val pm = getSystemService(PrintManager::class.java) ?: return
        val adapter = object : PrintDocumentAdapter() {
            override fun onLayout(old: PrintAttributes?, new: PrintAttributes?, cancel: CancellationSignal?, callback: LayoutResultCallback, extras: Bundle?) {
                if (cancel?.isCanceled == true) {
                    callback.onLayoutCancelled()
                    return
                }
                callback.onLayoutFinished(PrintDocumentInfo.Builder(name).setContentType(PrintDocumentInfo.CONTENT_TYPE_DOCUMENT).build(), old != new)
            }

            override fun onWrite(pages: Array<out PageRange>?, destination: ParcelFileDescriptor, cancel: CancellationSignal?, callback: WriteResultCallback) {
                try {
                    file.inputStream().use { input -> FileOutputStream(destination.fileDescriptor).use { input.copyTo(it) } }
                    callback.onWriteFinished(arrayOf(PageRange.ALL_PAGES))
                } catch (e: Exception) {
                    callback.onWriteFailed(e.message)
                }
            }
        }
        runCatching { pm.print(name, adapter, null) }.onFailure { vm.tell(getString(R.string.main_error_print_not_allowed)) }
    }
}

/**
 * Office documents Create PDF and Combine accept: Word, Excel and PowerPoint (the engine converts
 * the current formats; the older binary ones are offered so it can say to resave them), and RTF.
 */
private val OFFICE_TYPES = arrayOf(
    "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
    "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
    "application/vnd.openxmlformats-officedocument.presentationml.presentation",
    "application/msword", "application/vnd.ms-excel", "application/vnd.ms-powerpoint",
    "application/rtf", "text/rtf",
)
