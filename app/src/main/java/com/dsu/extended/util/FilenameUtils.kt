package com.dsu.extended.util

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.documentfile.provider.DocumentFile

class FilenameUtils {

    companion object {

        /**
         * Append text to the end of all digits containing in a string
         * @param input String containing digits
         * @param textToAppend Text that will be appended
         * @return Formatted string, if there is no digits in "input", an empty string will be returned.
         */
        fun appendToDigitsToString(input: String, textToAppend: String): String {
            var newText = input.filter { it.isDigit() } + textToAppend
            if (newText == textToAppend) {
                newText = ""
            }
            return newText
        }

        /**
         * Tries to convert DocumentFile uri to real path.
         * Not guaranteed to work with all SAF providers.
         */
        fun getFilePath(uri: Uri, addQuotes: Boolean = false): String {
            val input = uri.path.orEmpty()
            val safStorage = input.substringAfter("/document/", "").replace("/tree/", "")
            val path = safStorage.substringAfter(':', "")
            val finalPath = when {
                path.contains("/storage/emulated") -> "file://$path"
                safStorage.contains("primary") -> "file:///storage/emulated/0/$path"
                else -> "file:///storage/${safStorage.replace(":", "/")}"
            }
            return if (addQuotes) {
                "'${finalPath.replace("'", "'\\''")}'"
            } else {
                finalPath
            }
        }

        fun queryName(resolver: ContentResolver, uri: Uri): String {
            val projection = arrayOf(OpenableColumns.DISPLAY_NAME)
            val queried = runCatching {
                resolver.query(uri, projection, null, null, null)?.use { cursor ->
                    val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (nameIndex >= 0 && cursor.moveToFirst()) {
                        cursor.getString(nameIndex)
                    } else {
                        null
                    }
                }
            }.getOrNull()
            if (!queried.isNullOrBlank()) {
                return queried
            }
            return uri.lastPathSegment
                ?.substringAfterLast('/')
                ?.substringAfterLast(':')
                ?.takeIf { it.isNotBlank() }
                ?: "image"
        }

        fun getDigits(input: String): String {
            return appendToDigitsToString(input, "")
        }

        fun getLengthFromFile(context: Context, uri: Uri): Long {
            return runCatching {
                DocumentFile.fromSingleUri(context, uri)?.length() ?: -1L
            }.getOrDefault(-1L)
        }
    }
}
