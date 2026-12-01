package com.dsu.extended.model

import android.net.Uri
import kotlinx.coroutines.flow.MutableStateFlow
import com.dsu.extended.util.FilenameUtils
import com.dsu.extended.util.OperationMode

data class InstallationPreferences(
    var isUnmountSdCard: Boolean = false,
    var useBuiltinInstaller: Boolean = false,
)

class UserSelection(
    var userSelectedUserdata: Long = DSUConstants.DEFAULT_USERDATA,
    var userSelectedImageSize: Long = DSUConstants.DEFAULT_IMAGE_SIZE,
    var selectedFileUri: Uri = Uri.EMPTY,
    var selectedFileName: String = "",
) {

    fun getUserDataSizeAsGB(): String = "${(this.userSelectedUserdata / 1024L / 1024L / 1024L)}"

    fun setUserDataSize(size: String) {
        userSelectedUserdata = parseUserDataSizeBytes(size)
    }

    fun setImageSize(size: String) {
        userSelectedImageSize = parseImageSizeBytes(size)
    }

    companion object {
        private const val BYTES_PER_GIB = 1024L * 1024L * 1024L
        private const val MAX_USERDATA_GB = 4096L

        internal fun parseUserDataSizeBytes(size: String): Long {
            val gb = FilenameUtils.getDigits(size).toLongOrNull()
            return if (gb != null && gb > 0L) {
                gb.coerceAtMost(MAX_USERDATA_GB) * BYTES_PER_GIB
            } else {
                DSUConstants.DEFAULT_USERDATA
            }
        }

        internal fun parseImageSizeBytes(size: String): Long {
            val parsed = FilenameUtils.getDigits(size).toLongOrNull()
            return if (parsed != null && parsed > 0L) {
                parsed
            } else {
                DSUConstants.DEFAULT_IMAGE_SIZE
            }
        }
    }

    fun isCustomImageSize(): Boolean {
        return userSelectedImageSize != DSUConstants.DEFAULT_IMAGE_SIZE
    }

    override fun toString(): String {
        return "UserSelection(userSelectedUserdata=$userSelectedUserdata, " +
            "userSelectedImageSize=$userSelectedImageSize, " +
            "selectedFileUri=$selectedFileUri, " +
            "selectedFileName=$selectedFileName)"
    }
}

class Session(
    var userSelection: UserSelection = UserSelection(),
    var dsuInstallation: DSUInstallationSource = DSUInstallationSource(),
    var preferences: InstallationPreferences = InstallationPreferences(),
    var operationMode: MutableStateFlow<OperationMode> = MutableStateFlow(OperationMode.ADB),
    // Single source of truth for DSU status, owned by the app layer.
    // The widget only renders this (persisted) state, never probes it itself.
    var dsuInstalled: MutableStateFlow<Boolean> = MutableStateFlow(false),
    var dsuRunning: MutableStateFlow<Boolean> = MutableStateFlow(false),
) {

    fun isRoot(): Boolean {
        return (
            operationMode.value == OperationMode.SYSTEM_AND_ROOT ||
                operationMode.value == OperationMode.ROOT
            )
    }

    fun getOperationMode() = operationMode.value
    fun setOperationMode(newOpMode: OperationMode) {
        operationMode.value = newOpMode
    }

    // Only populated on UNROOTED mode
    var installationScriptPath = ""

    fun getInstallationParameters(): Triple<Long, String, Long> {
        val userdataSize = userSelection.userSelectedUserdata
        val absoluteFilePath = FilenameUtils.getFilePath(dsuInstallation.uri, true)

        var imageSize = dsuInstallation.fileSize
        if (userSelection.isCustomImageSize()) {
            imageSize = userSelection.userSelectedImageSize
        }
        return Triple(userdataSize, absoluteFilePath, imageSize)
    }

    override fun toString(): String {
        return "$userSelection\n$dsuInstallation\n$preferences\noperationMode: ${operationMode.value}"
    }
}
