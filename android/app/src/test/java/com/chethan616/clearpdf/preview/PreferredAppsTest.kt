package com.chethan616.clearpdf.preview

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.ApplicationInfo
import android.content.pm.ResolveInfo
import android.net.Uri
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAlertDialog

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class PreferredAppsTest {
    @Test fun pickerCommitsOnlyOnConfirmationAndCanRestoreDefault() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        assertTrue(preferredApps(activity).isEmpty())
        fun choose(confirm: Boolean) {
            configurePreferredApps(activity)
            val dialog = ShadowAlertDialog.getLatestAlertDialog()
            shadowOf(android.os.Looper.getMainLooper()).idle()
            val list = dialog.listView
            val index = (0 until list.count).first { list.adapter.getItem(it) == activity.getString(com.chethan616.clearpdf.R.string.app_name) }
            list.performItemClick(null, index, index.toLong())
            dialog.getButton(if (confirm) -1 else -2).performClick()
            shadowOf(android.os.Looper.getMainLooper()).idle()
        }
        choose(false)
        assertTrue(preferredApps(activity).isEmpty())
        choose(true)
        assertEquals(setOf(activity.packageName), preferredApps(activity))
        choose(true)
        assertTrue(preferredApps(activity).isEmpty())
    }

    @Test fun externalReaderGetsTheDocumentAndReadPermission() {
        val uri = Uri.parse("content://test.files/lesson.pdf")
        val intent = openInPreferredApp(uri, "application/pdf", "test.reader")
        assertEquals(Intent.ACTION_VIEW, intent.action)
        assertEquals(uri, intent.data)
        assertEquals("application/pdf", intent.type)
        assertEquals("test.reader", intent.`package`)
        assertEquals(Intent.FLAG_GRANT_READ_URI_PERMISSION, intent.flags)
    }

    @Test fun onlySelectedCompatiblePackagesAppear() {
        val ctx: Context = org.robolectric.RuntimeEnvironment.getApplication()
        val pdf = Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse("content://${ctx.packageName}.files/document"), "application/pdf")
        val info = ResolveInfo().apply {
            isDefault = true
            activityInfo = ActivityInfo().apply {
                packageName = "test.reader"
                name = "Reader"
                exported = true
                applicationInfo = ApplicationInfo().apply { packageName = "test.reader"; nonLocalizedLabel = "Reader" }
            }
        }
        shadowOf(ctx.packageManager).addResolveInfoForIntent(pdf, info)
        val selected = setOf("test.reader", "test.uninstalled")
        assertEquals(setOf("test.reader"), preferredTargets(ctx, selected, "application/pdf").keys)
        assertTrue(preferredTargets(ctx, emptySet(), "application/pdf").isEmpty())
    }
}
