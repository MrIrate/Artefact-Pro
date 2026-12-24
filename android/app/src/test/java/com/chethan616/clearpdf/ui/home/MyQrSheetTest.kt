package com.chethan616.clearpdf.ui.home

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import com.chethan616.clearpdf.ui.ThemeChoice
import com.chethan616.clearpdf.ui.glass.*
import com.chethan616.clearpdf.ui.theme.ClearTheme
import com.google.zxing.*
import com.google.zxing.client.result.AddressBookParsedResult
import com.google.zxing.client.result.ResultParser
import com.google.zxing.common.HybridBinarizer
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "en-w411dp-h891dp-xhdpi")
class MyQrSheetTest {
    @get:Rule val ui = createEmptyComposeRule()
    @Test fun clean() = shareSavedProfile(true)
    @Test fun liquidGlass() = shareSavedProfile(false)

    private fun shareSavedProfile(clean: Boolean) {
        val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
        // Attach the provider to this simulated installation and its per-test cache directory.
        activity.contentResolver.acquireContentProviderClient("${activity.packageName}.files")!!.close()
        val open = mutableStateOf(true)
        val contact = ContactQr("María Cruz", "+63 912 345 6789", "maria@example.org", "https://example.org/maria")
        activity.setContent {
            ClearTheme(if (clean) ThemeChoice.Dark else ThemeChoice.Light, cleanAppearance = clean) {
                GlassStage(wallpaper = { Aurora(AuroraMoods.Note) }, screens = {
                    if (open.value) MyQrSheet { open.value = false }
                }, chrome = {})
            }
        }
        listOf(contact.name, contact.phone, contact.email, contact.link).forEachIndexed { index, value ->
            ui.onAllNodes(hasSetTextAction())[index].performTextInput(value)
        }
        ui.onNodeWithText("Show my QR code").performClick()
        ui.onNodeWithText(contact.name).assertExists()
        ui.runOnIdle { open.value = false }
        ui.mainClock.advanceTimeBy(1200)
        ui.waitForIdle()
        ui.runOnIdle { open.value = true }
        ui.waitUntil(10000) { ui.onAllNodesWithText("Share image").fetchSemanticsNodes().isNotEmpty() }
        ui.mainClock.advanceTimeBy(1200)
        ui.onNodeWithText("Share image").performScrollTo().performClick()
        val shadow = shadowOf(activity)
        ui.waitUntil(10000) {
            shadowOf(android.os.Looper.getMainLooper()).idle()
            shadow.peekNextStartedActivity() != null
        }
        val send = shadow.nextStartedActivity.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)!!
        assertEquals("image/png", send.type)
        assertTrue(send.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
        val uri = send.getParcelableExtra(Intent.EXTRA_STREAM, android.net.Uri::class.java)!!
        val shared = activity.contentResolver.openInputStream(uri)!!.use { BitmapFactory.decodeStream(it) }
        verifyContact(shared, contact)
        ui.mainClock.advanceTimeBy(1000)
        verifyContact(ui.onNodeWithContentDescription("My QR code").captureToImage().asAndroidBitmap(), contact)
    }

    private fun verifyContact(bitmap: Bitmap, contact: ContactQr) {
        val w = bitmap.width
        val h = bitmap.height
        val pixels = IntArray(w * h)
        bitmap.getPixels(pixels, 0, w, 0, 0, w, h)
        val scan = MultiFormatReader().decode(BinaryBitmap(HybridBinarizer(RGBLuminanceSource(w, h, pixels))))
        val card = ResultParser.parseResult(scan) as AddressBookParsedResult
        assertEquals(contact.name, card.names.first())
        assertEquals(contact.email, card.emails.single())
        assertEquals(contact.phone, card.phoneNumbers.single())
        assertEquals(contact.link, card.getURLs().single())
    }
}
