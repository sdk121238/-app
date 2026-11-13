package com.example.vitiligo.data.sync

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.os.PersistableBundle
import com.example.vitiligo.VitiligoApplication
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.util.concurrent.TimeUnit

internal class WorkspaceSyncScheduler(private val context: Context) {
    private val scheduler get() = checkNotNull(context.getSystemService(JobScheduler::class.java))

    fun cancelOtherSessions(sessionId: String?) {
        for (id in listOf(UPLOAD_JOB, PERIODIC_JOB)) {
            val pending = scheduler.getPendingJob(id) ?: continue
            if (sessionId != pending.extras.getString(SESSION_KEY)) scheduler.cancel(id)
        }
    }

    fun ensureUpload(sessionId: String) = ensure(UPLOAD_JOB, sessionId)
    fun ensurePeriodic(sessionId: String) = ensure(PERIODIC_JOB, sessionId)

    private fun ensure(id: Int, sessionId: String): Boolean {
        if (scheduler.getPendingJob(id)?.extras?.getString(SESSION_KEY) == sessionId) return false
        val job = JobInfo.Builder(id, ComponentName(context, WorkspaceSyncJobService::class.java))
            .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
            .setPersisted(true)
            .setExtras(PersistableBundle().apply { putString(SESSION_KEY, sessionId) })
            .setBackoffCriteria(TimeUnit.SECONDS.toMillis(30), JobInfo.BACKOFF_POLICY_EXPONENTIAL)
        if (id == PERIODIC_JOB) job.setPeriodic(TimeUnit.MINUTES.toMillis(15))
        return scheduler.schedule(job.build()) == JobScheduler.RESULT_SUCCESS
    }

    companion object {
        internal const val SESSION_KEY = "workspace-session"
        internal const val UPLOAD_JOB = 4181
        private const val PERIODIC_JOB = 4182
    }
}

/** Android can start the process for a job. Only an eligible, matching session can run it. */
class WorkspaceSyncJobService : JobService() {
    private val app get() = application as VitiligoApplication
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val running = mutableMapOf<Int, Job>()

    override fun onStartJob(params: JobParameters): Boolean {
        val sessionId = params.extras.getString(WorkspaceSyncScheduler.SESSION_KEY) ?: return false
        val sync = app.backgroundWorkspace(sessionId)?.sync ?: return false
        running[params.jobId] = scope.launch {
            val retry = try {
                sync.synchronizeInBackground()
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                true
            }
            running.remove(params.jobId)
            jobFinished(params, retry && app.backgroundWorkspace(sessionId) != null)
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        running.remove(params.jobId)?.cancel()
        val sessionId = params.extras.getString(WorkspaceSyncScheduler.SESSION_KEY) ?: return false
        return app.backgroundWorkspace(sessionId) != null
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }
}
