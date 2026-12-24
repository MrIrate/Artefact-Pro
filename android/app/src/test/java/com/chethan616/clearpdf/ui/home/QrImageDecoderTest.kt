package com.chethan616.clearpdf.ui.home

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import androidx.core.content.FileProvider
import com.chethan616.clearpdf.R
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import com.journeyapps.barcodescanner.ScanIntentResult
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class QrImageDecoderTest {
    private val url = "https://example.org/lecture?q=2"
    private val context: Context get() = RuntimeEnvironment.getApplication()

    private fun image(format: Bitmap.CompressFormat, inverted: Boolean = false, blank: Boolean = false): Uri {
        val bitmap = Bitmap.createBitmap(2304, 1200, Bitmap.Config.ARGB_8888)
        val background = if (inverted) Color.BLACK else Color.WHITE
        bitmap.eraseColor(background)
        if (!blank) {
            val code = QRCodeWriter().encode(url, BarcodeFormat.QR_CODE, 480, 480)
            val pixels = IntArray(480 * 480) { i ->
                if (code[i % 480, i / 480]) (if (inverted) Color.WHITE else Color.BLACK) else background
            }
            bitmap.setPixels(pixels, 0, 480, 1200, 310, 480, 480)
        }
        val dir = File(context.cacheDir, "share").apply { mkdirs() }
        val file = File(dir, if (format == Bitmap.CompressFormat.PNG) "sample.png" else "sample.jpg")
        file.outputStream().use { assertTrue(bitmap.compress(format, 92, it)) }
        bitmap.recycle()
        val authority = "${context.packageName}.files"
        context.contentResolver.acquireContentProviderClient(authority)!!.close()
        return FileProvider.getUriForFile(context, authority, file)
    }

    @Test fun invertedJpegAndEmptyScreenshot() {
        assertEquals(url, decodeQrImage(context.contentResolver, image(Bitmap.CompressFormat.JPEG, inverted = true)))
        assertNull(decodeQrImage(context.contentResolver, image(Bitmap.CompressFormat.PNG, blank = true)))
    }

    @Test fun cancelThenChooseScreenshotWithoutCameraPermission() {
        val activity = Robolectric.buildActivity(QrScannerActivity::class.java).setup().get()
        fun findButton(view: View): Button? {
            if (view is Button && view.text == activity.getString(R.string.qr_from_image)) return view
            if (view is ViewGroup) for (i in 0 until view.childCount) findButton(view.getChildAt(i))?.let { return it }
            return null
        }
        val button = findButton(activity.window.decorView)!!
        val shadow = shadowOf(activity)
        button.performClick()
        val first = shadow.nextStartedActivityForResult
        activity.activityResultRegistry.dispatchResult(first.requestCode, Activity.RESULT_CANCELED, null)
        assertFalse(activity.isFinishing)
        button.performClick()
        val second = shadow.nextStartedActivityForResult
        val chosen = Intent().setData(image(Bitmap.CompressFormat.PNG))
        activity.activityResultRegistry.dispatchResult(second.requestCode, Activity.RESULT_OK, chosen)
        val deadline = System.nanoTime() + 10_000_000_000L
        while (!activity.isFinishing && System.nanoTime() < deadline) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(10)
        }
        assertEquals(url, ScanIntentResult.parseActivityResult(shadow.resultCode, shadow.resultIntent).contents)
    }
}
