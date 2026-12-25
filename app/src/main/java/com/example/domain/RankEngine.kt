package com.example.domain

import com.example.data.SolveRecord

enum class RankTier(
    val displayName: String,
    val shortName: String,
    /** Upper time bound (exclusive? inclusive threshold for entering this tier from slower tier) in ms */
    val minTimeMillis: Long,
    /** Faster bound that promotes to the next tier in ms (0 for Challenger) */
    val maxFastMillis: Long,
    val colorHex: Long,
    val secondaryHex: Long,
    val hasDivisions: Boolean,
) {
    BRONZE(
        displayName = "Đồng",
        shortName = "Đồng",
        minTimeMillis = 120_000L,
        maxFastMillis = 60_000L,
        colorHex = 0xFFCD7F32,
        secondaryHex = 0xFF8B4513,
        hasDivisions = true,
    ),
    SILVER(
        displayName = "Bạc",
        shortName = "Bạc",
        minTimeMillis = 60_000L,
        maxFastMillis = 45_000L,
        colorHex = 0xFFC8D2E0,
        secondaryHex = 0xFF64748B,
        hasDivisions = true,
    ),
    GOLD(
        displayName = "Vàng",
        shortName = "Vàng",
        minTimeMillis = 45_000L,
        maxFastMillis = 32_000L,
        colorHex = 0xFFFFC107,
        secondaryHex = 0xFFD97706,
        hasDivisions = true,
    ),
    PLATINUM(
        displayName = "Bạch Kim",
        shortName = "B.Kim",
        minTimeMillis = 32_000L,
        maxFastMillis = 24_000L,
        colorHex = 0xFF22D3EE,
        secondaryHex = 0xFF0284C7,
        hasDivisions = true,
    ),
    DIAMOND(
        displayName = "Kim Cương",
        shortName = "K.Cương",
        minTimeMillis = 24_000L,
        maxFastMillis = 18_000L,
        colorHex = 0xFF818CF8,
        secondaryHex = 0xFF4F46E5,
        hasDivisions = true,
    ),
    MASTER(
        displayName = "Cao Thủ",
        shortName = "C.Thủ",
        minTimeMillis = 18_000L,
        maxFastMillis = 13_000L,
        colorHex = 0xFFE879F9,
        secondaryHex = 0xFF9333EA,
        hasDivisions = false,
    ),
    CHALLENGER(
        displayName = "Thách Đấu",
        shortName = "T.Đấu",
        minTimeMillis = 13_000L,
        maxFastMillis = 5_000L,
        colorHex = 0xFFFF4D6A,
        secondaryHex = 0xFFFFD166,
        hasDivisions = false,
    );

    fun nextTier(): RankTier? = entries.getOrNull(ordinal + 1)
}

data class RankProgress(
    val tier: RankTier,
    /** Division label: "III", "II", "I", or "" for Master/Challenger */
    val division: String,
    /** 0..100 RR (XP points within current tier; >100 allowed for Challenger apex score) */
    val rrPoints: Int,
    /** Continuous total rating points across all tiers (used for exact +/- delta) */
    val totalRatingPoints: Int,
    /** Progress fraction inside current tier for progress bar (0f..1f) */
    val tierProgress: Float,
    /** Effective rating time used to determine rank (ms), null when no valid solves */
    val ratingTimeMillis: Long?,
    /** Whether rating used Ao5+PB blend or single PB */
    val usesAo5: Boolean,
    val nextTier: RankTier?,
    /** Target time in ms needed to reach nextTier (null if already Challenger) */
    val nextTierTargetMillis: Long?,
    val isUnranked: Boolean,
) {
    val fullLabel: String
        get() = when {
            isUnranked -> "Chưa xếp hạng"
            division.isNotBlank() -> "${tier.displayName} $division"
            else -> tier.displayName
        }

    val rrLabel: String
        get() = when {
            isUnranked -> "Giải 1 lượt để mở Rank"
            tier == RankTier.CHALLENGER -> "$rrPoints LP"
            else -> "$rrPoints/100 RR"
        }
}

data class RankChangeEvent(
    val timestampMillis: Long,
    val deltaPoints: Int,
    val promotedFrom: RankTier?,
    val demotedFrom: RankTier?,
    val newTier: RankTier,
    val newLabel: String,
)

/**
 * Deterministic Valorant/AoV-style Rank Engine powered by real 3x3 Ao5 & PB.
 *
 * Uses Current Ao5 (70%) + Best PB (30%) once at least 5 valid solves exist
 * in the recent window, or Best PB while still climbing through initial solves.
 * Never fakes progress: editing or deleting solves updates Rank immediately.
 */
