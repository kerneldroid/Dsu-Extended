package com.dsu.extended.core

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.net.toUri
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.documentfile.provider.DocumentFile
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import com.dsu.extended.preferences.AppPrefs
import com.dsu.extended.util.DataStoreUtils
import com.dsu.extended.util.FilenameUtils

class StorageManager(
    private val appContext: Context,
    private val preferences: DataStore<Preferences>,
) {

    object Constants {
        const val WORKSPACE_FOLDER = "workspace_dsuextended"
        internal const val COPY_BUFFER_BYTES = 256 * 1024
    }

    @Volatile
    private var rwPathAllowedByUser: String = ""
    private var workspaceFolder: DocumentFile? = null

    init {
        val coroutineScope = CoroutineScope(Dispatchers.IO)
        coroutineScope.launch {
            DataStoreUtils.readStringPref(preferences, AppPrefs.SAF_PATH, "") {
                arePermissionsGrantedToFolder(it)
            }
        }
    }

    fun arePermissionsGrantedToFolder(path: String): Boolean {
        val foldersUriPermissions = appContext.contentResolver.persistedUriPermissions
        for (folder in foldersUriPermissions) {
            val persistedUriString = folder.uri.toString()
            if (path == persistedUriString) {
                // If the granted folder no longer exists (deleted or restored from backup),
                // prompt the user to grant storage access again.
                val exists = runCatching {
                    DocumentFile.fromTreeUri(appContext, folder.uri)?.exists() == true
                }.getOrDefault(false)
                if (!exists) {
                    return false
                }

                if (folder.isWritePermission && folder.isReadPermission) {
                    rwPathAllowedByUser = path
                    return true
                }
            } else {
                // Revoke stale URI permissions we no longer need.
                runCatching {
                    appContext.revokeUriPermission(
                        folder.uri,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
                    )
                }
            }
        }
        return false
    }

    // Create or obtain the workspace subfolder inside the user-selected SAF directory.
    @Throws(IOException::class)
    private fun getWorkspaceFolder(): DocumentFile {
        workspaceFolder?.takeIf { it.canRead() }?.let { return it }

        val allowedPath = rwPathAllowedByUser
        if (allowedPath.isEmpty()) {
            throw IOException("Storage folder permission is missing; please re-grant storage access.")
        }

        val writeableDir =
            DocumentFile.fromTreeUri(appContext, allowedPath.toUri())
                ?: throw IOException("Workspace directory could not be opened.")

        val resolved = writeableDir.findFile(Constants.WORKSPACE_FOLDER)
            ?: writeableDir.createDirectory(Constants.WORKSPACE_FOLDER)
            ?: throw IOException("Failed to create workspace directory.")

        workspaceFolder = resolved
        return resolved
    }

    fun cleanWorkspaceFolder(deleteAlsoGzFile: Boolean) {
        for (file in getWorkspaceFolder().listFiles()) {
            if (deleteAlsoGzFile || !file.name.orEmpty().endsWith("gz", ignoreCase = true)) {
                file.delete()
            }
        }
    }

    private fun copyFileToSafFolder(inputFile: Uri): Uri {
        val clone: DocumentFile = createDocumentFile(getFilenameFromUri(inputFile))
        openInputStream(inputFile).use { input ->
            openOutputStream(clone.uri).use { output ->
                input.copyTo(output, bufferSize = Constants.COPY_BUFFER_BYTES)
            }
        }
        return clone.uri
    }

    fun writeStringToFile(content: String, filename: String): String {
        val file = createDocumentFile(filename)
        openOutputStream(file.uri).use { outputStream ->
            outputStream.write(content.toByteArray(Charsets.UTF_8))
        }
        return FilenameUtils.getFilePath(file.uri, false).replace("file://", "")
    }

    fun writeStringToExternalFileDir(content: String, filename: String): String {
        val externalFilesDir = appContext.getExternalFilesDir(null)
            ?: throw IOException("External files directory is unavailable.")
        val newFile = File(externalFilesDir, filename)
        newFile.writeText(content, Charsets.UTF_8)
        return newFile.absolutePath
    }

    fun writeStringToUri(content: String, uri: Uri): String {
        val outputStream = appContext.contentResolver.openOutputStream(uri)
            ?: throw IOException("Failed to open output stream for URI: $uri")
        outputStream.use {
            it.write(content.toByteArray(Charsets.UTF_8))
        }
        return FilenameUtils.getFilePath(uri, false).replace("file://", "")
    }

    fun writeZipToUri(entries: Map<String, String>, uri: Uri): String {
        val outputStream = appContext.contentResolver.openOutputStream(uri)
            ?: throw IOException("Failed to open output stream for URI: $uri")
        ZipOutputStream(outputStream).use { zipOutput ->
            entries.forEach { (entryName, entryContent) ->
                val zipEntry = ZipEntry(entryName)
                zipOutput.putNextEntry(zipEntry)
                zipOutput.write(entryContent.toByteArray(Charsets.UTF_8))
                zipOutput.closeEntry()
            }
        }
        return FilenameUtils.getFilePath(uri, false).replace("file://", "")
    }

    fun readFileFromAssets(filename: String): String {
        return appContext.assets.open(filename).bufferedReader()
            .use { it.readText() }
    }

    fun getFilenameFromUri(uri: Uri): String {
        return FilenameUtils.queryName(appContext.contentResolver, uri)
    }

    fun getFilesizeFromUri(uri: Uri): Long {
        return FilenameUtils.getLengthFromFile(appContext, uri)
    }

    fun openInputStream(uri: Uri): InputStream {
        return appContext.contentResolver.openInputStream(uri)
            ?: throw IOException("Failed to open input stream for URI: $uri")
    }

    fun openOutputStream(uri: Uri): OutputStream {
        return appContext.contentResolver.openOutputStream(uri)
            ?: throw IOException("Failed to open output stream for URI: $uri")
    }

    fun createDocumentFile(filename: String): DocumentFile {
        return getWorkspaceFolder().createFile("application/octet-stream", filename)
            ?: throw IOException("Failed to create document file: $filename")
    }

    fun getUriSafe(uri: Uri): Uri {
        if (isPathWrong(uri)) {
            return copyFileToSafFolder(uri)
        }
        return uri
    }

    private fun isPathWrong(uri: Uri): Boolean {
        return uri.path.orEmpty().contains("msf:")
    }
}
