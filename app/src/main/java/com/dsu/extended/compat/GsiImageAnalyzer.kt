package com.dsu.extended.compat

import java.io.BufferedInputStream
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.CancellationException
import java.util.zip.GZIPInputStream
import java.util.zip.ZipInputStream
import org.tukaani.xz.XZInputStream

/**
 * Reads enough of a GSI to make a useful compatibility decision: container,
 * filesystem, sparse format, size, partition layout and build.prop values.
 * Nothing is mounted or executed; the image is only read.
 *
 * Analysis is best-effort by design. Filesystem metadata is read directly when
 * the source is seekable, and anything that would require walking the whole
 * image is capped by [ScanBudget] so a multi-gigabyte image cannot leave the
 * user on an endless "Validating image" spinner.
 */
class GsiImageAnalyzer {

    fun analyze(
        input: GsiImageInput,
        isCancelled: () -> Boolean = { false },
        budget: ScanBudget = ScanBudget(),
        onProgress: (Float) -> Unit = {},
    ): GsiFacts {
        var header = ByteArray(0)
        return try {
            checkCancelled(isCancelled)
            header = input.readHeader()
            when (detectContainer(header)) {
                ImageContainer.GZIP -> analyzeCompressed(
                    input = input,
                    container = ImageContainer.GZIP,
                    isCancelled = isCancelled,
                    budget = budget,
                    onProgress = onProgress,
                ) { GZIPInputStream(BufferedInputStream(it, BUFFER_BYTES)) }

                ImageContainer.XZ -> analyzeCompressed(
                    input = input,
                    container = ImageContainer.XZ,
                    isCancelled = isCancelled,
                    budget = budget,
                    onProgress = onProgress,
                ) { XZInputStream(BufferedInputStream(it, BUFFER_BYTES)) }

                ImageContainer.ZIP -> analyzeZip(input, isCancelled, budget, onProgress)
                ImageContainer.RAW -> analyzeRaw(input, header, isCancelled, budget, onProgress)
            }
        } catch (expired: ScanBudget.ExpiredException) {
            partialFacts(header, input)
        } catch (t: Throwable) {
            if (t is CancellationException) throw t
            GsiFacts(
                container = detectContainer(header),
                storedSizeBytes = input.storedSize,
                declaredRawSizeBytes = input.declaredRawSize,
                error = t.message ?: t.javaClass.simpleName,
            )
        }
    }

    private fun analyzeCompressed(
        input: GsiImageInput,
        container: ImageContainer,
        isCancelled: () -> Boolean,
        budget: ScanBudget,
        onProgress: (Float) -> Unit,
        streamFactory: (InputStream) -> InputStream,
    ): GsiFacts {
        val raw = input.openStream()
        val decompressed = try {
            streamFactory(raw)
        } catch (t: Throwable) {
            runCatching { raw.close() }
            throw t
        }
        return decompressed.use {
            analyzeLogicalStream(
                stream = it,
                container = container,
                input = input,
                expectedRawSize = input.declaredRawSize,
                isCancelled = isCancelled,
                budget = budget,
                onProgress = onProgress,
            )
        }
    }

