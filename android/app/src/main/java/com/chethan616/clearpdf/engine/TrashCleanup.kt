package com.chethan616.clearpdf.engine

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import java.io.File
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.*

class TrashCleanup : JobService() {
    private var task: Job? = null

    override fun onStartJob(params: JobParameters): Boolean {
        task = CoroutineScope(Dispatchers.Main).launch {
            val success = withContext(Dispatchers.IO) {
                runCatching { RecentlyDeleted(File(filesDir, "Created"), File(noBackupFilesDir, "trash"), contentResolver).entries() }.isSuccess
            }
            jobFinished(params, !success)
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        task?.cancel()
        return true
    }

    companion object {
        private const val JOB_ID = 287
        fun schedule(context: Context) {
            val scheduler = context.getSystemService(JobScheduler::class.java)
            if (scheduler.getPendingJob(JOB_ID) == null) {
                scheduler.schedule(JobInfo.Builder(JOB_ID, ComponentName(context, TrashCleanup::class.java))
                    .setPeriodic(TimeUnit.DAYS.toMillis(1)).build())
            }
        }
    }
}
