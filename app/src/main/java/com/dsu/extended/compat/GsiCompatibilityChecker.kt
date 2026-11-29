package com.dsu.extended.compat

import android.content.Context
import android.net.Uri
import android.os.ParcelFileDescriptor
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.withContext
import com.dsu.extended.R
import com.dsu.extended.core.StorageManager
import com.dsu.extended.model.DSUConstants
import com.dsu.extended.model.DSUInstallationSource
import com.dsu.extended.model.Session

class GsiCompatibilityChecker(
    private val context: Context,
    private val session: Session,
    private val storageManager: StorageManager,
) {

    suspend fun check(
        source: DSUInstallationSource,
        onProgress: (Float) -> Unit = {},
    ): GsiCompatibilityReport = check(
        source,
        session.userSelection.userSelectedUserdata,
        session.userSelection.selectedFileName.trim(),
        onProgress,
    )

    suspend fun inspect(source: DSUInstallationSource): GsiCompatibilityReport =
        check(source, DSUConstants.DEFAULT_USERDATA, "", {})

    private suspend fun check(
        source: DSUInstallationSource,
        userdataBytes: Long,
        selectedName: String,
        onProgress: (Float) -> Unit,
    ): GsiCompatibilityReport =
        withContext(Dispatchers.IO) {
            val uri = source.uri
            val storedSize = runCatching { storageManager.getFilesizeFromUri(uri) }.getOrDefault(-1L)
            val displayName = selectedName.ifBlank { resolvedName(uri) }
            val budget = ScanBudget()

            var seekable: SeekableSource? = null
            try {
                seekable = openSeekable(uri)
                val input = GsiImageInput(
                    displayName = displayName,
                    storedSize = storedSize,
                    declaredRawSize = source.fileSize,
                    seekable = seekable,
                    streamFactory = {
                        val stream = runCatching { openStream(uri) }
                            .getOrElse { error -> seekable?.openStream() ?: throw error }
                        DeadlineInputStream(stream, budget)
                    },
                )
                val job = coroutineContext[Job]
                val facts = GsiImageAnalyzer().analyze(
                    input = input,
                    isCancelled = { job?.isActive == false },
                    budget = budget,
                    onProgress = onProgress,
                )
                val device = DeviceProfileReader().read()
                GsiCompatibilityEvaluator().evaluate(
                    facts = facts,
                    device = device,
                    userdataBytes = userdataBytes,
                    imageLabel = displayName,
                )
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                val facts = GsiFacts(
                    storedSizeBytes = storedSize,
                    declaredRawSizeBytes = source.fileSize,
                    error = t.message ?: t.javaClass.simpleName,
                )
                GsiCompatibilityEvaluator().evaluate(
                    facts = facts,
                    device = DeviceProfileReader().read(),
                    userdataBytes = userdataBytes,
                    imageLabel = displayName,
                )
            } finally {
                runCatching { seekable?.close() }
            }
        }

    private fun resolvedName(uri: Uri): String {
        return runCatching { storageManager.getFilenameFromUri(uri) }
            .getOrDefault("image")
            .ifBlank { "image" }
    }

    private fun openStream(uri: Uri): InputStream {
        return context.contentResolver.openInputStream(uri)
            ?: throw IOException(context.getString(R.string.compat_open_failed))
    }

    /**
     * SAF providers usually expose a real file descriptor, so ext4 metadata can
     * be read without decompressing or copying the whole image. Pipes and
     * providers that report no size fall back to sequential analysis.
     */
    private fun openSeekable(uri: Uri): SeekableSource? {
        return runCatching {
            val descriptor = context.contentResolver.openFileDescriptor(uri, "r") ?: return null
            val stream = ParcelFileDescriptor.AutoCloseInputStream(descriptor)
            try {
                val channel = stream.channel
                val size = channel.size()
                if (size <= 0L) {
                    stream.close()
                    null
                } else {
                    ChannelSeekableSource(channel, stream)
                }
            } catch (t: Throwable) {
                runCatching { stream.close() }
                null
            }
        }.getOrNull()
    }
}