    private fun analyzeRaw(
        input: GsiImageInput,
        header: ByteArray,
        isCancelled: () -> Boolean,
        budget: ScanBudget,
        onProgress: (Float) -> Unit,
    ): GsiFacts {
        val sparseContainer = isSparseHeader(header)
        var sparseView: SparseSeekableSource? = null
        var factsHeader = header
        if (sparseContainer) {
            val source = input.seekableSource
            if (source != null) {
                runCatching { SparseSeekableSource(source, budget) }.getOrNull()?.let { view ->
                    val logicalHeader = runCatching {
                        view.readExactly(0L, GsiImageInput.HEADER_BYTES)
                    }.getOrNull()
                    if (logicalHeader != null) {
                        sparseView = view
                        factsHeader = logicalHeader
                    }
                }
            }
        }

        val detected = baseFacts(factsHeader, ImageContainer.RAW, input)
        val base = detected.copy(
            sparse = sparseContainer,
            rawSizeBytes = sparseView?.size
                ?: detected.rawSizeBytes.takeIf { it > 0L }
                ?: input.storedSize.takeIf { !sparseContainer && it > 0L }
                ?: 0L,
        )
        if (base.hasGpt || base.hasSuper || base.hasBootMagic) return base

        val ext4Source = sparseView ?: input.seekableSource
        if (base.fileSystem == ImageFileSystem.EXT4 && ext4Source != null) {
            val ext4 = Ext4Image(ext4Source)
            val info = runCatching { ext4.open() }.getOrNull()
            if (info != null) {
                val props = runCatching { ext4.readBuildProps() }.getOrDefault(emptyMap())
                if (props.isNotEmpty()) {
                    return base.copy(
                        fileSystem = ImageFileSystem.EXT4,
                        rawSizeBytes = info.rawSize,
                        props = props,
                        propsSource = "ext4",
                    )
                }
            }
        }

        // Sparse images, EROFS and ext4 layouts the parser cannot follow are read
        // sequentially, but only until the budget is spent.
        return analyzeLogicalStream(
            stream = input.openStream(),
            container = ImageContainer.RAW,
            input = input,
            expectedRawSize = base.rawSizeBytes.takeIf { it > 0L } ?: input.declaredRawSize,
            isCancelled = isCancelled,
            budget = budget,
            onProgress = onProgress,
        )
    }

    private fun analyzeLogicalStream(
        stream: InputStream,
        container: ImageContainer,
        input: GsiImageInput,
        expectedRawSize: Long,
        isCancelled: () -> Boolean,
        budget: ScanBudget,
        onProgress: (Float) -> Unit,
    ): GsiFacts {
        val buffered = BufferedInputStream(stream, BUFFER_BYTES)
        val logical = try {
            SparseStream(buffered)
        } catch (t: Throwable) {
            runCatching { buffered.close() }
            throw t
        }
        logical.use {
            if (logical.unsparseSize > MAX_DECODED_BYTES) {
                throw IOException("Decoded image exceeds safety limit")
            }
            val first = ByteArray(GsiImageInput.HEADER_BYTES)
            var firstLength = 0
            var stalledReads = 0
            while (firstLength < first.size) {
                budget.check()
                val read = logical.read(first, firstLength, first.size - firstLength)
                if (read < 0) break
                if (read == 0) {
                    if (++stalledReads > MAX_STALLED_READS) throw IOException("Image stream stalled")
                    continue
                }
                stalledReads = 0
                firstLength += read
            }
            val facts = baseFacts(first.copyOf(firstLength), container, input).copy(
                sparse = logical.isSparse,
            )
            val scanner = PropLineScanner()
            scanner.accept(first, 0, firstLength)
            var totalRead = firstLength.toLong()
            val totalBytes = when {
                logical.unsparseSize > 0L -> logical.unsparseSize
                expectedRawSize > 0L -> expectedRawSize
                else -> 0L
            }
            val progressStep = if (totalBytes > 0L) maxOf(PROGRESS_MIN_STEP, totalBytes / PROGRESS_STEPS) else 0L
            var lastReported = totalRead
            if (totalBytes > 0L) onProgress(progress(totalRead, totalBytes))
            var reachedEof = false
            val buffer = ByteArray(BUFFER_BYTES)
            while (true) {
                checkCancelled(isCancelled)
                if (budget.isExpired) break
                val read = try {
                    logical.read(buffer, 0, buffer.size)
                } catch (_: ScanBudget.ExpiredException) {
                    break
                }
                if (read < 0) {
                    reachedEof = true
                    break
                }
                if (read == 0) {
                    if (++stalledReads > MAX_STALLED_READS) throw IOException("Image stream stalled")
                    continue
                }
                stalledReads = 0
                totalRead += read
                if (totalRead > MAX_DECODED_BYTES) {
                    throw IOException("Decoded image exceeds safety limit")
                }
                scanner.accept(buffer, 0, read)
                if (totalBytes > 0L && totalRead - lastReported >= progressStep) {
                    lastReported = totalRead
                    onProgress(progress(totalRead, totalBytes))
                }
                // build.prop lives in one contiguous file, so once the values
                // that drive the decisions are in hand there is nothing left to
                // learn from the remaining gigabytes.
                if (scanner.hasDecisionProps()) break
            }
            if (reachedEof) {
                scanner.flush()
                if (totalBytes > 0L) onProgress(1f)
            }
            val knownSize = logical.unsparseSize.takeIf { it > 0L }
            val rawSize = knownSize
                ?: expectedRawSize.takeIf { it > 0L }
                ?: totalRead.takeIf { reachedEof }
                ?: 0L
            val mismatch = reachedEof &&
                knownSize == null &&
                expectedRawSize > 0L &&
                kotlin.math.abs(expectedRawSize - totalRead) > SIZE_MISMATCH_TOLERANCE
            return facts.copy(
                sparse = logical.isSparse,
                rawSizeBytes = rawSize,
                props = scanner.props,
                propsSource = "stream",
                scanComplete = reachedEof,
                sizeMismatch = mismatch,
            )
        }
    }

