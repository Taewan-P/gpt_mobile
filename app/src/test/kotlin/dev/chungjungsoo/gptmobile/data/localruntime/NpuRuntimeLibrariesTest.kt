package dev.chungjungsoo.gptmobile.data.localruntime

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class NpuRuntimeLibrariesTest {

    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun `isAvailable is false for unknown SoC`() {
        val helper = helper()
        assertFalse(helper.isAvailable(""))
        assertFalse(helper.isAvailable("SM9999"))
    }

    @Test
    fun `Qualcomm stays unsupported even with stale runtime libraries`() {
        val native = tmp.newFolder("lib")
        listOf(
            "libnpu_dispatch_qualcomm.so",
            "libQnnHtp.so",
            "libQnnSystem.so",
            "libQnnHtpPrepare.so",
            "libQnnHtpV75Skel.so",
            "libQnnHtpV75Stub.so"
        ).forEach { writeElf(File(native, it)) }
        val helper = NpuRuntimeLibraries(native, tmp.newFolder("dispatch"))
        listOf("SM8550", "SM8650", "SM8750", "SM8850").forEach { assertFalse(helper.isAvailable(it)) }
    }

    @Test
    fun `prepare exposes only Google Tensor dispatch`() {
        val native = tmp.newFolder("lib")
        writeElf(File(native, NpuRuntimeLibraries.PACKAGED_GOOGLE_TENSOR))
        writeElf(File(native, "libnpu_dispatch_mediatek.so"))
        val helper = NpuRuntimeLibraries(native, tmp.newFolder("dispatch"))
        val dir = File(helper.prepare("Tensor G5"))
        assertEquals(setOf(NpuRuntimeLibraries.LOADER_GOOGLE_TENSOR), dir.list()?.toSet())
        assertTrue(helper.isAvailable("tensor_g5"))
        assertTrue(helper.isAvailable("Tensor G6"))
        val link = File(dir, NpuRuntimeLibraries.LOADER_GOOGLE_TENSOR).toPath()
        assertEquals(File(native, NpuRuntimeLibraries.PACKAGED_GOOGLE_TENSOR).toPath(), Files.readSymbolicLink(link))
    }

    @Test
    fun `MediaTek stays unsupported even with a stale dispatch library`() {
        val native = tmp.newFolder("lib")
        writeElf(File(native, "libnpu_dispatch_mediatek.so"))
        val helper = NpuRuntimeLibraries(native, tmp.newFolder("dispatch"))
        listOf("MT6989", "MT6991", "MT6993").forEach { assertFalse(helper.isAvailable(it)) }
    }

    @Test(expected = IllegalStateException::class)
    fun `prepare fails when Tensor library is missing`() {
        helper().prepare("Tensor G6")
    }

    private fun helper(): NpuRuntimeLibraries = NpuRuntimeLibraries(tmp.newFolder("lib"), tmp.newFolder("dispatch"))

    private fun writeElf(file: File) {
        val bytes = ByteArray(64)
        byteArrayOf(0x7F, 69, 76, 70, 2, 1).copyInto(bytes)
        bytes[18] = 0xb7.toByte()
        file.writeBytes(bytes)
    }
}
