package com.dsu.extended.preparation

import android.net.Uri
import java.io.IOException
import java.util.Locale
import kotlinx.coroutines.Job
import com.dsu.extended.core.StorageManager
import com.dsu.extended.model.DSUConstants
import com.dsu.extended.model.DSUInstallationSource
import com.dsu.extended.model.Session

class Preparation(
    private val storageManager: StorageManager,
    private val session: Session,
    private val job: Job,
    private val onStepUpdate: (step: InstallationStep) -> Unit,
    private val onPreparationProgressUpdate: (progress: Float) -> Unit,
    private val onCanceled: () -> Unit,
    private val onPreparationFinished: suspend (preparedDSU: DSUInstallationSource) -> Unit,
) : suspend () -> Unit {

    private val userSelectedImageSize = session.userSelection.userSelectedImageSize
    private val userSelectedFileUri = session.userSelection.selectedFileUri

    override suspend fun invoke() {
        if (session.preferences.useBuiltinInstaller && session.isRoot()) {
            prepareRooted()
            return
        }
        prepareForDSU()
    }

    private suspend fun prepareRooted() {
        val ext = getExtension(userSelectedFileUri)
        val source: DSUInstallationSource = when (ext) {
            "img" -> {
                DSUInstallationSource.SingleSystemImage(
                    userSelectedFileUri,
                    storageManager.getFilesizeFromUri(userSelectedFileUri),
                )
            }

            "xz", "gz", "gzip" -> {
                val result = extractFile(userSelectedFileUri)
                DSUInstallationSource.SingleSystemImage(result.first, result.second)
            }

            "zip" -> {
                DSUInstallationSource.DsuPackage(userSelectedFileUri)
            }

            else -> {
                throw IOException("Unsupported file type: .$ext")
            }
        }
        if (!job.isCancelled) {
            onPreparationFinished(source)
        } else {
            onCanceled()
        }
    }

    private suspend fun prepareForDSU() {
        storageManager.cleanWorkspaceFolder(true)
        val fileExtension = getExtension(userSelectedFileUri)
        val preparedFilePair =
            when (fileExtension) {
                "xz" -> prepareXz(userSelectedFileUri)
                "img" -> prepareImage(userSelectedFileUri)
                "gz", "gzip" -> prepareGz(userSelectedFileUri)
                "zip" -> prepareZip(userSelectedFileUri)
                else -> throw IOException("Unsupported file type: .$fileExtension")
            }

        val preparedUri = preparedFilePair.first
        val preparedFileSize = preparedFilePair.second

        val source = if (fileExtension == "zip") {
            DSUInstallationSource.DsuPackage(preparedUri)
        } else {
            DSUInstallationSource.SingleSystemImage(preparedUri, preparedFileSize)
        }

        onStepUpdate(InstallationStep.WAITING_USER_CONFIRMATION)

        storageManager.cleanWorkspaceFolder(job.isCancelled)

        if (!job.isCancelled) {
            onPreparationFinished(source)
        } else {
            onCanceled()
        }
    }

    private fun prepareZip(zipFile: Uri): Pair<Uri, Long> {
        val uri = getSafeUri(zipFile)
        return Pair(uri, -1)
    }

    private fun prepareXz(xzFile: Uri): Pair<Uri, Long> {
        val outputFile = getFileName(xzFile)
        onStepUpdate(InstallationStep.DECOMPRESSING_XZ)
        val imgFile = FileUnPacker(
            storageManager,
            xzFile,
            outputFile,
            job,
            onPreparationProgressUpdate,
        ).unpack()
        return prepareImage(imgFile.first)
    }

    private fun prepareImage(imageFile: Uri): Pair<Uri, Long> {
        val outputFile = "${getFileName(imageFile)}.img.gz"
        onStepUpdate(InstallationStep.COMPRESSING_TO_GZ)
        val compressedFilePair = FileUnPacker(
            storageManager,
            imageFile,
            outputFile,
            job,
            onPreparationProgressUpdate,
        ).pack()
        return Pair(compressedFilePair.first, storageManager.getFilesizeFromUri(imageFile))
    }

    private fun prepareGz(gzFile: Uri): Pair<Uri, Long> {
        val uri = getSafeUri(gzFile)
        if (userSelectedImageSize != DSUConstants.DEFAULT_IMAGE_SIZE) {
            return Pair(uri, userSelectedImageSize)
        }

        onStepUpdate(InstallationStep.PROCESSING)
        val fileSize = storageManager.getFilesizeFromUri(uri)

        // GZIP ISIZE (last 4 bytes, unsigned little-endian) stores uncompressed size mod 2^32.
        // For compressed files below 3 GiB, read the footer directly to avoid scanning the stream.
        if (fileSize in 5L until FAST_GZIP_SIZE_LIMIT_BYTES) {
            try {
                storageManager.openInputStream(uri).use { inputStream ->
                    var bytesToSkip = fileSize - 4L
                    while (bytesToSkip > 0L) {
                        val skipped = inputStream.skip(bytesToSkip)
                        if (skipped <= 0L) break
                        bytesToSkip -= skipped
                    }
                    if (bytesToSkip == 0L) {
                        val bytes = ByteArray(4)
                        var readTotal = 0
                        while (readTotal < 4) {
                            val r = inputStream.read(bytes, readTotal, 4 - readTotal)
                            if (r < 0) break
                            readTotal += r
                        }
                        if (readTotal == 4) {
                            val imageSize =
                                (bytes[0].toLong() and 0xFFL) or
                                    ((bytes[1].toLong() and 0xFFL) shl 8) or
                                    ((bytes[2].toLong() and 0xFFL) shl 16) or
                                    ((bytes[3].toLong() and 0xFFL) shl 24)
                            if (imageSize > fileSize) {
                                return Pair(uri, imageSize)
                            }
                        }
                    }
                }
            } catch (_: Exception) {
                // Fall back to streaming uncompressed byte count below.
            }
        }

        // Count uncompressed bytes in memory without writing a multi-gigabyte copy to storage.
        onStepUpdate(InstallationStep.DECOMPRESSING_GZIP)
        val uncompressedSize = FileUnPacker(
            storageManager = storageManager,
            inputFile = uri,
            outputFile = getFileName(uri),
            installationJob = job,
            onProgressChange = onPreparationProgressUpdate,
        ).measureUncompressedSize()
        return Pair(uri, uncompressedSize)
    }

    private fun extractFile(uri: Uri): Pair<Uri, Long> {
        return extractFile(uri, "system")
    }

    private fun extractFile(uri: Uri, partitionName: String): Pair<Uri, Long> {
        onStepUpdate(InstallationStep.EXTRACTING_FILE)
        return FileUnPacker(
            storageManager,
            uri,
            "$partitionName.img",
            job,
            onPreparationProgressUpdate,
        ).unpack()
    }

    private fun getSafeUri(uri: Uri): Uri {
        onStepUpdate(InstallationStep.COPYING_FILE)
        return storageManager.getUriSafe(uri)
    }

    private fun getFileName(uri: Uri): String {
        return storageManager.getFilenameFromUri(uri)
            .substringBeforeLast(".")
    }

    private fun getExtension(uri: Uri): String {
        return storageManager.getFilenameFromUri(uri)
            .substringAfterLast(".", "")
            .lowercase(Locale.ROOT)
    }

    private companion object {
        const val FAST_GZIP_SIZE_LIMIT_BYTES = 3L * 1024L * 1024L * 1024L
    }
}