    private fun analyzeZip(
        input: GsiImageInput,
        isCancelled: () -> Boolean,
        budget: ScanBudget,
        onProgress: (Float) -> Unit,
    ): GsiFacts {
        val images = mutableListOf<String>()

        ZipInputStream(BufferedInputStream(input.openStream(), BUFFER_BYTES)).use { zip ->
            while (true) {
                checkCancelled(isCancelled)
                budget.check()
                val entry = zip.nextEntry ?: break
                if (!entry.isDirectory && entry.name.endsWith(".img")) {
                    images += entry.name
                    val partition = entry.name.substringAfterLast('/').dropLast(IMAGE_SUFFIX_LENGTH)
                    if (partition == "system") {
                        val facts = analyzeLogicalStream(
                            stream = zip,
                            container = ImageContainer.ZIP,
                            input = input,
                            expectedRawSize = entry.size.takeIf { it > 0L } ?: input.declaredRawSize,
                            isCancelled = isCancelled,
                            budget = budget,
                            onProgress = onProgress,
                        )
                        return facts.copy(zipImages = images)
                    }
                }
                zip.closeEntry()
            }
        }

        return GsiFacts(
            container = ImageContainer.ZIP,
            storedSizeBytes = input.storedSize,
            declaredRawSizeBytes = input.declaredRawSize,
            zipImages = images,
        )
    }

    private fun partialFacts(header: ByteArray, input: GsiImageInput): GsiFacts {
        val container = detectContainer(header)
        return baseFacts(header, container, input).copy(
            propsSource = null,
            scanComplete = false,
        )
    }

    private fun progress(processed: Long, total: Long): Float =
        (processed.toDouble() / total.toDouble()).coerceIn(0.0, 1.0).toFloat()

    private fun checkCancelled(isCancelled: () -> Boolean) {
        if (isCancelled()) throw CancellationException("GSI analysis cancelled")
    }

    private fun isSparseHeader(header: ByteArray): Boolean =
        header.size >= 4 && le32(header, 0) == SPARSE_MAGIC

    private fun baseFacts(
        header: ByteArray,
        container: ImageContainer,
        input: GsiImageInput,
    ): GsiFacts {
        val sparse = isSparseHeader(header)
        val rawSize = if (sparse && header.size >= 28) {
            val blockSize = le32(header, 12).toLong() and 0xFFFFFFFFL
            val blocks = le32(header, 16).toLong() and 0xFFFFFFFFL
            blockSize * blocks
        } else {
            input.declaredRawSize
        }
        return GsiFacts(
            container = container,
            fileSystem = detectFileSystem(header),
            sparse = sparse,
            rawSizeBytes = rawSize,
            storedSizeBytes = input.storedSize,
            declaredRawSizeBytes = input.declaredRawSize,
            hasGpt = hasGpt(header),
            hasSuper = hasSuper(header),
            hasBootMagic = ascii(header, 0, 8) == "ANDROID!",
        )
    }

