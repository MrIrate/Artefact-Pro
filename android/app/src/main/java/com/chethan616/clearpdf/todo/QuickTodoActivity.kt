package com.chethan616.clearpdf.todo

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.chethan616.clearpdf.MainActivity
import com.chethan616.clearpdf.R
import com.chethan616.clearpdf.notes.Note
import com.chethan616.clearpdf.notes.NoteKind
import com.chethan616.clearpdf.notes.Notes
import com.chethan616.clearpdf.notes.checkItem
import com.chethan616.clearpdf.ui.AppLock
import com.chethan616.clearpdf.ui.glass.GlassSettings

/**
 * Quick to-do (#206): one of the user's lists in a small floating card over whatever was on screen,
 * opened from the launcher icon's shortcut or the Quick Settings tile. Tick, add and delete items,
 * switch lists or start a new one, without opening the app; Open in Artefact goes to the full note.
 *
 * Like Quick Preview it is a translucent window of its own (Theme.Artefact.Preview, no task of the
 * app's): what was on screen stays drawn behind it. No overlay permission. The lists are the app's
 * own notes ([Notes.shared], one store per process), so a change here is in the app and on the
 * to-do widget at once. App lock (#187) is asked first when it is on; a locked list asks before it
 * shows its items.
 */
class QuickTodoActivity : ComponentActivity() {
    internal val notes by lazy { Notes.shared(this) }
    private val prefs by lazy { getSharedPreferences("app", MODE_PRIVATE) }

    /** False while App lock still has to be passed: nothing of the lists shows until it is. */
    internal var ready by mutableStateOf(false)
        private set

    /** The list shown, as last chosen here (null: the most recently changed one). */
    internal var chosen by mutableStateOf<String?>(null)
        private set

    /** Locked lists opened in this visit (the panel closes when left, so this is short lived). */
    internal val unlocked = mutableStateListOf<String>()

    /** The locked notes' ids, read when the panel opens (the app is where locks are changed). */
    internal var locked by mutableStateOf<Set<String>>(emptySet())
        private set

    /** Android's lock prompt is up: leaving for it (a PIN screen) is not leaving the panel. */
    private var asking = false

    override fun onCreate(savedInstanceState: Bundle?) {
        // From the Quick Settings tile the wallpaper is drawn behind this see-through card: a phone
        // left nothing drawn behind it there, and the card sat over plain black. Over the home screen
        // (the launcher shortcut, through QuickTodoRelay) the home screen itself shows behind the
        // card: asking for the wallpaper would draw it over the home screen's icons.
        if (!intent.getBooleanExtra(EXTRA_OVER_HOME, false)) {
            window.addFlags(android.view.WindowManager.LayoutParams.FLAG_SHOW_WALLPAPER)
        }
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.auto(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.auto(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT),
        )
        window.isNavigationBarContrastEnforced = false
        super.onCreate(savedInstanceState)
        GlassSettings.load(this)
        chosen = prefs.getString(PREF_LIST, null)
        locked = AppLock.lockedNotes(this)
        // a tick made on the widget while the app was away is in the file: read it again
        if (notes.loaded) notes.reload()
        val appLock = prefs.getBoolean("appLock", false) && AppLock.canLock(this)
        setContent { QuickTodoScreen(this, onClose = ::finishQuietly, setBlur = ::setBlur) }
        if (!appLock) {
            ready = true
        } else {
            // asked once the window is up (the prompt wants a resumed activity); backing out closes the panel
            window.decorView.post {
                ask(getString(R.string.lock_unlock_title), cancelled = ::finishQuietly) {
                    // the same proof a locked list asks for: the list it opens on shows at once
                    current()?.id?.let { if (it in locked) unlocked.add(it) }
                    ready = true
                }
            }
        }
    }

