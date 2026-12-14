package dev.chungjungsoo.gptmobile.data.localruntime

import android.content.Context
import android.os.Build
import java.util.Locale

/**
 * Resolves the canonical device SoC identifier used for Tensor NPU dispatch gating and catalog
 * `socToModelFiles` matching.
 *
 * `Build.SOC_MODEL` is canonicalized first (handling vendor prefixes, separators, or board
 * suffixes such as `"Google Tensor G6"` or `"Tensor_G6"`). When `Build.SOC_MODEL` does not
 * directly identify a Tensor generation (for example on Android 17 / pre-release Pixel builds or
 * custom ROMs reporting `"UNKNOWN"` or a board codename), this falls back to the Pixel Experience
 * system-feature checks and `Build.MODEL` matching used by Google AI Edge Gallery.
 */
object DeviceSocResolver {
    const val TENSOR_G5 = "Tensor G5"
    const val TENSOR_G6 = "Tensor G6"

    internal const val FEATURE_PIXEL_EXPERIENCE = "com.google.android.feature.PIXEL_EXPERIENCE"
    internal const val FEATURE_PIXEL_2024_EXPERIENCE = "com.google.android.feature.PIXEL_2024_EXPERIENCE"
    internal const val FEATURE_PIXEL_2025_MIDYEAR_EXPERIENCE = "com.google.android.feature.PIXEL_2025_MIDYEAR_EXPERIENCE"
    internal const val FEATURE_PIXEL_2025_EXPERIENCE = "com.google.android.feature.PIXEL_2025_EXPERIENCE"
    internal const val FEATURE_PIXEL_2026_MIDYEAR_EXPERIENCE = "com.google.android.feature.PIXEL_2026_MIDYEAR_EXPERIENCE"
    internal const val FEATURE_PIXEL_2026_EXPERIENCE = "com.google.android.feature.PIXEL_2026_EXPERIENCE"
    internal const val FEATURE_PIXEL_2027_MIDYEAR_EXPERIENCE = "com.google.android.feature.PIXEL_2027_MIDYEAR_EXPERIENCE"
    internal const val FEATURE_PIXEL_2027_EXPERIENCE = "com.google.android.feature.PIXEL_2027_EXPERIENCE"

    private val ALL_PIXEL_EXPERIENCE_FEATURES = listOf(
        FEATURE_PIXEL_EXPERIENCE,
        FEATURE_PIXEL_2024_EXPERIENCE,
        FEATURE_PIXEL_2025_MIDYEAR_EXPERIENCE,
        FEATURE_PIXEL_2025_EXPERIENCE,
        FEATURE_PIXEL_2026_MIDYEAR_EXPERIENCE,
        FEATURE_PIXEL_2026_EXPERIENCE,
        FEATURE_PIXEL_2027_MIDYEAR_EXPERIENCE,
        FEATURE_PIXEL_2027_EXPERIENCE
    )

    private val TENSOR_GENERATION_REGEX = Regex("\\btensor\\s*g([0-9]+)\\b")
    private val PIXEL_MODEL_GENERATION_REGEX = Regex("\\bpixel\\s+(10|11)(a)?\\b")
    private val KNOWN_NON_TENSOR_SOC_REGEX = Regex(
        "\\b(" +
            "qualcomm|snapdragon|qcom|sm[0-9]+[a-z0-9]*|qcs[0-9]+[a-z0-9]*|sdm[0-9]+[a-z0-9]*|msm[0-9]+[a-z0-9]*|" +
            "samsung|exynos|s5e[0-9]+[a-z0-9]*|" +
            "mediatek|dimensity|helio|mt[0-9]+[a-z0-9]*|" +
            "kirin|hisilicon|unisoc|spreadtrum|tiger|sc[0-9]+[a-z0-9]*|" +
            "tegra|apple" +
            ")\\b"
    )
    private val TENSOR_AMBIGUOUS_CODENAME_REGEX = Regex("^(gs[56][0-9]*|google\\s+tensor|tensor)$")
    private val PIXEL_BOARD_SOC_MAP = mapOf(
        "laguna" to TENSOR_G5,
        "malibu" to TENSOR_G6
    )

    fun resolve(context: Context): String {
        val packageManager = context.packageManager
        return resolve(
            rawSocModel = Build.SOC_MODEL.orEmpty(),
            deviceModel = Build.MODEL.orEmpty(),
            hasSystemFeature = { feature -> packageManager?.hasSystemFeature(feature) == true }
        )
    }