    private fun detectContainer(header: ByteArray): ImageContainer {
        if (header.size >= 2 && header[0] == 0x1F.toByte() && header[1] == 0x8B.toByte()) {
            return ImageContainer.GZIP
        }
        if (header.size >= 6 &&
            header[0] == 0xFD.toByte() &&
            header[1] == 0x37.toByte() &&
            header[2] == 0x7A.toByte() &&
            header[3] == 0x58.toByte() &&
            header[4] == 0x5A.toByte() &&
            header[5] == 0x00.toByte()
        ) {
            return ImageContainer.XZ
        }
        if (header.size >= 4 &&
            header[0] == 'P'.code.toByte() &&
            header[1] == 'K'.code.toByte() &&
            ((header[2] == 0x03.toByte() && header[3] == 0x04.toByte()) ||
                (header[2] == 0x05.toByte() && header[3] == 0x06.toByte()) ||
                (header[2] == 0x07.toByte() && header[3] == 0x08.toByte()))
        ) {
            return ImageContainer.ZIP
        }
        return ImageContainer.RAW
    }

    private fun detectFileSystem(header: ByteArray): ImageFileSystem {
        if (header.size >= 1082 && le16(header, 1080) == EXT4_MAGIC) {
            return ImageFileSystem.EXT4
        }
        if (header.size >= 1028) {
            when (le32(header, 1024)) {
                EROFS_MAGIC -> return ImageFileSystem.EROFS
                F2FS_MAGIC -> return ImageFileSystem.F2FS
            }
        }
        return ImageFileSystem.UNKNOWN
    }

    private fun hasGpt(header: ByteArray): Boolean {
        if (ascii(header, 512, 8) == "EFI PART") return true
        if (header.size < 512) return false
        val bootSignature = le16(header, 510)
        val protectiveType = header[450].toInt() and 0xFF
        return bootSignature == 0xAA55 && protectiveType == 0xEE
    }

    private fun hasSuper(header: ByteArray): Boolean {
        return (header.size >= 4 && le32(header, 0) == SUPER_MAGIC) ||
            (header.size >= 4100 && le32(header, 4096) == SUPER_MAGIC)
    }

    private fun ascii(bytes: ByteArray, offset: Int, length: Int): String {
        if (offset < 0 || length <= 0 || offset + length > bytes.size) return ""
        return String(bytes, offset, length, Charsets.US_ASCII)
    }

    /**
     * Zero-allocation-hot-path scanner for `ro.*=` build.prop lines inside raw
     * byte streams. Avoids UTF-8 decoding unless the line actually contains the
     * ASCII `"ro."` prefix and `'='` byte.
     */
    internal class PropLineScanner {
        private val buffer = ByteArray(MAX_LINE_BYTES)
        private var bufferLen = 0
        private val result = LinkedHashMap<String, String>()

        val props: Map<String, String> get() = result

        fun hasDecisionProps(): Boolean {
            val sdk = result.containsKey("ro.build.version.sdk") ||
                result.containsKey("ro.system.build.version.sdk")
            if (!sdk) return false
            return result.containsKey("ro.product.cpu.abi") ||
                result.containsKey("ro.product.cpu.abilist")
        }

