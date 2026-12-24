package com.chethan616.clearpdf.ui.home

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.KeyEvent
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import com.chethan616.clearpdf.R
import com.google.zxing.client.android.Intents
import com.journeyapps.barcodescanner.DecoratedBarcodeView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class QrScannerActivity : ComponentActivity() {
    private lateinit var camera: DecoratedBarcodeView
    private lateinit var pick: Button
    private lateinit var status: TextView
    private var reading: Uri? = null
    private var picking = false
    private var active = false
    private var cameraRunning = false

    private val permission = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        if (it) status.text = "" else status.setText(R.string.qr_camera_unavailable)
        updateCamera()
    }
    private val picker = registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        picking = false
        if (uri == null) updateCamera() else readImage(uri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        camera = DecoratedBarcodeView(this).apply { initializeFromIntent(intent) }
        status = TextView(this).apply { gravity = Gravity.CENTER }
        pick = Button(this).apply {
            setText(R.string.qr_from_image)
            setOnClickListener {
                picking = true
                updateCamera()
                try {
                    picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                } catch (_: android.content.ActivityNotFoundException) {
                    picking = false
                    status.setText(R.string.qr_picker_unavailable)
                    updateCamera()
                }
            }
        }
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setBackgroundColor(android.graphics.Color.BLACK)
            addView(camera, LinearLayout.LayoutParams(-1, 0, 1f))
            addView(status)
            addView(pick)
        }
        ViewCompat.setOnApplyWindowInsetsListener(layout) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
        setContentView(layout)
        picking = savedInstanceState?.getBoolean("picking") == true
        savedInstanceState?.getString("reading")?.let { readImage(Uri.parse(it)) }
        if (!hasCameraPermission()) {
            status.setText(R.string.qr_camera_unavailable)
            if (savedInstanceState == null) permission.launch(Manifest.permission.CAMERA)
        }
    }

    private fun hasCameraPermission() = checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

    private fun updateCamera() {
        val run = active && !picking && reading == null && !isFinishing && hasCameraPermission()
        if (run == cameraRunning) return
        cameraRunning = run
        if (run) {
            camera.decodeSingle { result -> if (cameraRunning) finishWith(result.text) }
            camera.resume()
        } else camera.pause()
    }

    private fun finishWith(text: String) {
        setResult(RESULT_OK, Intent().putExtra(Intents.Scan.RESULT, text).putExtra(Intents.Scan.RESULT_FORMAT, "QR_CODE"))
        finish()
    }

    private fun readImage(uri: Uri) {
        reading = uri
        updateCamera()
        pick.isEnabled = false
        status.setText(R.string.qr_reading_image)
        lifecycleScope.launch {
            try {
                val text = withContext(Dispatchers.IO) { decodeQrImage(contentResolver, uri) }
                if (text != null) finishWith(text) else status.setText(R.string.qr_image_empty)
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                status.setText(R.string.qr_image_error)
            } finally {
                reading = null
                pick.isEnabled = true
                updateCamera()
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean("picking", picking)
        outState.putString("reading", reading?.toString())
    }
    override fun onResume() { super.onResume(); active = true; updateCamera() }
    override fun onPause() { active = false; updateCamera(); super.onPause() }
    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean =
        camera.onKeyDown(keyCode, event) || super.onKeyDown(keyCode, event)
}
