package com.jstar.g1companion.download

import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.FileOutputStream

class SpokenLangIdModelTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun archive(vararg entries: Pair<String, ByteArray>): File {
        val f = tmp.newFile("a.tar.bz2")
        TarArchiveOutputStream(BZip2CompressorOutputStream(FileOutputStream(f))).use { tar ->
            for ((name, data) in entries) {
                val e = TarArchiveEntry(name).apply { size = data.size.toLong() }
                tar.putArchiveEntry(e); tar.write(data); tar.closeArchiveEntry()
            }
        }
        return f
    }

    @Test fun extractsOnlyInt8FilesAndDeletesArchive() {
        val a = archive(
            "m/tiny-encoder.int8.onnx" to ByteArray(10) { 1 },
            "m/tiny-decoder.int8.onnx" to ByteArray(20) { 2 },
            "m/tiny-encoder.onnx" to ByteArray(30) { 3 }
        )
        val dest = File(tmp.root, "out")
        assertTrue(SpokenLangIdModel.extractFromArchive(a, dest))
        assertEquals(setOf("tiny-encoder.int8.onnx", "tiny-decoder.int8.onnx"), dest.list()!!.toSet())
        assertFalse(a.exists())
    }

    @Test fun failsWhenAFileIsMissing() {
        val a = archive("m/tiny-encoder.int8.onnx" to ByteArray(10) { 1 })
        val dest = File(tmp.root, "out")
        assertFalse(SpokenLangIdModel.extractFromArchive(a, dest))
        assertFalse(dest.exists())
        assertFalse(File(tmp.root, "out.tmp").exists())
    }
}