        fun accept(bytes: ByteArray, offset: Int, length: Int) {
            var cursor = offset
            val end = offset + length
            while (cursor < end) {
                var nl = cursor
                while (nl < end && bytes[nl] != NEWLINE_BYTE) {
                    nl++
                }
                val chunkLen = nl - cursor
                if (chunkLen > 0) {
                    appendChunk(bytes, cursor, chunkLen)
                }
                if (nl < end) {
                    processLine(buffer, bufferLen, complete = true)
                    bufferLen = 0
                    cursor = nl + 1
                } else {
                    cursor = end
                }
            }
        }

        fun flush() {
            if (bufferLen > 0) {
                processLine(buffer, bufferLen, complete = true)
                bufferLen = 0
            }
        }

        private fun appendChunk(src: ByteArray, srcOffset: Int, len: Int) {
            var pos = srcOffset
            var remaining = len
            while (remaining > 0) {
                val space = MAX_LINE_BYTES - bufferLen
                if (space == 0) {
                    processLine(buffer, bufferLen, complete = false)
                    val keep = minOf(bufferLen, RETAIN_BYTES)
                    System.arraycopy(buffer, bufferLen - keep, buffer, 0, keep)
                    bufferLen = keep
                    continue
                }
                val copy = minOf(space, remaining)
                System.arraycopy(src, pos, buffer, bufferLen, copy)
                bufferLen += copy
                pos += copy
                remaining -= copy
            }
        }

        private fun processLine(bytes: ByteArray, len: Int, complete: Boolean) {
            if (len < MIN_PROP_LINE_BYTES || !mayContainWantedProp(bytes, len)) return
            val text = String(bytes, 0, len, Charsets.UTF_8)
            for ((key, prefix) in WANTED_PROP_PREFIXES) {
                if (result.containsKey(key)) continue
                var searchFrom = 0
                while (searchFrom < text.length) {
                    val keyIndex = text.indexOf(prefix, searchFrom)
                    if (keyIndex < 0) break
                    val valueStart = keyIndex + prefix.length
                    val newline = text.indexOf('\n', valueStart)
                    if (newline < 0 && !complete) {
                        searchFrom = keyIndex + 1
                        continue
                    }
                    val valueEnd = if (newline < 0) text.length else newline
                    val value = text.substring(valueStart, valueEnd).trim()
                    if (value.isNotEmpty() && isValid(key, value)) {
                        result.putIfAbsent(key, value)
                        break
                    }
                    searchFrom = valueEnd + 1
                }
            }
        }

        /**
         * Fast byte-level prefilter: every wanted key starts with ASCII "ro."
         * and is followed later by '='. Rejects >99.9% of binary image chunks
         * without allocating a String.
         */
        private fun mayContainWantedProp(bytes: ByteArray, len: Int): Boolean {
            var hasPrefix = false
            var i = 0
            val limit = len - 3
            while (i <= limit) {
                if (bytes[i] == BYTE_R && bytes[i + 1] == BYTE_O && bytes[i + 2] == BYTE_DOT) {
                    hasPrefix = true
                    i += 3
                    break
                }
                i++
            }
            if (!hasPrefix) return false
            while (i < len) {
                if (bytes[i] == BYTE_EQ) return true
                i++
            }
            return false
        }

        private fun isValid(key: String, value: String): Boolean {
            if (value.isEmpty() || value.length > 512 || value.any { it.isISOControl() }) return false
            return when (key) {
                "ro.build.version.sdk", "ro.system.build.version.sdk" ->
                    value.toIntOrNull()?.let { it in 18..100 } ?: false

                "ro.build.version.release",
                "ro.system.build.version.release",
                "ro.build.version.release_or_codename",
                -> RELEASE_PATTERN.matches(value)

                "ro.treble.enabled" -> value == "true" || value == "false"
                "ro.product.cpu.abi" -> value in KNOWN_ABIS
                "ro.product.cpu.abilist" -> value.split(',').all { it.trim() in KNOWN_ABIS }
                "ro.vndk.version" -> value == "None" || VERSION_PATTERN.matches(value)
                "ro.vndk.lite" -> value == "true" || value == "false"
                "ro.build.type", "ro.system.build.type" -> value in BUILD_TYPES
                "ro.build.fingerprint", "ro.system.build.fingerprint" ->
                    value.contains(':') && value.contains('/')
                "ro.product.device", "ro.product.name" -> NAME_PATTERN.matches(value)
                "ro.build.version.security_patch" -> PATCH_PATTERN.matches(value)
                else -> true
            }
        }

