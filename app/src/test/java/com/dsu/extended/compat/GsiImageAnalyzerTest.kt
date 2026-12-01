package com.dsu.extended.compat

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.util.concurrent.CancellationException
import java.util.zip.GZIPOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.tukaani.xz.LZMA2Options
import org.tukaani.xz.XZOutputStream

class GsiImageAnalyzerTest {

    private val analyzer = GsiImageAnalyzer()

    @Test
    fun analyzesRawGsiWithBuildPropsAndErofsMagic() {
        val raw = ByteArray(16 * 1024)
        // EROFS magic at offset 1024 (0xE0F5E1E2 little-endian)
        raw[1024] = 0xE2.toByte()
        raw[1025] = 0xE1.toByte()
        raw[1026] = 0xF5.toByte()
        raw[1027] = 0xE0.toByte()
        val props = "\nro.build.version.sdk=35\r\nro.product.cpu.abi=arm64-v8a\nro.vndk.version=35\n"
            .toByteArray(Charsets.UTF_8)
        props.copyInto(raw, destinationOffset = 9000)

        val facts = analyzer.analyze(memoryInput(raw, "system.img"))

        assertEquals(ImageContainer.RAW, facts.container)
        assertEquals(ImageFileSystem.EROFS, facts.fileSystem)
        assertEquals(35, facts.sdk)
        assertEquals("arm64-v8a", facts.abi)
        assertEquals("35", facts.vndkVersion)
        assertFalse(facts.hasGpt)
        assertFalse(facts.hasSuper)
        assertFalse(facts.hasBootMagic)
    }

    @Test
    fun analyzesGzipCompressedImage() {
        val payload = ByteArray(12 * 1024)
        val props = "ro.system.build.version.sdk=34\nro.product.cpu.abi=armeabi-v7a\n"
            .toByteArray(Charsets.UTF_8)
        props.copyInto(payload, destinationOffset = 4096)
        val compressed = ByteArrayOutputStream().apply {
            GZIPOutputStream(this).use { it.write(payload) }
        }.toByteArray()

        val facts = analyzer.analyze(memoryInput(compressed, "gsi.img.gz"))

        assertEquals(ImageContainer.GZIP, facts.container)
        assertEquals(34, facts.sdk)
        assertEquals("armeabi-v7a", facts.abi)
    }

    @Test
    fun analyzesXzCompressedImage() {
        val payload = ByteArray(12 * 1024)
        val props = "ro.build.version.sdk=36\nro.product.cpu.abi=arm64-v8a\n"
            .toByteArray(Charsets.UTF_8)
        props.copyInto(payload, destinationOffset = 2048)
        val compressed = ByteArrayOutputStream().apply {
            XZOutputStream(this, LZMA2Options(1)).use { it.write(payload) }
        }.toByteArray()

        val facts = analyzer.analyze(memoryInput(compressed, "gsi.img.xz"))

        assertEquals(ImageContainer.XZ, facts.container)
        assertEquals(36, facts.sdk)
        assertEquals("arm64-v8a", facts.abi)
    }

    @Test
    fun analyzesZipPackageWithSystemImage() {
        val systemBytes = ByteArray(10 * 1024)
        val props = "ro.build.version.sdk=35\nro.product.cpu.abi=arm64-v8a\n"
            .toByteArray(Charsets.UTF_8)
        props.copyInto(systemBytes, destinationOffset = 2048)

        val zipBytes = ByteArrayOutputStream().apply {
            ZipOutputStream(this).use { zip ->
                zip.putNextEntry(ZipEntry("product.img"))
                zip.write(ByteArray(512))
                zip.closeEntry()
                zip.putNextEntry(ZipEntry("system.img"))
                zip.write(systemBytes)
                zip.closeEntry()
            }
        }.toByteArray()

        val facts = analyzer.analyze(memoryInput(zipBytes, "dsu-package.zip"))

        assertEquals(ImageContainer.ZIP, facts.container)
        assertEquals(35, facts.sdk)
        assertEquals("arm64-v8a", facts.abi)
        assertTrue(facts.zipImages.contains("system.img"))
    }

    @Test
    fun detectsBootGptAndSuperHeaders() {
        val boot = ByteArray(4096)
        "ANDROID!".toByteArray(Charsets.US_ASCII).copyInto(boot, 0)
        assertTrue(analyzer.analyze(memoryInput(boot, "boot.img")).hasBootMagic)

        val gpt = ByteArray(4096)
        "EFI PART".toByteArray(Charsets.US_ASCII).copyInto(gpt, 512)
        assertTrue(analyzer.analyze(memoryInput(gpt, "disk.img")).hasGpt)

        val superImg = ByteArray(8192)
        // SUPER_MAGIC = 0x616C4467 at offset 4096
        superImg[4096] = 0x67
        superImg[4097] = 0x44
        superImg[4098] = 0x6C
        superImg[4099] = 0x61
        assertTrue(analyzer.analyze(memoryInput(superImg, "super.img")).hasSuper)
    }

    @Test(expected = CancellationException::class)
    fun throwsCancellationWhenCancelled() {
        val raw = ByteArray(4096)
        analyzer.analyze(memoryInput(raw, "system.img"), isCancelled = { true })
    }

    @Test
    fun propLineScannerHandlesSplitChunksAndEofWithoutNewline() {
        val scanner = GsiImageAnalyzer.PropLineScanner()
        val full = "garbage\u0000\u0001\nro.build.version.sdk=35\nro.product.cpu.abi=arm64-v8a"
            .toByteArray(Charsets.UTF_8)
        // Feed in tiny 7-byte chunks to exercise cross-boundary buffering
        var pos = 0
        while (pos < full.size) {
            val step = minOf(7, full.size - pos)
            scanner.accept(full, pos, step)
            pos += step
        }
        scanner.flush()

        assertTrue(scanner.hasDecisionProps())
        assertEquals("35", scanner.props["ro.build.version.sdk"])
        assertEquals("arm64-v8a", scanner.props["ro.product.cpu.abi"])
    }

    private fun memoryInput(bytes: ByteArray, name: String): GsiImageInput {
        val seekable = object : SeekableSource {
            override val size: Long = bytes.size.toLong()
            override fun readAt(offset: Long, destination: ByteArray, destinationOffset: Int, length: Int): Int {
                if (offset < 0L || offset >= bytes.size || length <= 0) return -1
                val count = minOf(length, bytes.size - offset.toInt())
                bytes.copyInto(destination, destinationOffset, offset.toInt(), offset.toInt() + count)
                return count
            }
            override fun openStream(): InputStream = ByteArrayInputStream(bytes)
            override fun close() = Unit
        }
        return GsiImageInput(
            displayName = name,
            storedSize = bytes.size.toLong(),
            declaredRawSize = bytes.size.toLong(),
            seekable = seekable,
            streamFactory = { ByteArrayInputStream(bytes) },
        )
    }
}
