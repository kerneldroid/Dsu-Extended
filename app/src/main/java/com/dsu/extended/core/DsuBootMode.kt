package com.dsu.extended.core

import java.io.File

internal enum class DsuBootMode {
    DISABLED,
    ONE_SHOT,
    STICKY,
    UNKNOWN,
    ;

    companion object {
        const val METADATA_DIRECTORY = "/metadata/gsi/dsu"
        private const val ONE_SHOT_MARKER = "one_shot_boot"

        fun readMetadata(): DsuBootMode = runCatching {
            val directory = File(METADATA_DIRECTORY)
            val entries = directory.list() ?: return UNKNOWN
            fromMetadata(directory.resolve("install_status").readText(), entries.asIterable())
        }.getOrDefault(UNKNOWN)

        fun fromMetadata(status: String, entries: Iterable<String>): DsuBootMode {
            val value = status.trim()
            // AOSP bypasses the one-shot marker for "ok". It checks the marker
            // only while handling a pending boot-attempt counter.
            return when {
                value == "disabled" -> DISABLED
                value == "ok" -> STICKY
                value.toIntOrNull()?.let { it >= 0 } == true ->
                    if (ONE_SHOT_MARKER in entries) ONE_SHOT else STICKY
                else -> UNKNOWN
            }
        }
    }
}

enum class DsuBootConfirmation {
    FIRST_WARNING,
    FINAL_WARNING,
    APPROVED,
    ;

    fun advance(displayed: DsuBootConfirmation): DsuBootConfirmation = when {
        this != displayed -> this
        this == FIRST_WARNING -> FINAL_WARNING
        else -> APPROVED
    }
}
