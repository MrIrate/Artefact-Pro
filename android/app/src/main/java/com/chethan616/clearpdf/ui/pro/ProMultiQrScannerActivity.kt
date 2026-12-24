package com.chethan616.clearpdf.ui.pro

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import com.chethan616.clearpdf.core.qrInspectChunk
import com.chethan616.clearpdf.ui.home.decodeQrImage
import com.journeyapps.barcodescanner.BarcodeCallback
import com.journeyapps.barcodescanner.BarcodeResult
import com.journeyapps.barcodescanner.DecoratedBarcodeView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 100% Offline Multi-QR & Single-QR file scanner.
 * Continuously reads AFQ1 chunks, verifies each frame through Rust (`qrInspectChunk`),
 * displays live progress, and returns all chunks once complete.
 */
class ProMultiQrScannerActivity : ComponentActivity() {
    companion object {
        const val EXTRA_CHUNKS = "pro_qr_chunks"
    }

    private lateinit var camera: DecoratedBarcodeView
    private lateinit var statusText: TextView
    private lateinit var progressBar: ProgressBar
    private lateinit var pickImageBtn: Button

    private var active = false
    private var picking = false
    private var cameraRunning = false

    private var currentSession: String? = null
    private var expectedTotal: Int = 0
    private var detectedFileName: String? = null
    private val collected = LinkedHashMap<Int, String>()

    private val permissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (!granted) {
                statusText.text = "Camera permission needed to scan Offline File QR"
            }
            updateCamera()
        }

    private val galleryPicker =
        registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
            picking = false
            if (uri == null) {
                updateCamera()
            } else {
                decodeSingleFromImage(uri)
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        camera = DecoratedBarcodeView(this).apply {
            setStatusText("Point camera at Artefact Pro Offline File QR")
        }

        statusText = TextView(this).apply {
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            textSize = 15f
            setPadding(24, 18, 24, 12)
            text = "Ready — scan Single or Animated File QR"
        }

        progressBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progress = 0
            setPadding(32, 6, 32, 14)
        }

        pickImageBtn = Button(this).apply {
            text = "Scan Single QR from Gallery Image"
            setOnClickListener {
                picking = true
                updateCamera()
                runCatching {
                    galleryPicker.launch(
                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                    )
                }.onFailure {
                    picking = false
                    statusText.text = "Image picker unavailable on this device"
                    updateCamera()
                }
            }
        }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setBackgroundColor(Color.BLACK)
            addView(camera, LinearLayout.LayoutParams(-1, 0, 1f))
            addView(statusText, LinearLayout.LayoutParams(-1, -2))
            addView(progressBar, LinearLayout.LayoutParams(-1, -2))
            addView(pickImageBtn, LinearLayout.LayoutParams(-1, -2))
        }

        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
        setContentView(root)

        if (!hasCameraPermission()) {
            permissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    private fun hasCameraPermission(): Boolean =
        checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

    private fun updateCamera() {
        val shouldRun = active && !picking && !isFinishing && hasCameraPermission()
        if (shouldRun == cameraRunning) return
        cameraRunning = shouldRun
        if (shouldRun) {
            camera.decodeContinuous(
                object : BarcodeCallback {
                    override fun barcodeResult(result: BarcodeResult) {
                        val raw = result.text ?: return
                        handleChunkText(raw)
                    }
                },
            )
            camera.resume()
        } else {
            camera.pause()
        }
    }

    private fun handleChunkText(raw: String) {
        val meta = runCatching { qrInspectChunk(raw) }.getOrNull()
        if (meta == null || !meta.isValid) {
            if (collected.isEmpty()) {
                statusText.text = "Not an Artefact Pro File QR — keep scanning..."
            }
            return
        }

        val total = meta.total.toInt()
        val index = meta.index.toInt()
        if (total <= 0) return

        if (currentSession != meta.sessionId) {
            currentSession = meta.sessionId
            expectedTotal = total
            detectedFileName = meta.fileName
            collected.clear()
        }
        if (!meta.fileName.isNullOrBlank()) {
            detectedFileName = meta.fileName
        }

        val added = collected.putIfAbsent(index, raw) == null
        if (added || collected.size == expectedTotal) {
            val pct = (collected.size * 100) / expectedTotal
            progressBar.progress = pct
            val nameHint = detectedFileName?.let { " ($it)" }.orEmpty()
            statusText.text = "Captured ${collected.size} / $expectedTotal frames$nameHint — $pct%"
        }

        if (collected.size >= expectedTotal) {
            val ordered = ArrayList<String>(expectedTotal)
            for (i in 0 until expectedTotal) {
                val chunk = collected[i] ?: return
                ordered.add(chunk)
            }
            cameraRunning = false
            camera.pause()
            setResult(RESULT_OK, Intent().putStringArrayListExtra(EXTRA_CHUNKS, ordered))
            finish()
        }
    }

    private fun decodeSingleFromImage(uri: Uri) {
        statusText.text = "Reading QR from gallery image..."
        lifecycleScope.launch {
            val decoded = withContext(Dispatchers.IO) {
                runCatching { decodeQrImage(contentResolver, uri) }.getOrNull()
            }
            if (decoded.isNullOrBlank()) {
                statusText.text = "No readable QR found in that image"
                updateCamera()
            } else {
                handleChunkText(decoded)
                if (!isFinishing) updateCamera()
            }
        }
    }

    override fun onResume() {
        super.onResume()
        active = true
        updateCamera()
    }

    override fun onPause() {
        active = false
        updateCamera()
        super.onPause()
    }
}
