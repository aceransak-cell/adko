package com.yourapp.gifmaker.engine.export

import com.yourapp.gifmaker.engine.opengl.ExportBudgetResult
import com.yourapp.gifmaker.engine.opengl.QifRenderSpec
import com.yourapp.gifmaker.engine.opengl.verifyGifBudget

data class GifCompressionProfile(
    val paletteColors: Int,
    val ditherStrength: Float,
    val delayCentiseconds: Int,
    val wingQuantizationLevels: Int = 256,
    val wingVerticalAxis: Boolean = false,
    val wingCoreHalfExtent: Float = 0.28f
) {
    init {
        require(paletteColors in 2..256)
        require(ditherStrength in 0f..1f)
        require(wingQuantizationLevels in 2..256)
        require(wingCoreHalfExtent in 0f..0.5f)
        require(delayCentiseconds == 10) { "QIF timing is fixed at 10 centiseconds per frame." }
    }
}

interface GifEncoderBackend {
    fun encode(
        framesRgba: List<ByteArray>,
        width: Int,
        height: Int,
        profile: GifCompressionProfile
    ): ByteArray

    fun encodeSequence(
        frameCount: Int,
        frameProvider: (Int) -> ByteArray,
        width: Int,
        height: Int,
        profile: GifCompressionProfile
    ): ByteArray = encode(
        List(frameCount, frameProvider),
        width,
        height,
        profile
    )
}

/** Adapter over the project's real palette quantizer and GIF LZW encoder. */
class AndroidGifEncoderBackend(
    private val encoder: GifEncoderEngine = GifEncoderEngine()
) : GifEncoderBackend {
    override fun encode(
        framesRgba: List<ByteArray>,
        width: Int,
        height: Int,
        profile: GifCompressionProfile
    ): ByteArray {
        require(width == QifRenderSpec.DEFAULT.sizePx && height == QifRenderSpec.DEFAULT.sizePx)
        require(framesRgba.size == QifRenderSpec.DEFAULT.totalFrames)
        val expectedBytes = width * height * 4
        require(framesRgba.all { it.size == expectedBytes }) {
            "Every RGBA frame must be 320x320x4."
        }

        val ditherMode = if (profile.ditherStrength <= 0f) {
            GifEncoderEngine.DitherMode.NONE
        } else {
            GifEncoderEngine.DitherMode.ORDERED_LIGHT
        }
        return encoder.encodeRgbaFramesToBytes(
            framesRgba,
            optionsFor(width, height, profile, ditherMode)
        )
    }

    override fun encodeSequence(
        frameCount: Int,
        frameProvider: (Int) -> ByteArray,
        width: Int,
        height: Int,
        profile: GifCompressionProfile
    ): ByteArray {
        require(width == QifRenderSpec.DEFAULT.sizePx && height == QifRenderSpec.DEFAULT.sizePx)
        require(frameCount == QifRenderSpec.DEFAULT.totalFrames)
        val ditherMode = if (profile.ditherStrength <= 0f) {
            GifEncoderEngine.DitherMode.NONE
        } else {
            GifEncoderEngine.DitherMode.ORDERED_LIGHT
        }
        return encoder.encodeRgbaFrameSequenceToBytes(
            frameCount,
            frameProvider,
            optionsFor(width, height, profile, ditherMode)
        )
    }

    private fun optionsFor(
        width: Int,
        height: Int,
        profile: GifCompressionProfile,
        ditherMode: GifEncoderEngine.DitherMode
    ) = GifEncoderEngine.EncodeOptions(
        width = width,
        height = height,
        fps = 10,
        ditherMode = ditherMode,
        useGlobal256Palette = true,
        paletteColorCount = profile.paletteColors,
        ditherStrength = profile.ditherStrength,
        wingQuantizationLevels = profile.wingQuantizationLevels,
        wingVerticalAxis = profile.wingVerticalAxis,
        wingCoreHalfExtent = profile.wingCoreHalfExtent
    )
}

data class SmartGifExportResult(
    val bytes: ByteArray,
    val budget: ExportBudgetResult,
    val selectedProfile: GifCompressionProfile,
    val attempts: Int
) {
    val success: Boolean get() = budget is ExportBudgetResult.WithinBudget
}

class SmartGifExporter(
    private val spec: QifRenderSpec = QifRenderSpec.DEFAULT,
    private val backend: GifEncoderBackend = AndroidGifEncoderBackend()
) {
    private val profiles = listOf(
        GifCompressionProfile(256, 0.65f, 10, 256),
        GifCompressionProfile(256, 0.45f, 10, 128),
        GifCompressionProfile(256, 0.30f, 10, 64),
        GifCompressionProfile(256, 0.15f, 10, 32),
        GifCompressionProfile(256, 0.05f, 10, 16),
        GifCompressionProfile(256, 0f, 10, 8)
    )

    /**
     * Bounded-heap export path. The provider should return one frame on demand
     * from a seekable backing store; no frame list is materialized by this class.
     */
    fun exportWithinBudget(
        frameCount: Int,
        frameProvider: (Int) -> ByteArray,
        wingVerticalAxis: Boolean = false,
        wingCoreHalfExtent: Float = 0.28f
    ): SmartGifExportResult {
        require(frameCount == spec.totalFrames) {
            "Exactly ${spec.totalFrames} frames are required; got $frameCount."
        }
        var lastBytes = ByteArray(0)
        var lastProfile = profiles.first()
        profiles.forEachIndexed { index, profile ->
            val activeProfile = profile.copy(
                wingVerticalAxis = wingVerticalAxis,
                wingCoreHalfExtent = wingCoreHalfExtent
            )
            val encoded = backend.encodeSequence(
                frameCount, frameProvider, spec.sizePx, spec.sizePx, activeProfile
            )
            lastBytes = encoded
            lastProfile = activeProfile
            val budget = verifyGifBudget(encoded, spec)
            if (budget is ExportBudgetResult.WithinBudget) {
                return SmartGifExportResult(encoded, budget, activeProfile, index + 1)
            }
        }
        return SmartGifExportResult(
            bytes = lastBytes,
            budget = verifyGifBudget(lastBytes, spec),
            selectedProfile = lastProfile,
            attempts = profiles.size
        )
    }

    fun exportWithinBudget(
        framesRgba: List<ByteArray>,
        wingVerticalAxis: Boolean = false,
        wingCoreHalfExtent: Float = 0.28f
    ): SmartGifExportResult {
        require(framesRgba.size == spec.totalFrames) {
            "Exactly ${spec.totalFrames} frames are required; got ${framesRgba.size}."
        }
        val expected = spec.frameByteCountRgba
        require(framesRgba.all { it.size == expected }) { "One or more frames have an invalid RGBA size." }

        var lastBytes = ByteArray(0)
        var lastProfile = profiles.first()
        profiles.forEachIndexed { index, profile ->
            val activeProfile = profile.copy(
                wingVerticalAxis = wingVerticalAxis,
                wingCoreHalfExtent = wingCoreHalfExtent
            )
            val encoded = backend.encode(framesRgba, spec.sizePx, spec.sizePx, activeProfile)
            lastBytes = encoded
            lastProfile = activeProfile
            val budget = verifyGifBudget(encoded, spec)
            if (budget is ExportBudgetResult.WithinBudget) {
                return SmartGifExportResult(encoded, budget, activeProfile, index + 1)
            }
        }

        return SmartGifExportResult(
            bytes = lastBytes,
            budget = verifyGifBudget(lastBytes, spec),
            selectedProfile = lastProfile,
            attempts = profiles.size
        )
    }
}
