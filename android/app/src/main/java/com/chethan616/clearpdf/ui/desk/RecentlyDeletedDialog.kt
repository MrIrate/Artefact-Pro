package com.chethan616.clearpdf.ui.desk

import androidx.compose.foundation.layout.Row
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.res.stringResource
import com.chethan616.clearpdf.R
import com.chethan616.clearpdf.engine.RecentlyDeleted
import com.chethan616.clearpdf.ui.AppViewModel
import com.chethan616.clearpdf.ui.glass.GlassDialog
import com.chethan616.clearpdf.ui.theme.ClearType
import com.chethan616.clearpdf.ui.theme.clear
import java.text.DateFormat
import java.util.Date

@Composable
internal fun RecentlyDeletedDialog(vm: AppViewModel) {
    var erasing by remember { mutableStateOf<RecentlyDeleted.Entry?>(null) }
    val selected = erasing
    if (selected != null) {
        GlassDialog(
            onDismiss = { erasing = null }, title = stringResource(R.string.trash_erase),
            confirm = stringResource(R.string.common_delete), destructive = true,
            onConfirm = { vm.eraseTrash(selected); erasing = null },
            dismiss = stringResource(R.string.common_cancel),
        ) { Text(stringResource(R.string.home_delete_file_body, selected.name), color = clear.ink) }
        return
    }
    GlassDialog(
        onDismiss = { vm.trashOpen = false }, title = stringResource(R.string.trash_title),
        dismiss = stringResource(R.string.common_done),
    ) {
        if (vm.trashEntries.isEmpty()) Text(stringResource(R.string.trash_empty), color = clear.inkSoft)
        for (entry in vm.trashEntries) {
            Text(entry.name, style = ClearType.BodyStrong, color = clear.ink)
            Text(stringResource(R.string.trash_expires, DateFormat.getDateInstance().format(Date(entry.expires))), color = clear.inkSoft)
            Row {
                TextButton(onClick = { vm.restoreTrash(entry) }) { Text(stringResource(R.string.trash_restore), color = clear.ink) }
                TextButton(onClick = { erasing = entry }) { Text(stringResource(R.string.trash_erase), color = clear.ink) }
            }
        }
    }
}
