package com.chethan616.clearpdf

import android.app.Application
import android.content.ComponentCallbacks2
import com.chethan616.clearpdf.engine.Engine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async

class ArtefactApplication : Application() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** The engine, loaded once per process on a background thread and shared by the activities. */
    val engine: Deferred<Result<Engine>> by lazy { scope.async { runCatching { Engine.open() } } }

    override fun onCreate() {
        super.onCreate()
        CrashReport.install(this)
        initText(this)
        com.chethan616.clearpdf.ui.theme.AppFont.load(this)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        // the phone running low while Artefact is in use counts too, not only once it's hidden: a
        // low-memory phone closed it after minutes of work (#210)
        if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW && engine.isCompleted) {
            engine.getCompleted().getOrNull()?.trimMemory()
        }
    }
}
