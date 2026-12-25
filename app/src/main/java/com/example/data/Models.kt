package com.example.data

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

const val CUBE_3X3_CODE = "3x3"
const val NEAR_PB_THRESHOLD_MILLIS = 3_000L

enum class PipCorner(val code: String, val label: String) {
    TOP_LEFT("top_left", "T-Trái"),
    TOP_RIGHT("top_right", "T-Phải"),
    BOTTOM_LEFT("bottom_left", "D-Trái"),
    BOTTOM_RIGHT("bottom_right", "D-Phải");

    companion object {
        fun fromCode(code: String): PipCorner =
            entries.firstOrNull { it.code == code } ?: TOP_LEFT
    }
}

enum class PipSizePreset(val code: String, val label: String, val scaleX: Float, val scaleY: Float) {
    SMALL("small", "Nhỏ", 0.38f, 0.26f),
    MEDIUM("medium", "Vừa", 0.50f, 0.34f),
    LARGE("large", "Lớn", 0.60f, 0.42f);

    companion object {
        fun fromCode(code: String): PipSizePreset =
            entries.firstOrNull { it.code == code } ?: MEDIUM
    }
}

data class PipLayoutConfig(
    val offsetX: Float = -0.46f,
    val offsetY: Float = 0.64f,
    val scaleX: Float = PipSizePreset.MEDIUM.scaleX,
    val scaleY: Float = PipSizePreset.MEDIUM.scaleY,
) {
    fun clamped(): PipLayoutConfig {
        val sx = scaleX.coerceIn(0.28f, 0.68f)
        val sy = scaleY.coerceIn(0.20f, 0.50f)
        val minX = -1f + 0.02f + sx
        val maxX = 1f - 0.02f - sx
        val minY = -1f + 0.02f + sy
        val maxY = 1f - 0.02f - sy
        return PipLayoutConfig(
            offsetX = offsetX.coerceIn(minX, maxX),
            offsetY = offsetY.coerceIn(minY, maxY),
            scaleX = sx,
            scaleY = sy,
        )
    }

    fun snappedToCorner(corner: PipCorner): PipLayoutConfig {
        val sx = scaleX.coerceIn(0.28f, 0.68f)
        val sy = scaleY.coerceIn(0.20f, 0.50f)
        val (ox, oy) = when (corner) {
            PipCorner.TOP_LEFT -> (-1f + 0.04f + sx) to (1f - 0.02f - sy)
            PipCorner.TOP_RIGHT -> (1f - 0.04f - sx) to (1f - 0.02f - sy)
            PipCorner.BOTTOM_LEFT -> (-1f + 0.04f + sx) to (-1f + 0.04f + sy)
            PipCorner.BOTTOM_RIGHT -> (1f - 0.04f - sx) to (-1f + 0.04f + sy)
        }
        return PipLayoutConfig(ox, oy, sx, sy).clamped()
    }

    fun resizedTo(preset: PipSizePreset): PipLayoutConfig {
        return copy(scaleX = preset.scaleX, scaleY = preset.scaleY).clamped()
    }

    /** Normalized screen box [left, top, width, height] in 0f..1f */
    fun toNormalizedRect(): FloatArray {
        val left = ((offsetX - scaleX) + 1f) / 2f
        val right = ((offsetX + scaleX) + 1f) / 2f
        val top = (1f - (offsetY + scaleY)) / 2f
        val bottom = (1f - (offsetY - scaleY)) / 2f
        return floatArrayOf(
            left.coerceIn(0f, 1f),
            top.coerceIn(0f, 1f),
            (right - left).coerceIn(0.1f, 1f),
            (bottom - top).coerceIn(0.1f, 1f),
        )
    }
}

enum class VideoSaveReason {
    NONE,
    PB,
    NEAR_PB,
}

fun evaluateVideoSaveReason(
    effectiveDurationMillis: Long?,
    previousBestMillis: Long?,
    thresholdMillis: Long = NEAR_PB_THRESHOLD_MILLIS,
): VideoSaveReason {
    if (effectiveDurationMillis == null || effectiveDurationMillis <= 0L) return VideoSaveReason.NONE
    if (previousBestMillis == null || effectiveDurationMillis < previousBestMillis) return VideoSaveReason.PB
    if (effectiveDurationMillis <= previousBestMillis + thresholdMillis) return VideoSaveReason.NEAR_PB
    return VideoSaveReason.NONE
}