    /** The user's lists: pinned first, then newest first (a stable order: ticking doesn't move them). */
    internal fun lists(): List<Note> = notes.all
        .filter { it.kind == NoteKind.List && it.thought == 0L }
        .sortedWith(compareByDescending<Note> { it.pinned }.thenByDescending { it.created })

    /** The list on show: the one chosen here last time, else the most recently changed. */
    internal fun current(): Note? {
        val all = lists()
        return all.firstOrNull { it.id == chosen } ?: all.maxByOrNull { it.updated }
    }

    internal fun isLocked(n: Note) = n.id in locked && n.id !in unlocked

    internal fun choose(id: String) {
        chosen = id
        prefs.edit().putString(PREF_LIST, id).apply()
    }

    /** Asks for the fingerprint or PIN to show locked list [id]. */
    internal fun unlock(id: String) {
        declined.remove(id)
        ask(getString(R.string.lock_note_open), cancelled = { declined.add(id) }) { unlocked.add(id) }
    }

    /**
     * Locked lists whose fingerprint or PIN was turned down: only these show their Locked face. While
     * the check is still out the card keeps its room empty: a list unlocked at once (face unlock) used
     * to flash Locked for a frame before its items (a flicker).
     */
    internal val declined = mutableStateListOf<String>()

    private fun ask(title: String, cancelled: () -> Unit = {}, then: () -> Unit) {
        if (asking) return
        asking = true
        AppLock.ask(this, title, cancelled = { asking = false; cancelled() }) { asking = false; then() }
    }

    internal fun toggle(listId: String, itemId: String) = notes.toggle(listId, itemId)

    /** [text] added at the end of list [listId] (an empty line the editor left there is dropped). */
    internal fun add(listId: String, text: String) {
        val n = notes.get(listId) ?: return
        notes.put(n.copy(items = n.items.filter { it.text.isNotBlank() } + checkItem(text.trim())))
    }

    internal fun remove(listId: String, itemId: String) {
        val n = notes.get(listId) ?: return
        notes.put(n.copy(items = n.items.filter { it.id != itemId }))
    }

    /** A new, empty list called [name], shown at once. */
    internal fun newList(name: String) {
        val n = notes.create(NoteKind.List, title = name.trim())
        choose(n.id)
    }

    /** To the full note in the app (it asks for a locked one itself), and the panel steps aside. */
    internal fun openInApp(listId: String?) {
        val i = Intent(this, MainActivity::class.java)
            .setData(Uri.parse("artefact://quicktodo/${listId.orEmpty()}"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        if (listId != null) i.putExtra(com.chethan616.clearpdf.widget.EXTRA_OPEN_NOTE, listId)
        runCatching { startActivity(i) }
        finish()
    }

    /** Left for something else (Home, another app): the panel is done, not kept in the background. */
    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations && !asking && !isFinishing) finish()
    }

    /** The card has animated away: finish with no window animation of the system's. */
    private fun finishQuietly() {
        finish()
        if (Build.VERSION.SDK_INT >= 34) overrideActivityTransition(Activity.OVERRIDE_TRANSITION_CLOSE, 0, 0)
        else @Suppress("DEPRECATION") overridePendingTransition(0, 0)
    }

    /** Blur what's behind the window, Android 12 and later where the phone allows it (as Quick Preview). */
    private fun setBlur(radius: Int) {
        if (Build.VERSION.SDK_INT < 31) return
        val wm = getSystemService(WindowManager::class.java) ?: return
        if (!wm.isCrossWindowBlurEnabled) return
        val lp = window.attributes
        if (radius > 0) window.addFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND) else window.clearFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
        if (lp.blurBehindRadius != radius) {
            lp.blurBehindRadius = radius
            window.attributes = lp
        }
    }

    companion object {
        private const val PREF_LIST = "quickTodoList"

        /** Opened over the home screen, from the launcher shortcut by way of [QuickTodoRelay]. */
        const val EXTRA_OVER_HOME = "over_home"
    }
}
