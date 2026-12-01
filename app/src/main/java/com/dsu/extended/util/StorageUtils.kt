package com.dsu.extended.util

import android.os.Environment
import android.os.StatFs
import java.util.Locale

class StorageUtils {

    companion object {

        fun getAllocInfo(allowedPercentage: Float): Pair<Boolean, Int> {
            val statFs = StatFs(Environment.getDataDirectory().absolutePath)
            val blockSize = statFs.blockSizeLong
            val totalSize = statFs.blockCountLong * blockSize
            val availableSize = statFs.availableBlocksLong * blockSize
            val hasAvailableStorage = totalSize > 0L &&
                (availableSize.toFloat() / totalSize.toFloat()) > allowedPercentage
            var availSizeInGb =
                (availableSize / 1024L / 1024L / 1024L).toInt().coerceAtLeast(0)

            // Reserve 4 GiB when space permits to account for temporary .img -> .img.gz packing.
            if (availSizeInGb >= 6) {
                availSizeInGb -= 4
            }

            val maximumAllowedForAllocation = availSizeInGb / 2
            return Pair(hasAvailableStorage, maximumAllowedForAllocation)
        }

        /**
         * Get free storage in GiB
         */
        fun getFreeStorageGB(): Int {
            return runCatching {
                val statFs = StatFs(Environment.getDataDirectory().absolutePath)
                val blockSize = statFs.blockSizeLong
                val availableSize = statFs.availableBlocksLong * blockSize
                (availableSize / 1024L / 1024L / 1024L).toInt().coerceAtLeast(0)
            }.getOrDefault(0)
        }

        /**
         * Get total storage in GiB
         */
        fun getTotalStorageGB(): Int {
            return runCatching {
                val statFs = StatFs(Environment.getDataDirectory().absolutePath)
                val blockSize = statFs.blockSizeLong
                val totalSize = statFs.blockCountLong * blockSize
                (totalSize / 1024L / 1024L / 1024L).toInt().coerceAtLeast(0)
            }.getOrDefault(0)
        }

        /**
         * Get used storage percentage
         */
        fun getUsedStoragePercentage(): Float {
            return runCatching {
                val statFs = StatFs(Environment.getDataDirectory().absolutePath)
                val blockSize = statFs.blockSizeLong
                val totalSize = statFs.blockCountLong * blockSize
                if (totalSize <= 0L) return 0f
                val availableSize = statFs.availableBlocksLong * blockSize
                val usedSize = (totalSize - availableSize).coerceAtLeast(0L)
                ((usedSize.toFloat() / totalSize.toFloat()) * 100f).coerceIn(0f, 100f)
            }.getOrDefault(0f)
        }

        /**
         * Format size to human-readable string
         */
        fun formatSize(bytes: Long): String {
            val safeBytes = bytes.coerceAtLeast(0L)
            return when {
                safeBytes >= 1024L * 1024L * 1024L -> {
                    val gb = safeBytes / (1024.0 * 1024.0 * 1024.0)
                    String.format(Locale.US, "%.1f GB", gb)
                }
                safeBytes >= 1024L * 1024L -> {
                    val mb = safeBytes / (1024.0 * 1024.0)
                    String.format(Locale.US, "%.1f MB", mb)
                }
                safeBytes >= 1024L -> {
                    val kb = safeBytes / 1024.0
                    String.format(Locale.US, "%.1f KB", kb)
                }
                else -> "$safeBytes B"
            }
        }
    }
}
