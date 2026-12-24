package com.chethan616.clearpdf.ui

import android.content.ContentProvider
import android.content.ContentResolver
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.provider.MediaStore
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.SavedStateHandle
import com.chethan616.clearpdf.R
import com.chethan616.clearpdf.engine.RecentlyDeleted
import com.chethan616.clearpdf.ui.home.FileRow
import java.io.File
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class TrashTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()
    @Test fun clean() = roundTrip(true)
    @Test fun liquidGlass() = roundTrip(false)

    private fun roundTrip(clean: Boolean) {
        val vm = ui.runOnUiThread {
            AppViewModel(ui.activity.application, SavedStateHandle()).apply { finishOnboarding(); updateCleanAppearance(clean) }
        }
        val file = File.createTempFile("lecture", ".pdf", vm.files.createdDir)
        try {
            file.writeText("original content")
            val row = FileRow(Uri.fromFile(file).toString(), file.name, null, "", 0, file.length(), false) {}
            ui.setContent { ClearApp(vm, {}, {}) }
            ui.runOnIdle { vm.fileDeleting = row }
            ui.onAllNodesWithText(ui.activity.getString(R.string.trash_move))[1].performClick()
            ui.waitUntil(15000) { vm.trashEntries.any { it.name == file.name } }
            assertFalse(file.exists())
            ui.onNodeWithText(ui.activity.getString(R.string.common_undo)).performClick()
            ui.waitUntil(10000) { file.exists() && vm.trashEntries.none { it.name == file.name } }
            ui.runOnIdle { vm.deleteFile(row) }
            ui.waitUntil(10000) { vm.trashEntries.any { it.name == file.name } }
            ui.onNodeWithContentDescription(ui.activity.getString(R.string.common_more_options)).performClick()
            ui.onNodeWithText(ui.activity.getString(R.string.trash_title_count, vm.trashEntries.size)).performClick()
            ui.onNodeWithText(ui.activity.getString(R.string.trash_restore)).performClick()
            ui.waitUntil(10000) { file.exists() }
            assertEquals("original content", file.readText())
        } finally { file.delete() }
    }

    @Test fun downloadsCanBeRestoredAndPurged() {
        val activity = ui.activity
        val files = com.chethan616.clearpdf.engine.DocumentFiles(activity)
        val temp = File.createTempFile("archive", ".pdf", activity.cacheDir)
        val store = RecentlyDeleted(files.createdDir, File(activity.noBackupFilesDir, "trash"), activity.contentResolver)
        temp.writeText("download bytes")
        val uri = files.saveToDownloads(temp, temp.name)
        try {
            val entry = store.move(uri, null, false, temp.name)
            assertTrue(store.entries().contains(entry))
            assertEquals(uri, store.restore(entry))
            assertArrayEquals(temp.readBytes(), activity.contentResolver.openInputStream(uri)!!.use { it.readBytes() })
            store.delete(store.move(uri, null, false, temp.name))
            assertFalse(store.entries().any { it.media == uri })
        } finally {
            activity.contentResolver.delete(uri, null, null)
            temp.delete()
        }
    }

    @Test fun unavailableDownloadDoesNotBlockOtherRestores() {
        val dir = File(ui.activity.cacheDir, java.util.UUID.randomUUID().toString())
        try {
            val created = File(dir, "Created").apply { mkdirs() }
            val root = File(dir, "trash")
            val download = Uri.parse("content://media/external/downloads/12")
            var denied = true
            var visible = true
            var trashed = false
            val provider = object : ContentProvider() {
                override fun onCreate() = true
                override fun getType(uri: Uri) = "application/pdf"
                override fun insert(uri: Uri, values: ContentValues?) = error("Unexpected insert")
                override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = error("Unexpected delete")

                override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int {
                    assertEquals(download, uri)
                    trashed = values?.getAsInteger(MediaStore.MediaColumns.IS_TRASHED) == 1
                    return 1
                }

                override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor {
                    assertEquals(download, uri)
                    if (denied) throw SecurityException("Temporary loss of access")
                    return MatrixCursor(arrayOf(MediaStore.MediaColumns.IS_TRASHED)).apply {
                        if (visible) addRow(arrayOf(if (trashed) 1 else 0))
                    }
                }
            }
            val store = RecentlyDeleted(created, root, ContentResolver.wrap(provider))
            val blocked = store.move(download, null, false, "download.pdf")
            val original = File(created, "private.pdf").apply { writeText("private bytes") }
            val local = store.move(Uri.fromFile(original), null, false)

            assertEquals(listOf(local), store.entries())
            assertTrue(File(root, blocked.id).isDirectory)
            assertEquals(Uri.fromFile(original), store.restore(local))
            assertEquals("private bytes", original.readText())

            denied = false
            visible = false
            assertTrue(store.entries().isEmpty())
            assertTrue(File(root, blocked.id).isDirectory)
            visible = true
            assertEquals(listOf(blocked), store.entries())
            assertEquals(download, store.restore(blocked))
            assertFalse(trashed)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun expiryAndNameCollision() {
        val dir = File(ui.activity.cacheDir, java.util.UUID.randomUUID().toString())
        try {
            val created = File(dir, "Created").apply { mkdirs() }
            val root = File(dir, "trash")
            var now = 0L
            fun store() = RecentlyDeleted(created, root) { now }
            val source = File(created, "paper.pdf").apply { writeText("first") }
            val entry = store().move(Uri.fromFile(source), null, false)
            source.writeText("replacement")
            now = TimeUnit.DAYS.toMillis(30) - 1
            assertEquals(entry, store().entries().single())
            assertEquals("first", File(store().restore(entry).path!!).readText())
            assertEquals("replacement", source.readText())
            val expired = store().move(Uri.fromFile(source), null, false)
            now = expired.expires
            assertTrue(store().entries().isEmpty())
            assertFalse(File(root, expired.id).exists())
        } finally { dir.deleteRecursively() }
    }
}
