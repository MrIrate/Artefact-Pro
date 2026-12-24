package com.chethan616.clearpdf.ui.qr

import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class QrArtworkTest {
    @Test fun styledPngDecodesToOriginal() {
        val context = RuntimeEnvironment.getApplication()
        val payload = "https://example.org/class?lang=日本語"
        val logo = File(context.cacheDir, "mark.png")
        val mark = Bitmap.createBitmap(48, 36, Bitmap.Config.ARGB_8888)
        mark.eraseColor(Color.BLUE)
        logo.outputStream().use { mark.compress(Bitmap.CompressFormat.PNG, 100, it) }
        val style = QrStyle(ink = "17477C", rounded = true, logo = Uri.fromFile(logo).toString(), caption = "Lecture notes", frame = true)
        val image = artwork(context, payload, style, 768)
        assertTrue(readsAs(image, payload))
        assertFalse(readsAs(image, "wrong"))
        val output = File(context.cacheDir, "styled.png")
        output.outputStream().use { assertTrue(image.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        assertTrue(readsAs(android.graphics.BitmapFactory.decodeFile(output.path), payload))
    }
    @Test fun paleCodeIsRejected() {
        assertTrue(runCatching { artwork(RuntimeEnvironment.getApplication(), "A", QrStyle(ink = "EEEEEE"), 512) }.isFailure)
    }
}
