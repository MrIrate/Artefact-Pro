package com.chethan616.clearpdf.ui

import android.app.Application
import android.provider.DocumentsContract
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import androidx.test.platform.app.InstrumentationRegistry
import com.chethan616.clearpdf.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Test

class RecentFileAccessTest {
    @Test fun aDocumentWithoutAReadGrantCanBePickedAgain() = runBlocking {
        // The system document provider requires a URI grant; the app has not picked this URI.
        val uri = DocumentsContract.buildDocumentUri(
            "com.android.externalstorage.documents",
            "primary:Download/artefact-recent-${java.util.UUID.randomUUID()}.pdf",
        )
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as Application
        withContext(Dispatchers.Main) {
            val vm = AppViewModel(app, SavedStateHandle())
            try {
                vm.open(uri)
                val message = withTimeout(30_000) { vm.messages.receive() }
                assertEquals(app.getString(R.string.msg_file_access_lost), message.text)
                assertEquals(app.getString(R.string.home_open_file), message.actionLabel)
                checkNotNull(message.action).invoke()
                assertEquals(FilePickKind.Open, vm.filePicks.tryReceive().getOrNull())
            } finally {
                vm.viewModelScope.cancel()
            }
        }
    }
}