    internal fun resolve(
        rawSocModel: String,
        deviceModel: String = "",
        hasSystemFeature: (String) -> Boolean = { false }
    ): String {
        val trimmed = rawSocModel.trim()
        val normalizedRaw = normalizeRaw(trimmed)
        if (isKnownNonTensorSoc(normalizedRaw)) {
            return trimmed
        }

        canonicalTensorSocOrNull(trimmed)?.let { return it }

        if (explicitOtherTensorGeneration(normalizedRaw) || !isAmbiguousOrTensorPlatformSoc(normalizedRaw)) {
            return trimmed
        }

        resolveFromPixelFeatures(hasSystemFeature)?.let { return it }

        if (!hasAnyPixelExperienceFeature(hasSystemFeature)) {
            PIXEL_BOARD_SOC_MAP[normalizedRaw]?.let { return it }
            resolveFromPixelModel(deviceModel)?.let { return it }
        }

        return trimmed
    }

    internal fun canonicalTensorSocOrNull(rawSocModel: String): String? {
        val match = TENSOR_GENERATION_REGEX.find(normalizeRaw(rawSocModel)) ?: return null
        return when (match.groupValues[1]) {
            "5" -> TENSOR_G5
            "6" -> TENSOR_G6
            else -> null
        }
    }

    private fun explicitOtherTensorGeneration(normalizedRaw: String): Boolean {
        val match = TENSOR_GENERATION_REGEX.find(normalizedRaw) ?: return false
        return match.groupValues[1] != "5" && match.groupValues[1] != "6"
    }

    private fun isKnownNonTensorSoc(normalizedRaw: String): Boolean =
        normalizedRaw.isNotEmpty() && KNOWN_NON_TENSOR_SOC_REGEX.containsMatchIn(normalizedRaw)

    private fun isAmbiguousOrTensorPlatformSoc(normalizedRaw: String): Boolean =
        normalizedRaw.isEmpty() ||
            normalizedRaw == "unknown" ||
            normalizedRaw in PIXEL_BOARD_SOC_MAP ||
            TENSOR_AMBIGUOUS_CODENAME_REGEX.matches(normalizedRaw)

    private fun hasAnyPixelExperienceFeature(hasSystemFeature: (String) -> Boolean): Boolean =
        ALL_PIXEL_EXPERIENCE_FEATURES.any(hasSystemFeature)

    private fun resolveFromPixelFeatures(hasSystemFeature: (String) -> Boolean): String? {
        // Pixel 11 / 11 Pro / 11 Pro XL / 11 Pro Fold (2026) and Pixel 11a (2027 midyear) use Tensor G6;
        // exclude Pixel 12+ via PIXEL_2027_EXPERIENCE.
        val isPixel11 = hasSystemFeature(FEATURE_PIXEL_2026_EXPERIENCE) &&
            !hasSystemFeature(FEATURE_PIXEL_2027_MIDYEAR_EXPERIENCE) &&
            !hasSystemFeature(FEATURE_PIXEL_2027_EXPERIENCE)
        val isPixel11a = hasSystemFeature(FEATURE_PIXEL_2027_MIDYEAR_EXPERIENCE) &&
            !hasSystemFeature(FEATURE_PIXEL_2027_EXPERIENCE)
        if (isPixel11 || isPixel11a) return TENSOR_G6

        // Pixel 10 / 10 Pro / 10 Pro XL / 10 Pro Fold (2025) use Tensor G5;
        // exclude Pixel 10a (Tensor G4, 2026 midyear) and Pixel 11+ (2026).
        val isPixel10Series = hasSystemFeature(FEATURE_PIXEL_2025_EXPERIENCE) &&
            !hasSystemFeature(FEATURE_PIXEL_2026_MIDYEAR_EXPERIENCE) &&
            !hasSystemFeature(FEATURE_PIXEL_2026_EXPERIENCE)
        if (isPixel10Series) return TENSOR_G5

        return null
    }

    private fun resolveFromPixelModel(deviceModel: String): String? {
        val match = PIXEL_MODEL_GENERATION_REGEX.find(normalizeRaw(deviceModel)) ?: return null
        val generation = match.groupValues[1]
        val isASeries = match.groupValues[2].isNotEmpty()
        return when {
            generation == "10" && !isASeries -> TENSOR_G5
            generation == "11" -> TENSOR_G6
            else -> null
        }
    }

    internal fun normalizeRaw(value: String): String = value
        .trim()
        .lowercase(Locale.ROOT)
        .replace('_', ' ')
        .replace('-', ' ')
        .replace(Regex("\\s+"), " ")
}
