package com.example.cloud

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.documentfile.provider.DocumentFile
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkManager
import com.example.data.dao.BackupDao
import com.example.data.dao.CloudAccountDao
import com.example.data.dao.UploadTaskDao
import com.example.data.database.AppDatabase
import com.example.data.datastore.SettingsDataStore
import com.example.data.datastore.UserSettings
import com.example.data.entity.BackupDestination
import com.example.data.entity.BackupRecord
import com.example.data.entity.CloudAccount
import com.example.data.entity.UploadTask
import com.example.repository.MovingAverageSpeed
import com.example.service.UploadWorker
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

data class UploadLiveProgress(
    val isUploading: Boolean = false,
    val currentTaskId: Long = 0L,
    val currentBackupRecordId: Long = 0L,
    val currentAccountNickname: String = "",
    val currentFileName: String = "",
    val uploadedBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val progressPercent: Float = 0f,
    val speedText: String = "0 KB/s",
    val timeRemaining: String = "--",
    val activeTaskCount: Int = 0
)

data class QueueFatalFailure(
    val taskId: Long,
    val backupRecordId: Long,
    val accountNickname: String,
    val error: CloudError
)

data class QueueRunOutcome(
    val verifiedCount: Int,
    val retryableCount: Int,
    val nextRetryDelayMs: Long?,
    val fatalFailures: List<QueueFatalFailure>
)

/**
 * Throttles streaming upload throughput using chunked Thread.sleep intervals when a non-zero
 * speed limit (in KB/s) is configured. Zero means unlimited.
 */
internal class UploadSpeedLimiter(
    private val maxKbps: Int,
    private val isCancelled: () -> Boolean = { false }
) {
    private val maxBytesPerSec: Long = if (maxKbps > 0) maxKbps.toLong() * 1024L else 0L
    private val startTimeMs = System.currentTimeMillis()
    private var bytesAtStart = -1L

    fun onBytesTransferred(totalTransferred: Long) {
        if (isCancelled()) {
            throw CancellationException("Upload cancelled by user")
        }
        if (maxBytesPerSec <= 0L) return

        if (bytesAtStart < 0L) {
            bytesAtStart = totalTransferred
            return
        }
        val deltaBytes = (totalTransferred - bytesAtStart).coerceAtLeast(0L)
        if (deltaBytes <= 0L) return

        val expectedElapsedMs = (deltaBytes * 1000L) / maxBytesPerSec
        val actualElapsedMs = System.currentTimeMillis() - startTimeMs
        val sleepMs = expectedElapsedMs - actualElapsedMs
        if (sleepMs > 0L) {
            var remaining = minOf(sleepMs, 5000L)
            while (remaining > 0L) {
                if (isCancelled()) {
                    throw CancellationException("Upload cancelled by user")
                }
                val slice = minOf(remaining, 100L)
                Thread.sleep(slice)
                remaining -= slice
            }
        }
    }
}

