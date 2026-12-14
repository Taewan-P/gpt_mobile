package dev.chungjungsoo.gptmobile.data.localruntime

import android.content.Context
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path

/** Exposes the Tensor dispatch library on supported devices. */
class NpuRuntimeLibraries(
    private val nativeLibraryDir: File,
    private val dispatchRoot: File
) {
    constructor(context: Context) : this(File(context.applicationInfo.nativeLibraryDir.orEmpty()), File(context.noBackupFilesDir, "npu-dispatch"))

    fun isAvailable(deviceSocModel: String): Boolean = runCatching {
        resolve(deviceSocModel) != null && isArm64Elf(File(nativeLibraryDir, PACKAGED_GOOGLE_TENSOR))
    }.getOrDefault(false)

    @Synchronized
    fun prepare(deviceSocModel: String): String {
        val vendor = resolve(deviceSocModel) ?: error("Unsupported NPU device")
        check(isAvailable(deviceSocModel)) { "NPU runtime libraries are missing" }
        val directory = File(dispatchRoot, vendor)
        check(directory.isDirectory || directory.mkdirs()) { "Unable to prepare NPU runtime" }
        directory.listFiles()?.filter { it.name != LOADER_GOOGLE_TENSOR }?.forEach { check(it.delete()) }
        val target = File(nativeLibraryDir, PACKAGED_GOOGLE_TENSOR).toPath()
        val link = File(directory, LOADER_GOOGLE_TENSOR).toPath()
        if (!Files.isSymbolicLink(link) || Files.readSymbolicLink(link) != target) {
            Files.deleteIfExists(link)
            Files.createSymbolicLink(link, target)
        }
        check(directory.listFiles().orEmpty().count { it.name.startsWith("libLiteRtDispatch") } == 1)
        return directory.absolutePath
    }

    /** Best-effort upgrade housekeeping in the app-owned dispatch cache, never model storage. */
    fun removeObsoleteDispatch(deviceSocModel: String) {
        if (supportsSoc(deviceSocModel)) return
        val root = dispatchRoot.toPath()
        if (!Files.isDirectory(root, NOFOLLOW_LINKS)) return
        for ((soc, version) in RETIRED_QUALCOMM_SOCS) {
            cleanDispatchDirectory(
                root.resolve(soc),
                listOf("libLiteRtDispatch_Qualcomm.so", "libQnnHtp.so", "libQnnSystem.so", "libQnnHtpPrepare.so") +
                    listOf("libQnnHtpV${version}Stub.so", "libQnnHtpV${version}Skel.so")
            )
        }
        for (soc in RETIRED_MEDIATEK_SOCS) {
            cleanDispatchDirectory(root.resolve(soc), listOf("libLiteRtDispatch_MediaTek.so"))
        }
        // Delete empty directories only. Preserve unexpected contents, including unknown files or directories.
        runCatching { Files.deleteIfExists(root) }
    }

    private fun cleanDispatchDirectory(directory: Path, oldFiles: List<String>) {
        if (!Files.isDirectory(directory, NOFOLLOW_LINKS)) return
        for (name in oldFiles) {
            val file = directory.resolve(name)
            if (Files.isRegularFile(file, NOFOLLOW_LINKS) || Files.isSymbolicLink(file)) {
                runCatching { Files.deleteIfExists(file) }
            }
        }
        runCatching { Files.deleteIfExists(directory) }
    }

    companion object {
        const val PACKAGED_GOOGLE_TENSOR = "libnpu_dispatch_google_tensor.so"
        const val LOADER_GOOGLE_TENSOR = "libLiteRtDispatch_GoogleTensor.so"
        private val RETIRED_QUALCOMM_SOCS = mapOf("sm8550" to 73, "sm8650" to 75, "sm8750" to 79, "sm8850" to 81)
        private val RETIRED_MEDIATEK_SOCS = listOf("mt6989", "mt6991", "mt6993")

        internal fun supportsSoc(soc: String): Boolean = resolve(soc) != null

        private fun resolve(soc: String): String? = when (DeviceSocResolver.canonicalTensorSocOrNull(soc)) {
            DeviceSocResolver.TENSOR_G5 -> "tensor_g5"
            DeviceSocResolver.TENSOR_G6 -> "tensor_g6"
            else -> null
        }

        internal fun normalize(value: String): String = DeviceSocResolver.normalizeRaw(value)

        private fun isArm64Elf(file: File): Boolean {
            if (!file.isFile || file.length() < 64L) return false
            val header = ByteArray(20)
            file.inputStream().use { if (it.read(header) != header.size) return false }
            if (!header.copyOfRange(0, 4).contentEquals(byteArrayOf(0x7f, 69, 76, 70))) return false
            return header[4] == 2.toByte() && header[5] == 1.toByte() && header[18] == 0xb7.toByte() && header[19] == 0.toByte()
        }
    }
}
