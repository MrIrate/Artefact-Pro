package com.chethan616.clearpdf.todo

import android.app.PendingIntent
import android.app.StatusBarManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.chethan616.clearpdf.R

/**
 * The Quick Settings tile "To-do" (#206): opens the Quick to-do panel over whatever is on screen,
 * the shade folding away as it does. On the lock screen the phone is unlocked first.
 */
class QuickTodoTile : TileService() {
    override fun onStartListening() {
        super.onStartListening()
        val tile = qsTile ?: return
        tile.state = Tile.STATE_INACTIVE
        tile.label = getString(R.string.quick_todo_tile)
        tile.updateTile()
    }

    override fun onClick() {
        super.onClick()
        if (isLocked) unlockAndRun { open() } else open()
    }

    private fun open() {
        val intent = Intent(this, QuickTodoActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (Build.VERSION.SDK_INT >= 34) {
            startActivityAndCollapse(PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(intent)
        }
    }

    companion object {
        /** Android 13 and later can ask to add the tile; before that it is added by editing Quick Settings. */
        val canAsk: Boolean get() = Build.VERSION.SDK_INT >= 33

        /**
         * Asks Android to add the To-do tile to Quick Settings. It opens the panel cleanly over any
         * screen: the launcher icon's shortcut goes through the launcher's opening animation, which on
         * some phones flashes black first. [done] gets whether it is there now (added, or already).
         */
        fun requestAdd(context: Context, done: (added: Boolean, already: Boolean) -> Unit = { _, _ -> }) {
            if (Build.VERSION.SDK_INT < 33) return
            val bar = context.getSystemService(StatusBarManager::class.java) ?: return
            runCatching {
                bar.requestAddTileService(
                    ComponentName(context, QuickTodoTile::class.java),
                    context.getString(R.string.quick_todo_tile),
                    Icon.createWithResource(context, R.drawable.ic_tile_todo),
                    context.mainExecutor,
                ) { result ->
                    done(
                        result == StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED,
                        result == StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED,
                    )
                }
            }
        }
    }
}
