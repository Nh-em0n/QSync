package com.qsync.app

import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

class SyncWorker(appContext: Context, params: WorkerParameters) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val prefs = Prefs(applicationContext)
        if (!prefs.isLoggedIn() || !prefs.hasRepo()) {
            return@withContext Result.failure(workDataOf("error" to "Not logged in or no repo selected"))
        }

        val keysToSync = inputData.getStringArray(KEY_FILES)?.toSet()
        val scanner = FileScanner(applicationContext)
        val allFiles = scanner.scan()
        val candidates = allFiles.filter { item ->
            val shouldConsider = if (keysToSync != null) keysToSync.contains(item.localKey) else item.defaultSelected()
            shouldConsider && !prefs.isSynced(item.localKey)
        }

        if (candidates.isEmpty()) {
            return@withContext Result.success(workDataOf("message" to "Nothing new to sync"))
        }

        setForeground(createForegroundInfo(0, candidates.size, "Starting..."))

        val client = GitHubClient(prefs.token)
        var ok = 0
        var failed = 0
        val errors = mutableListOf<String>()

        candidates.forEachIndexed { index, item ->
            setForeground(createForegroundInfo(index + 1, candidates.size, item.displayName))
            try {
                // GitHub contents API has a hard limit around 100MB; be safe.
                if (item.sizeBytes > 100L * 1024L * 1024L) {
                    failed++
                    errors.add("${item.displayName}: too large for GitHub API (max 100MB)")
                    return@forEachIndexed
                }

                val file: File = FileScanner.resolveToFile(applicationContext, item)
                    ?: run {
                        failed++
                        errors.add("${item.displayName}: cannot read file")
                        return@forEachIndexed
                    }

                val sha = client.uploadFile(
                    owner = prefs.repoOwner,
                    repo = prefs.repoName,
                    branch = prefs.branch,
                    remotePath = item.remotePath,
                    localFile = file,
                    commitMessage = "Sync ${item.category.label.lowercase()}: ${item.displayName}"
                )
                prefs.markSynced(item.localKey, sha.ifBlank { "uploaded" })

                // Clean up temp copy if we made one
                if (item.file == null || item.file.absolutePath != file.absolutePath) {
                    file.delete()
                }
                ok++
            } catch (e: Exception) {
                failed++
                errors.add("${item.displayName}: ${e.message ?: "error"}")
            }
        }

        prefs.lastScanMillis = System.currentTimeMillis()
        val msg = "Synced $ok file(s), $failed failed"
        val data = workDataOf(
            "message" to msg,
            "ok" to ok,
            "failed" to failed,
            "errors" to errors.joinToString("\n").take(2000)
        )
        return@withContext if (failed > 0 && ok == 0) Result.failure(data) else Result.success(data)
    }

    private fun createForegroundInfo(current: Int, total: Int, name: String): ForegroundInfo {
        val notification = NotificationCompat.Builder(applicationContext, QSyncApp.CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_upload)
            .setContentTitle("QSync uploading")
            .setContentText("$current/$total: $name")
            .setProgress(total, current, false)
            .setOngoing(true)
            .build()
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(
                NOTIF_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } else {
            ForegroundInfo(NOTIF_ID, notification)
        }
    }

    companion object {
        const val KEY_FILES = "files_to_sync"
        const val NOTIF_ID = 1001
        const val WORK_NAME = "qsync_sync"
    }
}