object RankEngine {

    fun computeRank(stats: Rubik3x3Stats): RankProgress {
        val pb = stats.bestMillis
        val ao5 = if (!stats.currentAo5IsDnf) stats.currentAo5Millis else null
        val usesAo5 = ao5 != null && pb != null
        val ratingMs = when {
            usesAo5 -> ((ao5!! * 7L) + (pb!! * 3L)) / 10L
            pb != null -> pb
            else -> null
        }
        return computeFromRatingMillis(ratingMs, usesAo5)
    }

    fun computeRankFromSolves(solves: List<SolveRecord>): RankProgress {
        return computeRank(StatsEngine.computeStats(solves))
    }

    fun computeFromRatingMillis(ratingMs: Long?, usesAo5: Boolean = true): RankProgress {
        if (ratingMs == null || ratingMs <= 0L) {
            return RankProgress(
                tier = RankTier.BRONZE,
                division = "",
                rrPoints = 0,
                totalRatingPoints = 0,
                tierProgress = 0f,
                ratingTimeMillis = null,
                usesAo5 = false,
                nextTier = RankTier.SILVER,
                nextTierTargetMillis = RankTier.BRONZE.maxFastMillis,
                isUnranked = true,
            )
        }

        val tier = when {
            ratingMs < RankTier.MASTER.maxFastMillis -> RankTier.CHALLENGER
            ratingMs < RankTier.DIAMOND.maxFastMillis -> RankTier.MASTER
            ratingMs < RankTier.PLATINUM.maxFastMillis -> RankTier.DIAMOND
            ratingMs < RankTier.GOLD.maxFastMillis -> RankTier.PLATINUM
            ratingMs < RankTier.SILVER.maxFastMillis -> RankTier.GOLD
            ratingMs < RankTier.BRONZE.maxFastMillis -> RankTier.SILVER
            else -> RankTier.BRONZE
        }

        val span = (tier.minTimeMillis - tier.maxFastMillis).coerceAtLeast(1L).toFloat()
        val rawFraction = ((tier.minTimeMillis - ratingMs).toFloat() / span).coerceAtLeast(0f)

        val rrPoints = if (tier == RankTier.CHALLENGER) {
            // Bonus apex LP for every 50ms faster than 13.000s
            ((tier.minTimeMillis - ratingMs).coerceAtLeast(0L) / 50L).toInt()
        } else {
            (rawFraction * 100f).toInt().coerceIn(0, 99)
        }

        val barFraction = if (tier == RankTier.CHALLENGER) {
            (rawFraction).coerceIn(0f, 1f)
        } else {
            rawFraction.coerceIn(0f, 1f)
        }

        val division = if (tier.hasDivisions) {
            when {
                rrPoints >= 67 -> "I"
                rrPoints >= 34 -> "II"
                else -> "III"
            }
        } else {
            ""
        }

        val totalPoints = (tier.ordinal * 100) + rrPoints
        val next = tier.nextTier()

        return RankProgress(
            tier = tier,
            division = division,
            rrPoints = rrPoints,
            totalRatingPoints = totalPoints,
            tierProgress = barFraction,
            ratingTimeMillis = ratingMs,
            usesAo5 = usesAo5,
            nextTier = next,
            nextTierTargetMillis = next?.minTimeMillis,
            isUnranked = false,
        )
    }

    fun diff(previous: RankProgress, current: RankProgress, nowMillis: Long): RankChangeEvent? {
        if (current.isUnranked) return null
        val delta = current.totalRatingPoints - previous.totalRatingPoints
        val promoted = if (!previous.isUnranked && current.tier.ordinal > previous.tier.ordinal) previous.tier else null
        val demoted = if (!previous.isUnranked && current.tier.ordinal < previous.tier.ordinal) previous.tier else null
        if (previous.isUnranked) {
            return RankChangeEvent(
                timestampMillis = nowMillis,
                deltaPoints = current.totalRatingPoints.coerceAtLeast(10),
                promotedFrom = null,
                demotedFrom = null,
                newTier = current.tier,
                newLabel = "Mở Rank: ${current.fullLabel}",
            )
        }
        return RankChangeEvent(
            timestampMillis = nowMillis,
            deltaPoints = delta,
            promotedFrom = promoted,
            demotedFrom = demoted,
            newTier = current.tier,
            newLabel = when {
                promoted != null -> "THĂNG HẠNG → ${current.fullLabel}!"
                demoted != null -> "Tụt hạng → ${current.fullLabel}"
                else -> current.fullLabel
            },
        )
    }
}
