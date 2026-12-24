package com.chethan616.clearpdf.todo

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper

/**
 * What the launcher icon's Quick to-do shortcut opens: nothing to see, it opens the panel a moment
 * after closing. Opened by the launcher itself, the panel sat over black: a launcher's opening
 * animation hides the home screen (a OnePlus keeps it hidden until it is back in front). By the
 * time the panel opens here the launcher's animation is over and the home screen is back, so the
 * panel floats over it, as from the Quick Settings tile. Recorded on a OnePlus (Android 16): 0.25 s
 * was enough, so a little more is waited.
 */
class QuickTodoRelay : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val app = applicationContext
        val open = Intent(app, QuickTodoActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            .putExtra(QuickTodoActivity.EXTRA_OVER_HOME, true)
        finish()
        @Suppress("DEPRECATION") overridePendingTransition(0, 0)
        Handler(Looper.getMainLooper()).postDelayed({ runCatching { app.startActivity(open) } }, DELAY_MS)
    }

    private companion object {
        const val DELAY_MS = 300L
    }
}