class CloudUploadManager(
    private val context: Context,
    private val backupDao: BackupDao,
    private val cloudAccountDao: CloudAccountDao,
    private val uploadTaskDao: UploadTaskDao,
    private val credentialStore: CredentialStore,
    private val settingsDataStore: SettingsDataStore,
    private val clock: () -> Long = { System.currentTimeMillis() }
) {
    companion object {
        const val MAX_RETRIES = 5
        const val BASE_BACKOFF_MS = 30_000L
        const val MAX_BACKOFF_MS = 30L * 60L * 1000L // 30 minutes max

        @Volatile
        private var INSTANCE: CloudUploadManager? = null

        fun getInstance(context: Context): CloudUploadManager {
            return INSTANCE ?: synchronized(this) {
                val appCtx = context.applicationContext
                val db = AppDatabase.getInstance(appCtx)
                CloudUploadManager(
                    context = appCtx,
                    backupDao = db.backupDao(),
                    cloudAccountDao = db.cloudAccountDao(),
                    uploadTaskDao = db.uploadTaskDao(),
                    credentialStore = CredentialStore.getInstance(appCtx),
                    settingsDataStore = SettingsDataStore(appCtx)
                ).also { INSTANCE = it }
            }
        }

        fun computeExponentialBackoffMs(retryCount: Int, error: CloudError): Long {
            val expFactor = 1L shl (retryCount - 1).coerceIn(0, 10)
            val expDelay = (BASE_BACKOFF_MS * expFactor).coerceAtMost(MAX_BACKOFF_MS)
            val retryAfterMs = (error as? CloudError.RateLimited)?.retryAfterSeconds
                ?.takeIf { it > 0L }
                ?.times(1000L)
                ?: 0L
            return maxOf(expDelay, retryAfterMs).coerceAtMost(MAX_BACKOFF_MS)
        }
    }

    private val _liveProgress = MutableStateFlow(UploadLiveProgress())
    val liveProgress: StateFlow<UploadLiveProgress> = _liveProgress.asStateFlow()

    private val cancelledTaskIds = ConcurrentHashMap.newKeySet<Long>()
    private val cancelledBackupIds = ConcurrentHashMap.newKeySet<Long>()

    fun isTaskCancelled(taskId: Long, backupRecordId: Long): Boolean {
        return taskId in cancelledTaskIds || backupRecordId in cancelledBackupIds
    }

    fun resolveArtifactUrisForBackup(record: BackupRecord): List<Uri> {
        val persisted = BackupManifestGenerator.parseArtifactUris(record.artifactUris)
            .mapNotNull { raw ->
                try {
                    val uri = Uri.parse(raw)
                    if (uriExists(uri)) uri else null
                } catch (_: Exception) {
                    null
                }
            }
        if (persisted.isNotEmpty()) {
            return persisted
        }

        // Fallback: look up matching artifacts inside destinationUri folder
        if (record.destinationUri.isBlank()) return emptyList()
        return try {
            val treeUri = Uri.parse(record.destinationUri)
            val docDir = when (treeUri.scheme) {
                "content" -> DocumentFile.fromTreeUri(context, treeUri)
                "file" -> treeUri.path?.let { DocumentFile.fromFile(File(it)) }
                else -> null
            } ?: return emptyList()

            docDir.listFiles()
                .filter { file ->
                    file.isFile && (file.name?.startsWith(record.name) == true)
                }
                .map { it.uri }
        } catch (_: Exception) {
            emptyList()
        }
    }

    suspend fun enqueueBackupForUpload(
        backupRecord: BackupRecord,
        explicitAccountIds: List<Long>? = null,
        scheduleWorker: Boolean = true
    ): List<Long> = withContext(Dispatchers.IO) {
        cancelledBackupIds.remove(backupRecord.id)

        val settings = settingsDataStore.settingsFlow.first()
        val allAccounts = cloudAccountDao.getAllAccountsOnce()
        val targets: List<CloudAccount> = if (explicitAccountIds != null) {
            allAccounts.filter { it.enabled && it.id in explicitAccountIds }
        } else {
            settings.resolveTargetCloudAccounts(allAccounts)
        }

        if (targets.isEmpty()) return@withContext emptyList()

        val artifacts = resolveArtifactUrisForBackup(backupRecord)
        if (artifacts.isEmpty()) return@withContext emptyList()

        val existingTasks = uploadTaskDao.getTasksForBackupOnce(backupRecord.id)
        val createdTaskIds = mutableListOf<Long>()
        val now = clock()

        for (account in targets) {
            val remoteFolder = buildBackupRemoteFolder(account.remoteBasePath, backupRecord.name)

            // Ensure or update Cloud BackupDestination entry
            val existingDest = backupDao.getDestinationForBackupAndAccount(backupRecord.id, account.id)
            if (existingDest == null) {
                backupDao.insertDestination(
                    BackupDestination(
                        backupRecordId = backupRecord.id,
                        cloudAccountId = account.id,
                        destinationType = BackupDestination.TYPE_CLOUD,
                        state = BackupDestination.STATE_PENDING,
                        bytesUploaded = 0L,
                        remotePath = remoteFolder,
                        lastError = null,
                        updatedAt = now
                    )
                )
            } else if (existingDest.state != BackupDestination.STATE_VERIFIED &&
                existingDest.state != BackupDestination.STATE_COMPLETED
            ) {
                backupDao.updateCloudDestinationState(
                    backupRecordId = backupRecord.id,
                    cloudAccountId = account.id,
                    state = BackupDestination.STATE_PENDING,
                    bytesUploaded = existingDest.bytesUploaded,
                    lastError = null,
                    updatedAt = now
                )
            }

            for (artifactUri in artifacts) {
                val fileName = resolveFileName(artifactUri)
                // Security invariant: never queue non-.enc artifacts for an encrypted backup
                if (backupRecord.isEncrypted && !fileName.endsWith(".enc", ignoreCase = true)) {
                    val secError = "Blocked plaintext artifact '$fileName' for encrypted backup."
                    val blockedId = uploadTaskDao.insertTask(
                        UploadTask(
                            backupRecordId = backupRecord.id,
                            cloudAccountId = account.id,
                            localFileUri = artifactUri.toString(),
                            remotePath = "$remoteFolder$fileName",
                            totalBytes = resolveFileSize(artifactUri).coerceAtLeast(0L),
                            state = UploadTask.STATE_FAILED_FATAL,
                            lastError = secError,
                            createdAt = now
                        )
                    )
                    backupDao.updateCloudDestinationState(
                        backupRecordId = backupRecord.id,
                        cloudAccountId = account.id,
                        state = BackupDestination.STATE_FAILED,
                        bytesUploaded = 0L,
                        lastError = secError,
                        updatedAt = now
                    )
                    createdTaskIds.add(blockedId)
                    continue
                }

                val remotePath = "$remoteFolder$fileName"
                val existingTask = existingTasks.find {
                    it.cloudAccountId == account.id && it.localFileUri == artifactUri.toString()
                }

                if (existingTask != null) {
                    cancelledTaskIds.remove(existingTask.id)
                    when (existingTask.state) {
                        UploadTask.STATE_VERIFIED,
                        UploadTask.STATE_QUEUED,
                        UploadTask.STATE_UPLOADING,
                        UploadTask.STATE_VERIFYING -> {
                            createdTaskIds.add(existingTask.id)
                        }
                        else -> {
                            uploadTaskDao.resetTaskForManualRetry(existingTask.id)
                            createdTaskIds.add(existingTask.id)
                        }
                    }
                } else {
                    val fileSize = resolveFileSize(artifactUri).coerceAtLeast(0L)
                    val newId = uploadTaskDao.insertTask(
                        UploadTask(
                            backupRecordId = backupRecord.id,
                            cloudAccountId = account.id,
                            localFileUri = artifactUri.toString(),
                            remotePath = remotePath,
                            totalBytes = fileSize,
                            uploadedBytes = 0L,
                            state = UploadTask.STATE_QUEUED,
                            createdAt = now
                        )
                    )
                    createdTaskIds.add(newId)
                }
            }
        }

        if (scheduleWorker && createdTaskIds.isNotEmpty()) {
            scheduleUploadWorker(settingsOverride = settings)
        }

        createdTaskIds
    }

    suspend fun retryBackupUploads(
        backupRecordId: Long,
        scheduleWorker: Boolean = true
    ) = withContext(Dispatchers.IO) {
        cancelledBackupIds.remove(backupRecordId)
        val tasks = uploadTaskDao.getTasksForBackupOnce(backupRecordId)
        tasks.forEach { cancelledTaskIds.remove(it.id) }

        if (tasks.isEmpty()) {
            val record = backupDao.getBackupRecordById(backupRecordId)
            if (record != null) {
                enqueueBackupForUpload(record, explicitAccountIds = null, scheduleWorker = scheduleWorker)
            }
            return@withContext
        }

        uploadTaskDao.resetFailedTasksForBackup(backupRecordId)
        val destinations = backupDao.getDestinationsForBackupOnce(backupRecordId)
        val now = clock()
        destinations.filter { it.destinationType == BackupDestination.TYPE_CLOUD && it.cloudAccountId != null }
            .forEach { dest ->
                if (!BackupDestination.isSyncedState(dest.state)) {
                    backupDao.updateCloudDestinationState(
                        backupRecordId = backupRecordId,
                        cloudAccountId = dest.cloudAccountId!!,
                        state = BackupDestination.STATE_PENDING,
                        bytesUploaded = dest.bytesUploaded,
                        lastError = null,
                        updatedAt = now
                    )
                }
            }

        if (scheduleWorker) {
            scheduleUploadWorker()
        }
    }

    suspend fun retryTask(taskId: Long, scheduleWorker: Boolean = true) = withContext(Dispatchers.IO) {
        val task = uploadTaskDao.getTaskById(taskId) ?: return@withContext
        cancelledTaskIds.remove(taskId)
        cancelledBackupIds.remove(task.backupRecordId)
        uploadTaskDao.resetTaskForManualRetry(taskId)
        backupDao.updateCloudDestinationState(
            backupRecordId = task.backupRecordId,
            cloudAccountId = task.cloudAccountId,
            state = BackupDestination.STATE_PENDING,
            bytesUploaded = task.uploadedBytes,
            lastError = null,
            updatedAt = clock()
        )
        if (scheduleWorker) {
            scheduleUploadWorker()
        }
    }

    suspend fun cancelUploadForBackup(backupRecordId: Long) = withContext(Dispatchers.IO) {
        cancelledBackupIds.add(backupRecordId)
        val tasks = uploadTaskDao.getTasksForBackupOnce(backupRecordId)
        tasks.forEach { cancelledTaskIds.add(it.id) }
        uploadTaskDao.cancelActiveTasksForBackup(backupRecordId)
        backupDao.cancelActiveCloudDestinationsForBackup(backupRecordId, clock())

        val remainingActive = uploadTaskDao.getRunnableTasks(Long.MAX_VALUE)
        if (remainingActive.isEmpty()) {
            workManagerOrNull()?.cancelUniqueWork(UploadWorker.UNIQUE_WORK_NAME)
            _liveProgress.value = UploadLiveProgress()
        }
    }

    suspend fun cancelAllUploads() = withContext(Dispatchers.IO) {
        val all = uploadTaskDao.getAllTasksOnce()
        all.filter { UploadTask.isActiveOrPending(it.state) }.forEach { task ->
            cancelledTaskIds.add(task.id)
            uploadTaskDao.markCancelled(task.id)
            backupDao.updateCloudDestinationState(
                backupRecordId = task.backupRecordId,
                cloudAccountId = task.cloudAccountId,
                state = BackupDestination.STATE_CANCELLED,
                bytesUploaded = task.uploadedBytes,
                lastError = "Cancelled by user",
                updatedAt = clock()
            )
        }
        workManagerOrNull()?.cancelUniqueWork(UploadWorker.UNIQUE_WORK_NAME)
        _liveProgress.value = UploadLiveProgress()
    }

    private fun workManagerOrNull(): WorkManager? {
        return try {
            WorkManager.getInstance(context)
        } catch (_: IllegalStateException) {
            null
        }
    }

    suspend fun scheduleUploadWorker(
        delayMs: Long = 0L,
        settingsOverride: UserSettings? = null,
        forceReplace: Boolean = false
    ) {
        val wm = workManagerOrNull() ?: return
        val settings = settingsOverride ?: settingsDataStore.settingsFlow.first()
        val networkType = if (settings.uploadWifiOnly && !settings.uploadAllowMobileData) {
            NetworkType.UNMETERED
        } else {
            NetworkType.CONNECTED
        }

        val constraints = Constraints.Builder()
            .setRequiredNetworkType(networkType)
            .setRequiresCharging(settings.uploadOnlyWhileCharging)
            .setRequiresBatteryNotLow(settings.uploadBatteryNotLow)
            .build()

        val builder = OneTimeWorkRequestBuilder<UploadWorker>()
            .setConstraints(constraints)

        if (delayMs > 0L) {
            builder.setInitialDelay(delayMs, TimeUnit.MILLISECONDS)
        } else if (!settings.uploadOnlyWhileCharging && !settings.uploadBatteryNotLow) {
            builder.setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
        }

        val policy = if (delayMs > 0L || forceReplace) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.KEEP
        wm.enqueueUniqueWork(UploadWorker.UNIQUE_WORK_NAME, policy, builder.build())
    }

    suspend fun reschedulePendingUploadsIfNeeded() = withContext(Dispatchers.IO) {
        val allTasks = uploadTaskDao.getAllTasksOnce()
        val hasPending = allTasks.any {
            it.state == UploadTask.STATE_QUEUED ||
                it.state == UploadTask.STATE_FAILED_RETRYABLE ||
                it.state == UploadTask.STATE_UPLOADING ||
                it.state == UploadTask.STATE_VERIFYING
        }
        if (!hasPending) return@withContext
        val now = clock()
        val futureRetries = uploadTaskDao.getFutureRetryTasks(now)
        val delayMs = if (uploadTaskDao.getRunnableTasks(now).isNotEmpty()) {
            0L
        } else {
            futureRetries.firstOrNull()?.let { (it.nextRetryAt - now).coerceAtLeast(1_000L) } ?: 0L
        }
        scheduleUploadWorker(delayMs = delayMs, forceReplace = true)
    }

    suspend fun recoverInterruptedTasks() = withContext(Dispatchers.IO) {
        val interrupted = uploadTaskDao.getInterruptedActiveTasks()
        for (task in interrupted) {
            if (!isTaskCancelled(task.id, task.backupRecordId)) {
                uploadTaskDao.updateTask(
                    task.copy(state = UploadTask.STATE_QUEUED)
                )
            }
        }
    }

    suspend fun processPendingQueue(
        providerFactory: (CloudAccount) -> CloudProvider? = { account ->
            CloudProviderRegistry.createProvider(account.providerId, context)
        },
        onProgressNotify: ((progressPercent: Int, title: String, message: String) -> Unit)? = null
    ): QueueRunOutcome = withContext(Dispatchers.IO) {
        recoverInterruptedTasks()

        var verifiedCount = 0
        var retryableCount = 0
        val fatalFailures = mutableListOf<QueueFatalFailure>()
        val uploadedManifests = mutableSetOf<Pair<Long, Long>>() // (backupRecordId, cloudAccountId)

        val settings = settingsDataStore.settingsFlow.first()

        while (true) {
            val now = clock()
            val runnable = uploadTaskDao.getRunnableTasks(now)
            if (runnable.isEmpty()) break

            for (task in runnable) {
                if (isTaskCancelled(task.id, task.backupRecordId)) {
                    uploadTaskDao.markCancelled(task.id)
                    continue
                }

                val account = cloudAccountDao.getAccountById(task.cloudAccountId)
                val backupRecord = backupDao.getBackupRecordById(task.backupRecordId)

                if (account == null || !account.enabled) {
                    val errMsg = if (account == null) "Cloud account removed." else "Cloud account '${account.nickname}' is disabled."
                    uploadTaskDao.markFailedFatal(task.id, errMsg)
                    if (account != null) {
                        backupDao.updateCloudDestinationState(
                            backupRecordId = task.backupRecordId,
                            cloudAccountId = task.cloudAccountId,
                            state = BackupDestination.STATE_FAILED,
                            bytesUploaded = task.uploadedBytes,
                            lastError = errMsg,
                            updatedAt = clock()
                        )
                    }
                    continue
                }

                if (backupRecord == null) {
                    uploadTaskDao.markFailedFatal(task.id, "Backup record no longer exists.")
                    continue
                }

                val outcome = executeSingleTask(
                    task = task,
                    account = account,
                    backupRecord = backupRecord,
                    speedLimitKbps = settings.uploadSpeedLimitKbps,
                    providerFactory = providerFactory,
                    uploadedManifests = uploadedManifests,
                    totalActiveCount = runnable.size,
                    onProgressNotify = onProgressNotify
                )

                when (outcome) {
                    SingleTaskOutcome.Verified -> verifiedCount++
                    SingleTaskOutcome.Cancelled -> Unit
                    SingleTaskOutcome.Retryable -> retryableCount++
                    is SingleTaskOutcome.Fatal -> fatalFailures.add(outcome.failure)
                }
            }

            // Re-check if any new immediate QUEUED tasks arrived while running
            val more = uploadTaskDao.getRunnableTasks(clock())
            if (more.isEmpty()) break
        }

        _liveProgress.value = UploadLiveProgress()

        val futureRetries = uploadTaskDao.getFutureRetryTasks(clock())
        val nextDelay = futureRetries.firstOrNull()?.let { nextTask ->
            (nextTask.nextRetryAt - clock()).coerceAtLeast(1_000L)
        }

        QueueRunOutcome(
            verifiedCount = verifiedCount,
            retryableCount = retryableCount,
            nextRetryDelayMs = nextDelay,
            fatalFailures = fatalFailures
        )
    }

    private sealed class SingleTaskOutcome {
        data object Verified : SingleTaskOutcome()
        data object Cancelled : SingleTaskOutcome()
        data object Retryable : SingleTaskOutcome()
        data class Fatal(val failure: QueueFatalFailure) : SingleTaskOutcome()
    }

    private suspend fun executeSingleTask(
        task: UploadTask,
        account: CloudAccount,
        backupRecord: BackupRecord,
        speedLimitKbps: Int,
        providerFactory: (CloudAccount) -> CloudProvider?,
        uploadedManifests: MutableSet<Pair<Long, Long>>,
        totalActiveCount: Int,
        onProgressNotify: ((progressPercent: Int, title: String, message: String) -> Unit)?
    ): SingleTaskOutcome {
        val localUri = Uri.parse(task.localFileUri)
        val fileName = task.remotePath.substringAfterLast('/')

        // 1. Security invariant: zero plaintext leak for encrypted backups
        if (backupRecord.isEncrypted && !fileName.endsWith(".enc", ignoreCase = true)) {
            val secError = CloudError.InvalidConfiguration(
                "Security check blocked upload of unencrypted file '$fileName' for an encrypted backup."
            )
            return handleTaskError(task, account, secError)
        }

        if (!uriExists(localUri)) {
            return handleTaskError(
                task,
                account,
                CloudError.NotFound("Local backup file '$fileName' is missing.")
            )
        }

        // 2. Compute exact local size and streaming SHA-256 checksum before upload
        val (actualSize, localSha256) = try {
            computeSizeAndSha256(localUri)
        } catch (t: Throwable) {
            return handleTaskError(
                task,
                account,
                CloudErrorClassifier.fromThrowable(t, "Unable to read local backup file '$fileName'.")
            )
        }

        uploadTaskDao.updateFileMetadata(task.id, localSha256, actualSize)
        uploadTaskDao.markUploading(task.id)
        backupDao.updateCloudDestinationState(
            backupRecordId = task.backupRecordId,
            cloudAccountId = task.cloudAccountId,
            state = BackupDestination.STATE_IN_PROGRESS,
            bytesUploaded = task.uploadedBytes,
            lastError = null,
            updatedAt = clock()
        )

        val provider = providerFactory(account)
        if (provider == null) {
            return handleTaskError(
                task,
                account,
                CloudError.InvalidConfiguration("Cloud provider '${account.providerId}' is unavailable.")
            )
        }

        val creds = try {
            credentialStore.getCredentials(account.id)
        } catch (t: Throwable) {
            return handleTaskError(
                task,
                account,
                CloudErrorClassifier.fromThrowable(t, "Could not decrypt cloud account credentials.")
            )
        }

        try {
            val connectResult = provider.connect(
                CloudConnectionConfig(
                    accountId = account.id,
                    remoteBasePath = account.remoteBasePath,
                    credentials = creds
                )
            )
            if (connectResult is CloudResult.Failure) {
                return handleTaskError(task, account, connectResult.error)
            }

            val remoteFolder = task.remotePath.substringBeforeLast('/', "").trimEnd('/')
            if (remoteFolder.isNotEmpty()) {
                val folderRes = provider.ensureFolder(remoteFolder)
                if (folderRes is CloudResult.Failure) {
                    return handleTaskError(task, account, folderRes.error)
                }
            }

            val movingAverage = MovingAverageSpeed(windowDurationMs = 4000L)
            movingAverage.record(System.currentTimeMillis(), task.uploadedBytes)
            val speedLimiter = UploadSpeedLimiter(speedLimitKbps) {
                isTaskCancelled(task.id, task.backupRecordId)
            }
            var lastDbUpdateMs = 0L

            _liveProgress.value = UploadLiveProgress(
                isUploading = true,
                currentTaskId = task.id,
                currentBackupRecordId = task.backupRecordId,
                currentAccountNickname = account.nickname,
                currentFileName = fileName,
                uploadedBytes = task.uploadedBytes,
                totalBytes = actualSize,
                progressPercent = if (actualSize > 0L) (task.uploadedBytes.toFloat() / actualSize).coerceIn(0f, 1f) else 0f,
                speedText = "Starting...",
                timeRemaining = "--",
                activeTaskCount = totalActiveCount
            )
            onProgressNotify?.invoke(
                if (actualSize > 0L) ((task.uploadedBytes * 100L) / actualSize).toInt().coerceIn(0, 100) else 0,
                "Uploading to ${account.nickname}",
                fileName
            )

            val uploadResult = provider.upload(
                localUri = localUri,
                remotePath = task.remotePath
            ) { bytesTransferred, reportedTotal ->
                speedLimiter.onBytesTransferred(bytesTransferred)

                val effectiveTotal = maxOf(actualSize, reportedTotal).coerceAtLeast(1L)
                val nowMs = System.currentTimeMillis()
                movingAverage.record(nowMs, bytesTransferred)
                val speedBytes = movingAverage.getSpeedBytesPerSec()
                val remBytes = (effectiveTotal - bytesTransferred).coerceAtLeast(0L)
                val etaSec = if (speedBytes > 512L) remBytes / speedBytes else 0L
                val percentFloat = (bytesTransferred.toFloat() / effectiveTotal.toFloat()).coerceIn(0f, 1f)

                val speedStr = formatSpeed(speedBytes)
                val etaStr = formatEta(etaSec, speedBytes, remBytes)

                _liveProgress.value = UploadLiveProgress(
                    isUploading = true,
                    currentTaskId = task.id,
                    currentBackupRecordId = task.backupRecordId,
                    currentAccountNickname = account.nickname,
                    currentFileName = fileName,
                    uploadedBytes = bytesTransferred,
                    totalBytes = effectiveTotal,
                    progressPercent = percentFloat,
                    speedText = speedStr,
                    timeRemaining = etaStr,
                    activeTaskCount = totalActiveCount
                )

                if (nowMs - lastDbUpdateMs >= 400L || bytesTransferred >= effectiveTotal) {
                    lastDbUpdateMs = nowMs
                    val checkpointToken = "offset=$bytesTransferred/$effectiveTotal"
                    try {
                        uploadTaskDao.updateProgressSync(task.id, bytesTransferred, checkpointToken)
                    } catch (_: Exception) {}
                    onProgressNotify?.invoke(
                        (percentFloat * 100f).toInt().coerceIn(0, 100),
                        "Uploading to ${account.nickname}",
                        "$fileName • ${(percentFloat * 100f).toInt()}% • $speedStr"
                    )
                }
            }

            if (isTaskCancelled(task.id, task.backupRecordId)) {
                uploadTaskDao.markCancelled(task.id)
                backupDao.updateCloudDestinationState(
                    backupRecordId = task.backupRecordId,
                    cloudAccountId = task.cloudAccountId,
                    state = BackupDestination.STATE_CANCELLED,
                    bytesUploaded = task.uploadedBytes,
                    lastError = "Cancelled by user",
                    updatedAt = clock()
                )
                return SingleTaskOutcome.Cancelled
            }

            val uploaded = when (uploadResult) {
                is CloudResult.Success -> uploadResult.value
                is CloudResult.Failure -> {
                    // Save intermediate progress checkpoint if provider resumed/transferred part of the file
                    val liveBytes = _liveProgress.value.uploadedBytes
                    if (liveBytes > task.uploadedBytes) {
                        uploadTaskDao.updateProgress(
                            taskId = task.id,
                            uploadedBytes = liveBytes,
                            resumeToken = "partial=$liveBytes/$actualSize"
                        )
                    }
                    return handleTaskError(task, account, uploadResult.error)
                }
            }

            uploadTaskDao.updateProgress(
                taskId = task.id,
                uploadedBytes = actualSize,
                resumeToken = "uploaded=${uploaded.remoteId}"
            )

            // 3. Upload companion `<backupName>.manifest.json` next to the backup (once per backup+account)
            val manifestKey = backupRecord.id to account.id
            if (manifestKey !in uploadedManifests) {
                val manifestRes = uploadCompanionManifest(
                    provider = provider,
                    backupRecord = backupRecord,
                    remoteFolder = remoteFolder
                )
                if (manifestRes is CloudResult.Failure) {
                    return handleTaskError(task, account, manifestRes.error)
                }
                uploadedManifests.add(manifestKey)
            }

            // 4. Integrity Verification (VERIFYING -> VERIFIED)
            uploadTaskDao.markVerifying(task.id)
            onProgressNotify?.invoke(99, "Verifying ${account.nickname}", "Checking integrity of $fileName...")

            val verifyError = verifyRemoteArtifact(
                provider = provider,
                remoteFolder = remoteFolder,
                remotePath = task.remotePath,
                fileName = fileName,
                expectedSizeBytes = actualSize,
                expectedSha256 = localSha256,
                uploadResult = uploaded
            )
            if (verifyError != null) {
                return handleTaskError(task, account, verifyError)
            }

            // 5. Mark Task VERIFIED & update Cloud BackupDestination if all tasks for this account are VERIFIED
            uploadTaskDao.markVerified(task.id, actualSize)
            val tasksForAccount = uploadTaskDao.getTasksForBackupOnce(backupRecord.id)
                .filter { it.cloudAccountId == account.id }
            val allAccountTasksVerified = tasksForAccount.isNotEmpty() &&
                tasksForAccount.all { it.state == UploadTask.STATE_VERIFIED }
            val totalVerifiedForAccount = tasksForAccount
                .filter { it.state == UploadTask.STATE_VERIFIED }
                .sumOf { it.totalBytes }

            if (allAccountTasksVerified) {
                backupDao.updateCloudDestinationState(
                    backupRecordId = task.backupRecordId,
                    cloudAccountId = task.cloudAccountId,
                    state = BackupDestination.STATE_VERIFIED,
                    bytesUploaded = totalVerifiedForAccount,
                    lastError = null,
                    updatedAt = clock()
                )
            } else {
                backupDao.updateCloudDestinationState(
                    backupRecordId = task.backupRecordId,
                    cloudAccountId = task.cloudAccountId,
                    state = BackupDestination.STATE_IN_PROGRESS,
                    bytesUploaded = totalVerifiedForAccount,
                    lastError = null,
                    updatedAt = clock()
                )
            }

            return SingleTaskOutcome.Verified
        } catch (_: CancellationException) {
            uploadTaskDao.markCancelled(task.id)
            backupDao.updateCloudDestinationState(
                backupRecordId = task.backupRecordId,
                cloudAccountId = task.cloudAccountId,
                state = BackupDestination.STATE_CANCELLED,
                bytesUploaded = _liveProgress.value.uploadedBytes,
                lastError = "Cancelled by user",
                updatedAt = clock()
            )
            return SingleTaskOutcome.Cancelled
        } catch (t: Throwable) {
            return handleTaskError(task, account, CloudIoUtils.classifyThrowable(t))
        } finally {
            try {
                provider.disconnect()
            } catch (_: Exception) {}
        }
    }

    private suspend fun uploadCompanionManifest(
        provider: CloudProvider,
        backupRecord: BackupRecord,
        remoteFolder: String
    ): CloudResult<CloudUploadResult> {
        val artifactNames = resolveArtifactUrisForBackup(backupRecord)
            .map { resolveFileName(it) }
            .ifEmpty { listOf("${backupRecord.name}.${if (backupRecord.isEncrypted) "enc" else "zip"}") }

        val manifestJson = BackupManifestGenerator.generateManifestJson(
            record = backupRecord,
            artifactNames = artifactNames
        )
        val manifestFileName = "${backupRecord.name}.manifest.json"
        val tempFile = File(context.cacheDir, "upload_manifest_${backupRecord.id}_${System.nanoTime()}.json")
        return try {
            tempFile.writeText(manifestJson, Charsets.UTF_8)
            val remoteManifestPath = if (remoteFolder.isNotEmpty()) {
                "$remoteFolder/$manifestFileName"
            } else {
                manifestFileName
            }
            provider.upload(
                localUri = Uri.fromFile(tempFile),
                remotePath = remoteManifestPath
            )
        } catch (t: Throwable) {
            CloudResult.Failure(CloudIoUtils.classifyThrowable(t, "Failed to upload backup manifest."))
        } finally {
            tempFile.delete()
        }
    }

    private suspend fun verifyRemoteArtifact(
        provider: CloudProvider,
        remoteFolder: String,
        remotePath: String,
        fileName: String,
        expectedSizeBytes: Long,
        expectedSha256: String,
        uploadResult: CloudUploadResult
    ): CloudError? {
        // 1. Verify upload result reported exact size
        if (uploadResult.sizeBytes > 0L && uploadResult.sizeBytes != expectedSizeBytes) {
            return CloudError.Network(
                "Upload size mismatch for $fileName (expected $expectedSizeBytes bytes, remote reported ${uploadResult.sizeBytes})."
            )
        }

        // 2. Verify remote item via listing or exists()
        var matchedItem: CloudRemoteItem? = null
        val listFolder = remoteFolder.ifBlank { "" }
        when (val listRes = provider.list(listFolder)) {
            is CloudResult.Success -> {
                matchedItem = listRes.value.firstOrNull { !it.isFolder && it.name == fileName }
                if (matchedItem == null) {
                    val existsRes = provider.exists(remotePath)
                    if (existsRes.getOrNull() != true) {
                        return CloudError.Network(
                            "Verification failed: '$fileName' not found on remote server after upload."
                        )
                    }
                } else if (matchedItem.sizeBytes >= 0L && matchedItem.sizeBytes != expectedSizeBytes) {
                    return CloudError.Network(
                        "Verification failed: remote size ${matchedItem.sizeBytes} differs from local size $expectedSizeBytes for '$fileName'."
                    )
                }
            }
            is CloudResult.Failure -> {
                val existsRes = provider.exists(remotePath)
                if (existsRes is CloudResult.Failure) {
                    return existsRes.error
                }
                if (existsRes.getOrNull() != true) {
                    return CloudError.Network(
                        "Verification failed: '$fileName' does not exist remotely after upload."
                    )
                }
            }
        }

        // 3. Verify SHA-256 checksum whenever provider reports a 64-char SHA-256 digest
        if (provider.capabilities.supportsChecksum) {
            val remoteChecksum = uploadResult.checksumSha256 ?: matchedItem?.checksumSha256
            if (!remoteChecksum.isNullOrBlank() && remoteChecksum.length == 64 &&
                remoteChecksum.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }
            ) {
                if (!remoteChecksum.equals(expectedSha256, ignoreCase = true)) {
                    return CloudError.Network(
                        "Checksum mismatch after upload for '$fileName'. Will retry upload."
                    )
                }
            }
        }

        return null
    }

    private suspend fun handleTaskError(
        task: UploadTask,
        account: CloudAccount,
        error: CloudError
    ): SingleTaskOutcome {
        val now = clock()
        return if (error.isRetryable) {
            val nextCount = task.retryCount + 1
            if (nextCount <= MAX_RETRIES) {
                val backoffMs = computeExponentialBackoffMs(nextCount, error)
                val nextRetryAt = now + backoffMs
                uploadTaskDao.markFailedRetryable(
                    taskId = task.id,
                    retryCount = nextCount,
                    nextRetryAt = nextRetryAt,
                    error = error.message
                )
                backupDao.updateCloudDestinationState(
                    backupRecordId = task.backupRecordId,
                    cloudAccountId = account.id,
                    state = BackupDestination.STATE_PENDING,
                    bytesUploaded = task.uploadedBytes,
                    lastError = "Retry $nextCount/$MAX_RETRIES pending: ${error.message}",
                    updatedAt = now
                )
                SingleTaskOutcome.Retryable
            } else {
                val finalMsg = "Upload failed after $MAX_RETRIES retries: ${error.message}"
                val fatalErr = when (error) {
                    is CloudError.Timeout -> CloudError.Network(finalMsg, error.cause)
                    else -> error
                }
                uploadTaskDao.markFailedFatal(task.id, finalMsg)
                backupDao.updateCloudDestinationState(
                    backupRecordId = task.backupRecordId,
                    cloudAccountId = account.id,
                    state = BackupDestination.STATE_FAILED,
                    bytesUploaded = task.uploadedBytes,
                    lastError = finalMsg,
                    updatedAt = now
                )
                SingleTaskOutcome.Fatal(
                    QueueFatalFailure(
                        taskId = task.id,
                        backupRecordId = task.backupRecordId,
                        accountNickname = account.nickname,
                        error = fatalErr
                    )
                )
            }
        } else {
            uploadTaskDao.markFailedFatal(task.id, error.message)
            backupDao.updateCloudDestinationState(
                backupRecordId = task.backupRecordId,
                cloudAccountId = account.id,
                state = BackupDestination.STATE_FAILED,
                bytesUploaded = task.uploadedBytes,
                lastError = error.message,
                updatedAt = now
            )
            SingleTaskOutcome.Fatal(
                QueueFatalFailure(
                    taskId = task.id,
                    backupRecordId = task.backupRecordId,
                    accountNickname = account.nickname,
                    error = error
                )
            )
        }
    }

    private fun buildBackupRemoteFolder(basePath: String, backupName: String): String {
        val cleanBase = CloudIoUtils.sanitizeRelativePath(basePath).trimEnd('/')
        val cleanName = CloudIoUtils.sanitizeRelativePath(backupName).trim('/')
        val combined = if (cleanBase.isEmpty()) cleanName else "$cleanBase/$cleanName"
        return "$combined/"
    }

    private fun computeSizeAndSha256(uri: Uri): Pair<Long, String> {
        val input = CloudIoUtils.openUriInputStream(context, uri)
            ?: throw IllegalStateException("Cannot open local file for hashing: $uri")
        val digest = MessageDigest.getInstance("SHA-256")
        var total = 0L
        input.use { stream ->
            val buf = ByteArray(CloudIoUtils.STREAM_BUFFER_SIZE)
            var read: Int
            while (stream.read(buf).also { read = it } != -1) {
                digest.update(buf, 0, read)
                total += read
            }
        }
        val sha256 = digest.digest().joinToString("") { "%02x".format(it) }
        return total to sha256
    }

    private fun uriExists(uri: Uri): Boolean {
        return try {
            if (uri.scheme == "file" && !uri.path.isNullOrBlank()) {
                val f = File(uri.path!!)
                f.exists() && f.isFile
            } else {
                DocumentFile.fromSingleUri(context, uri)?.exists() == true
            }
        } catch (_: Exception) {
            false
        }
    }

    private fun resolveFileName(uri: Uri): String {
        if (uri.scheme == "file" && !uri.path.isNullOrBlank()) {
            return File(uri.path!!).name
        }
        try {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        if (idx >= 0 && !cursor.isNull(idx)) {
                            val name = cursor.getString(idx)
                            if (!name.isNullOrBlank()) return name
                        }
                    }
                }
        } catch (_: Exception) {}
        return uri.lastPathSegment?.substringAfterLast('/') ?: "backup_artifact.bin"
    }

    private fun resolveFileSize(uri: Uri): Long {
        return CloudIoUtils.resolveUriSize(context, uri)
    }

    private fun formatSpeed(bytesPerSec: Long): String {
        return when {
            bytesPerSec >= 1024L * 1024L -> "%.1f MB/s".format(bytesPerSec.toDouble() / (1024 * 1024))
            bytesPerSec >= 1024L -> "%.1f KB/s".format(bytesPerSec.toDouble() / 1024)
            else -> "$bytesPerSec B/s"
        }
    }

    private fun formatEta(seconds: Long, speedBytes: Long, remainingBytes: Long): String {
        if (remainingBytes <= 0L) return "Verifying..."
        if (speedBytes <= 512L || seconds <= 0L) return "--"
        return when {
            seconds >= 3600L -> "${seconds / 3600L}h ${(seconds % 3600L) / 60L}m"
            seconds >= 60L -> "${seconds / 60L}m ${seconds % 60L}s"
            else -> "${seconds}s"
        }
    }
}