        companion object {
            private const val MAX_LINE_BYTES = 16 * 1024
            private const val RETAIN_BYTES = 4 * 1024
            private const val MIN_PROP_LINE_BYTES = 12
            private const val NEWLINE_BYTE: Byte = 0x0A
            private const val BYTE_R: Byte = 'r'.code.toByte()
            private const val BYTE_O: Byte = 'o'.code.toByte()
            private const val BYTE_DOT: Byte = '.'.code.toByte()
            private const val BYTE_EQ: Byte = '='.code.toByte()
            private val RELEASE_PATTERN = Regex("""[A-Za-z0-9]+(\.[A-Za-z0-9]+)*""")
            private val VERSION_PATTERN = Regex("""[0-9]+(\.[0-9]+)*""")
            private val PATCH_PATTERN = Regex("""[0-9]{4}-[0-9]{2}-[0-9]{2}""")
            private val NAME_PATTERN = Regex("""[A-Za-z0-9._-]{1,64}""")
            private val BUILD_TYPES = setOf("user", "userdebug", "eng")
            private val KNOWN_ABIS = setOf(
                "armeabi",
                "armeabi-v7a",
                "arm64-v8a",
                "x86",
                "x86_64",
                "mips",
                "mips64",
                "riscv64",
            )
            private val WANTED_PROP_PREFIXES = listOf(
                "ro.build.version.sdk",
                "ro.system.build.version.sdk",
                "ro.build.version.release",
                "ro.system.build.version.release",
                "ro.build.version.release_or_codename",
                "ro.product.cpu.abi",
                "ro.product.cpu.abilist",
                "ro.vndk.version",
                "ro.vndk.lite",
                "ro.treble.enabled",
                "ro.build.fingerprint",
                "ro.system.build.fingerprint",
                "ro.build.type",
                "ro.system.build.type",
                "ro.product.device",
                "ro.product.name",
                "ro.build.version.security_patch",
            ).map { it to "$it=" }
        }
    }

    companion object {
        private const val BUFFER_BYTES = 64 * 1024
        private const val SIZE_MISMATCH_TOLERANCE = 1024L * 1024L
        private const val MAX_DECODED_BYTES = 64L * 1024L * 1024L * 1024L
        private const val IMAGE_SUFFIX_LENGTH = 4
        private const val MAX_STALLED_READS = 64
        private const val PROGRESS_STEPS = 100L
        private const val PROGRESS_MIN_STEP = 1024L * 1024L
        private const val SPARSE_MAGIC = 0xED26FF3A.toInt()
        private const val EXT4_MAGIC = 0xEF53
        private const val EROFS_MAGIC = 0xE0F5E1E2.toInt()
        private const val F2FS_MAGIC = 0xF2F52010.toInt()
        private const val SUPER_MAGIC = 0x616C4467

        internal fun le16(bytes: ByteArray, offset: Int): Int {
            if (offset < 0 || offset + 2 > bytes.size) return 0
            return (bytes[offset].toInt() and 0xFF) or ((bytes[offset + 1].toInt() and 0xFF) shl 8)
        }

        internal fun le32(bytes: ByteArray, offset: Int): Int {
            if (offset < 0 || offset + 4 > bytes.size) return 0
            return (bytes[offset].toInt() and 0xFF) or
                ((bytes[offset + 1].toInt() and 0xFF) shl 8) or
                ((bytes[offset + 2].toInt() and 0xFF) shl 16) or
                ((bytes[offset + 3].toInt() and 0xFF) shl 24)
        }
    }
}
