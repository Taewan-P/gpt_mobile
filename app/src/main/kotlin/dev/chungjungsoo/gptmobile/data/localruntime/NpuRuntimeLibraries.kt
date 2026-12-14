package dev.chungjungsoo.gptmobile.data.localruntime

import android.content.Context
import java.io.File
import java.nio.file.Files

/** Exposes the Tensor dispatch library on supported devices. */
class NpuRuntimeLibraries(
    private val nativeLibraryDir: File,
    private val dispatchRoot: File
) {
    constructor(context: Context) : this(File(context.applicationInfo.nativeLibraryDir), File(context.noBackupFilesDir, "npu-dispatch"))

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

    companion object {
        const val PACKAGED_GOOGLE_TENSOR = "libnpu_dispatch_google_tensor.so"
        const val LOADER_GOOGLE_TENSOR = "libLiteRtDispatch_GoogleTensor.so"

        internal fun supportsSoc(soc: String): Boolean = resolve(soc) != null

        private fun resolve(soc: String): String? = when (val key = normalize(soc)) {
            "tensor g5", "tensor g6" -> key.replace(' ', '_')
            else -> null
        }

        internal fun normalize(value: String): String = value.trim().lowercase().replace('_', ' ').replace(Regex("\\s+"), " ")

        private fun isArm64Elf(file: File): Boolean {
            if (!file.isFile || file.length() < 64L) return false
            val header = ByteArray(20)
            file.inputStream().use { if (it.read(header) != header.size) return false }
            if (!header.copyOfRange(0, 4).contentEquals(byteArrayOf(0x7f, 69, 76, 70))) return false
            return header[4] == 2.toByte() && header[5] == 1.toByte() && header[18] == 0xb7.toByte() && header[19] == 0.toByte()
        }
    }
}
