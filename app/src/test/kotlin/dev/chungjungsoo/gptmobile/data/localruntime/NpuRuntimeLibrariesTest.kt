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
        assertTrue(helper.isAvailable("Google Tensor G6"))
        assertTrue(helper.isAvailable("Tensor-G6"))
        assertTrue(helper.isAvailable("Tensor G6 (malibu)"))
        assertFalse(helper.isAvailable("Tensor G4"))
        assertFalse(helper.isAvailable("Tensor G7"))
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

    @Test
    fun `retired dispatch cleanup preserves unknown files and never follows links`() {
        val root = tmp.newFolder("npu-dispatch")
        val native = tmp.newFolder("lib")
        val outside = tmp.newFolder("models")
        val model = File(outside, "saved.litertlm").apply { writeText("model") }
        val externalDispatch = File(outside, "libLiteRtDispatch_Qualcomm.so").apply { writeText("keep") }
        val qualcomm = File(root, "sm8750").apply { mkdir() }
        val mediatek = File(root, "mt6991").apply { mkdir() }
        val symlinkDirectory = File(root, "sm8650").toPath()
        Files.createSymbolicLink(symlinkDirectory, outside.toPath())
        Files.createSymbolicLink(File(qualcomm, "libLiteRtDispatch_Qualcomm.so").toPath(), model.toPath())
        File(qualcomm, "libQnnHtpV79Skel.so").writeText("obsolete")
        File(mediatek, "libLiteRtDispatch_MediaTek.so").writeText("obsolete")
        val unknownFile = File(mediatek, "some-data").apply { writeText("keep") }
        val unknownDir = File(root, "future").apply { mkdir() }

        NpuRuntimeLibraries(native, root).removeObsoleteDispatch("SM8750")

        assertFalse(qualcomm.exists())
        assertEquals(setOf("some-data"), mediatek.list()?.toSet())
        assertTrue(Files.isSymbolicLink(symlinkDirectory))
        assertTrue(unknownDir.isDirectory)
        assertEquals("model", model.readText())
        assertEquals("keep", externalDispatch.readText())
        assertEquals("keep", unknownFile.readText())
    }

    @Test
    fun `obsolete dispatch root is removed when empty and cleanup is idempotent`() {
        val native = tmp.newFolder("lib")
        val root = tmp.newFolder("npu-dispatch")
        val vendor = File(root, "mt6993").apply { mkdir() }
        File(vendor, "libLiteRtDispatch_MediaTek.so").writeText("obsolete")
        val helper = NpuRuntimeLibraries(native, root)

        repeat(2) { helper.removeObsoleteDispatch("MT6993") }

        assertFalse(root.exists())
    }

    @Test
    fun `retired dispatch cleanup skips Tensor devices and symlinked roots`() {
        val native = tmp.newFolder("lib")
        val outside = tmp.newFolder("outside")
        val root = tmp.newFolder("npu-dispatch")
        val vendor = File(root, "mt6993").apply { mkdir() }
        val artifact = File(vendor, "libLiteRtDispatch_MediaTek.so").apply { writeText("keep") }
        val externalVendor = File(outside, "mt6993").apply { mkdir() }
        val externalArtifact = File(externalVendor, "libLiteRtDispatch_MediaTek.so").apply { writeText("keep") }
        val symlink = File(tmp.root, "symlink")
        Files.createSymbolicLink(symlink.toPath(), outside.toPath())

        NpuRuntimeLibraries(native, root).removeObsoleteDispatch("Tensor G6")
        NpuRuntimeLibraries(native, symlink).removeObsoleteDispatch("MT6993")

        assertEquals("keep", artifact.readText())
        assertEquals("keep", externalArtifact.readText())
        assertTrue(Files.isSymbolicLink(symlink.toPath()))
    }

    private fun helper(): NpuRuntimeLibraries = NpuRuntimeLibraries(tmp.newFolder("lib"), tmp.newFolder("dispatch"))

    private fun writeElf(file: File) {
        val bytes = ByteArray(64)
        byteArrayOf(0x7F, 69, 76, 70, 2, 1).copyInto(bytes)
        bytes[18] = 0xb7.toByte()
        file.writeBytes(bytes)
    }
}
