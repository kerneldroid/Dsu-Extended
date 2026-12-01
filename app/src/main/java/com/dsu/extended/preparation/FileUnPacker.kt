package com.dsu.extended.preparation

import android.net.Uri
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.Locale
import kotlinx.coroutines.Job
import org.apache.commons.compress.compressors.gzip.GzipCompressorInputStream
import org.apache.commons.compress.compressors.gzip.GzipCompressorOutputStream
import org.apache.commons.compress.compressors.xz.XZCompressorInputStream
import com.dsu.extended.core.StorageManager

class FileUnPacker(
    private val storageManager: StorageManager,
    private val inputFile: Uri,
    private val outputFile: String,
    private val installationJob: Job,
    private val onProgressChange: (Float) -> Unit,
) {

    private val inputFileSize = storageManager.getFilesizeFromUri(inputFile)
    private var lastReportedProgress = -1f

    private fun copy(
        inputStr: InputStream,
        outputStr: OutputStream,
        onBytesProcessed: (Long) -> Unit,
    ) {
        inputStr.use { input ->
            outputStr.use { output ->
                val buffer = ByteArray(IO_BUFFER_BYTES)
                var read: Int
                var totalRead = 0L
                while (input.read(buffer).also { read = it } != -1 && !installationJob.isCancelled) {
                    if (read == 0) continue
                    output.write(buffer, 0, read)
                    totalRead += read.toLong()
                    onBytesProcessed(totalRead)
                }
                output.flush()
            }
        }
    }

    fun pack(): Pair<Uri, Long> {
        val finalFile = storageManager.createDocumentFile(outputFile)
        val inputStream = BufferedInputStream(storageManager.openInputStream(inputFile), IO_BUFFER_BYTES)
        val gzipOut = try {
            GzipCompressorOutputStream(
                BufferedOutputStream(storageManager.openOutputStream(finalFile.uri), IO_BUFFER_BYTES),
            )
        } catch (t: Throwable) {
            runCatching { inputStream.close() }
            throw t
        }

        copy(inputStream, gzipOut) {
            updateProgress(inputFileSize, it)
        }
        val fileLength = storageManager.getFilesizeFromUri(finalFile.uri)
        return Pair(finalFile.uri, fileLength)
    }

    fun unpack(): Pair<Uri, Long> {
        val finalFile = storageManager.createDocumentFile(outputFile)
        val rawInput = BufferedInputStream(storageManager.openInputStream(inputFile), IO_BUFFER_BYTES)
        val archiveInputStream = try {
            openArchiveStream(rawInput, storageManager.getFilenameFromUri(inputFile))
        } catch (t: Throwable) {
            runCatching { rawInput.close() }
            throw t
        }
        val outputStream = try {
            BufferedOutputStream(storageManager.openOutputStream(finalFile.uri), IO_BUFFER_BYTES)
        } catch (t: Throwable) {
            runCatching { archiveInputStream.close() }
            throw t
        }

        copy(archiveInputStream, outputStream) {
            val processed = (archiveInputStream as? GzipCompressorInputStream)?.compressedCount
                ?: (archiveInputStream as? XZCompressorInputStream)?.compressedCount
                ?: it
            updateProgress(inputFileSize, processed)
        }
        val fileLength = storageManager.getFilesizeFromUri(finalFile.uri)
        return Pair(finalFile.uri, fileLength)
    }

    /**
     * Streams a compressed image purely in memory to determine its exact
     * uncompressed byte length without writing gigabytes to flash storage.
     */
    fun measureUncompressedSize(): Long {
        val rawInput = BufferedInputStream(storageManager.openInputStream(inputFile), IO_BUFFER_BYTES)
        val archiveInputStream = try {
            openArchiveStream(rawInput, storageManager.getFilenameFromUri(inputFile))
        } catch (t: Throwable) {
            runCatching { rawInput.close() }
            throw t
        }
        return archiveInputStream.use { input ->
            val buffer = ByteArray(IO_BUFFER_BYTES)
            var totalUncompressed = 0L
            var read: Int
            while (input.read(buffer).also { read = it } != -1 && !installationJob.isCancelled) {
                if (read == 0) continue
                totalUncompressed += read.toLong()
                val compressed = (input as? GzipCompressorInputStream)?.compressedCount
                    ?: (input as? XZCompressorInputStream)?.compressedCount
                    ?: totalUncompressed
                updateProgress(inputFileSize, compressed)
            }
            totalUncompressed
        }
    }

    private fun openArchiveStream(rawInput: InputStream, filename: String): InputStream {
        val lower = filename.lowercase(Locale.ROOT)
        return when {
            lower.endsWith(".xz") || lower.endsWith("xz") -> XZCompressorInputStream(rawInput)
            lower.endsWith(".gz") || lower.endsWith(".gzip") || lower.endsWith("gz") || lower.endsWith("gzip") ->
                GzipCompressorInputStream(rawInput)
            else -> throw IOException("Unsupported archive file type: $filename")
        }
    }

    private fun updateProgress(fileSize: Long, processed: Long) {
        if (fileSize <= 0L) return
        val percent = (processed.toFloat() / fileSize.toFloat()).coerceIn(0f, 1f)
        if (lastReportedProgress < 0f || percent >= 1f || percent - lastReportedProgress >= MIN_PROGRESS_DELTA) {
            lastReportedProgress = percent
            onProgressChange(percent)
        }
    }

    private companion object {
        const val IO_BUFFER_BYTES = 256 * 1024
        const val MIN_PROGRESS_DELTA = 0.005f
    }
}