enum class PenaltyType(val code: String) {
    NONE("NONE"),
    PLUS_TWO("PLUS_TWO"),
    DNF("DNF");

    companion object {
        fun fromCode(code: String): PenaltyType =
            entries.firstOrNull { it.code == code } ?: NONE
    }
}

enum class VideoStatus(val code: String) {
    NONE("NONE"),
    PROCESSING("PROCESSING"),
    SAVED("SAVED"),
    FAILED("FAILED");

    companion object {
        fun fromCode(code: String): VideoStatus =
            entries.firstOrNull { it.code == code } ?: NONE
    }
}

enum class VideoQualityOption(val code: String, val label: String) {
    HD_720P("720p", "720p HD"),
    FHD_1080P("1080p", "1080p Full HD");

    companion object {
        fun fromCode(code: String): VideoQualityOption =
            entries.firstOrNull { it.code == code } ?: HD_720P
    }
}

enum class CameraPreviewSize(val code: String, val label: String, val widthDp: Int, val heightDp: Int) {
    SMALL("small", "Nhỏ", 104, 138),
    MEDIUM("medium", "Vừa", 132, 176),
    LARGE("large", "Lớn", 168, 224);

    fun next(): CameraPreviewSize = when (this) {
        SMALL -> MEDIUM
        MEDIUM -> LARGE
        LARGE -> SMALL
    }

    companion object {
        fun fromCode(code: String): CameraPreviewSize =
            entries.firstOrNull { it.code == code } ?: MEDIUM
    }
}

@Entity(
    tableName = "solves",
    indices = [
        Index(value = ["cubeType", "timestampMillis"]),
        Index(value = ["isPersonalBest"]),
    ],
)
data class SolveRecord(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val cubeType: String = CUBE_3X3_CODE,
    val rawDurationMillis: Long,
    val rawDurationNanos: Long,
    val penalty: String = PenaltyType.NONE.code,
    val scramble: String,
    val timestampMillis: Long,
    val isPersonalBest: Boolean = false,
    val previousBestMillis: Long? = null,
    val videoPath: String? = null,
    val videoTitle: String? = null,
    val videoSizeBytes: Long = 0L,
    val videoDurationMillis: Long = 0L,
    val videoQuality: String? = null,
    val videoStatus: String = VideoStatus.NONE.code,
    val mediaStoreUri: String? = null,
    val solveStartOffsetMs: Long = 0L,
    val notes: String = "",
    val solveNumber: Int = 0,
) {
    val penaltyEnum: PenaltyType get() = PenaltyType.fromCode(penalty)
    val videoStatusEnum: VideoStatus get() = VideoStatus.fromCode(videoStatus)

    val effectiveDurationMillis: Long?
        get() = when (penaltyEnum) {
            PenaltyType.NONE -> rawDurationMillis
            PenaltyType.PLUS_TWO -> rawDurationMillis + 2_000L
            PenaltyType.DNF -> null
        }

    val effectiveDurationNanos: Long?
        get() = when (penaltyEnum) {
            PenaltyType.NONE -> rawDurationNanos
            PenaltyType.PLUS_TWO -> rawDurationNanos + 2_000_000_000L
            PenaltyType.DNF -> null
        }

    val hasSavedVideo: Boolean
        get() = !videoPath.isNullOrBlank() && videoStatusEnum == VideoStatus.SAVED

    val deltaFromPreviousBestMillis: Long?
        get() {
            val eff = effectiveDurationMillis ?: return null
            val prev = previousBestMillis ?: return null
            return eff - prev
        }

    val isNearPbVideo: Boolean
        get() {
            if (isPersonalBest) return false
            val delta = deltaFromPreviousBestMillis ?: return false
            return delta in 0L..NEAR_PB_THRESHOLD_MILLIS
        }
}
