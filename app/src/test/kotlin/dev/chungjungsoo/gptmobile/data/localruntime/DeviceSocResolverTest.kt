package dev.chungjungsoo.gptmobile.data.localruntime

import org.junit.Assert.assertEquals
import org.junit.Test

class DeviceSocResolverTest {

    @Test
    fun `canonicalizes direct Tensor G5 and G6 Build SOC_MODEL strings`() {
        for (raw in listOf("Tensor G5", "Google Tensor G5", "tensor_g5", "Tensor-G5", "TensorG5", "Tensor G5 (laguna)")) {
            assertEquals(raw, DeviceSocResolver.TENSOR_G5, DeviceSocResolver.resolve(raw))
        }
        for (raw in listOf("Tensor G6", "Google Tensor G6", "tensor_g6", "Tensor-G6", "TensorG6", "Tensor G6 (malibu)")) {
            assertEquals(raw, DeviceSocResolver.TENSOR_G6, DeviceSocResolver.resolve(raw))
        }
    }

    @Test
    fun `preserves unsupported Tensor generations even when Pixel features or models are present`() {
        val pixel11Features = setOf(
            DeviceSocResolver.FEATURE_PIXEL_EXPERIENCE,
            DeviceSocResolver.FEATURE_PIXEL_2026_EXPERIENCE
        )
        assertEquals(
            "Tensor G4",
            DeviceSocResolver.resolve(
                rawSocModel = "Tensor G4",
                deviceModel = "Pixel 11 Pro",
                hasSystemFeature = { it in pixel11Features }
            )
        )
        assertEquals(
            "Tensor G7",
            DeviceSocResolver.resolve(
                rawSocModel = "Tensor G7",
                deviceModel = "Pixel 12 Pro",
                hasSystemFeature = { it in pixel11Features }
            )
        )
    }

    @Test
    fun `resolves Pixel 10 and Pixel 11 series from Pixel Experience features when SOC_MODEL is generic`() {
        val pixel10Features = setOf(
            DeviceSocResolver.FEATURE_PIXEL_EXPERIENCE,
            DeviceSocResolver.FEATURE_PIXEL_2025_EXPERIENCE
        )
        assertEquals(
            DeviceSocResolver.TENSOR_G5,
            DeviceSocResolver.resolve(
                rawSocModel = "UNKNOWN",
                deviceModel = "blazer",
                hasSystemFeature = { it in pixel10Features }
            )
        )

        val pixel11Features = setOf(
            DeviceSocResolver.FEATURE_PIXEL_EXPERIENCE,
            DeviceSocResolver.FEATURE_PIXEL_2025_EXPERIENCE,
            DeviceSocResolver.FEATURE_PIXEL_2026_EXPERIENCE
        )
        assertEquals(
            DeviceSocResolver.TENSOR_G6,
            DeviceSocResolver.resolve(
                rawSocModel = "",
                deviceModel = "grizzly",
                hasSystemFeature = { it in pixel11Features }
            )
        )

        val pixel11aFeatures = setOf(
            DeviceSocResolver.FEATURE_PIXEL_EXPERIENCE,
            DeviceSocResolver.FEATURE_PIXEL_2026_EXPERIENCE,
            DeviceSocResolver.FEATURE_PIXEL_2027_MIDYEAR_EXPERIENCE
        )
        assertEquals(
            DeviceSocResolver.TENSOR_G6,
            DeviceSocResolver.resolve(
                rawSocModel = "UNKNOWN",
                deviceModel = "Pixel 11a",
                hasSystemFeature = { it in pixel11aFeatures }
            )
        )
    }

    @Test
    fun `excludes Pixel 9, Pixel 10a, and Pixel 12 feature sets from Tensor G5 and G6`() {
        val pixel9Features = setOf(
            DeviceSocResolver.FEATURE_PIXEL_EXPERIENCE,
            DeviceSocResolver.FEATURE_PIXEL_2024_EXPERIENCE
        )
        assertEquals(
            "UNKNOWN",
            DeviceSocResolver.resolve(
                rawSocModel = "UNKNOWN",
                deviceModel = "Pixel 9 Pro",
                hasSystemFeature = { it in pixel9Features }
            )
        )

        val pixel10aFeatures = setOf(
            DeviceSocResolver.FEATURE_PIXEL_EXPERIENCE,
            DeviceSocResolver.FEATURE_PIXEL_2025_EXPERIENCE,
            DeviceSocResolver.FEATURE_PIXEL_2026_MIDYEAR_EXPERIENCE
        )
        assertEquals(
            "UNKNOWN",
            DeviceSocResolver.resolve(
                rawSocModel = "UNKNOWN",
                deviceModel = "Pixel 10a",
                hasSystemFeature = { it in pixel10aFeatures }
            )
        )

        val pixel12Features = setOf(
            DeviceSocResolver.FEATURE_PIXEL_EXPERIENCE,
            DeviceSocResolver.FEATURE_PIXEL_2026_EXPERIENCE,
            DeviceSocResolver.FEATURE_PIXEL_2027_EXPERIENCE
        )
        assertEquals(
            "UNKNOWN",
            DeviceSocResolver.resolve(
                rawSocModel = "UNKNOWN",
                deviceModel = "Pixel 12",
                hasSystemFeature = { it in pixel12Features }
            )
        )
    }

    @Test
    fun `falls back to board codename or Build MODEL on custom ROMs without Pixel Experience features`() {
        assertEquals(
            DeviceSocResolver.TENSOR_G5,
            DeviceSocResolver.resolve(rawSocModel = "UNKNOWN", deviceModel = "Pixel 10 Pro")
        )
        assertEquals(
            DeviceSocResolver.TENSOR_G6,
            DeviceSocResolver.resolve(rawSocModel = "", deviceModel = "Pixel 11 Pro")
        )
        assertEquals(
            DeviceSocResolver.TENSOR_G6,
            DeviceSocResolver.resolve(rawSocModel = "", deviceModel = "Pixel 11a")
        )
        assertEquals(
            DeviceSocResolver.TENSOR_G5,
            DeviceSocResolver.resolve(rawSocModel = "laguna", deviceModel = "AOSP")
        )
        assertEquals(
            DeviceSocResolver.TENSOR_G6,
            DeviceSocResolver.resolve(rawSocModel = "malibu", deviceModel = "AOSP")
        )
        assertEquals(
            "",
            DeviceSocResolver.resolve(rawSocModel = "", deviceModel = "Pixel 10a")
        )
        assertEquals(
            "",
            DeviceSocResolver.resolve(rawSocModel = "", deviceModel = "Pixel 12")
        )
    }

    @Test
    fun `never reclassifies known non-Tensor SoCs even when model or features are spoofed`() {
        val spoofedFeatures = setOf(
            DeviceSocResolver.FEATURE_PIXEL_EXPERIENCE,
            DeviceSocResolver.FEATURE_PIXEL_2026_EXPERIENCE
        )
        for (soc in listOf("SM8750", "MT6991", "Exynos 2500", "Snapdragon 8 Elite")) {
            assertEquals(
                soc,
                DeviceSocResolver.resolve(
                    rawSocModel = soc,
                    deviceModel = "Pixel 11 Pro",
                    hasSystemFeature = { it in spoofedFeatures }
                )
            )
        }
    }
}
