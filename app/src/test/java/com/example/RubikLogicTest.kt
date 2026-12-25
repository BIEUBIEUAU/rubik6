package com.example

import com.example.data.CUBE_3X3_CODE
import com.example.data.PenaltyType
import com.example.data.PipCorner
import com.example.data.PipLayoutConfig
import com.example.data.PipSizePreset
import com.example.data.SolveRecord
import com.example.data.VideoSaveReason
import com.example.data.evaluateVideoSaveReason
import com.example.domain.BadgeEngine
import com.example.domain.BadgeId
import com.example.domain.RankEngine
import com.example.domain.RankTier
import com.example.domain.ScrambleGenerator
import com.example.domain.StatsEngine
import com.example.domain.TimeFormatter
import com.example.domain.TimerEngine
import com.example.domain.TimerPhase
import com.example.domain.TimerTransition
import com.example.ui.RubikDestination
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class RubikLogicTest {

    @Test
    fun scrambleGenerator_producesValidNonRepeating3x3Scrambles() {
        val rng = Random(123)
        var prev: String? = null
        repeat(30) {
            val s = ScrambleGenerator.generate3x3(previousScramble = prev, random = rng)
            assertTrue("Expected valid 3x3 scramble: $s", ScrambleGenerator.isValid3x3(s))
            assertNotEquals("Scramble should not repeat previous", prev, s)
            prev = s
        }
    }

    @Test
    fun timerEngine_monotonicPrecisionAndHoldReadyFlow() {
        var fakeNanos = 1_000_000_000L
        val engine = TimerEngine(clockNanos = { fakeNanos })

        assertEquals(TimerPhase.IDLE, engine.phase)
        assertTrue(engine.onPressDown(inspectionEnabled = false) is TimerTransition.BeginHold)
        assertEquals(TimerPhase.HOLDING, engine.phase)

        // Release too early cancels hold
        assertTrue(engine.onRelease(inspectionEnabled = false) is TimerTransition.CancelHold)
        assertEquals(TimerPhase.IDLE, engine.phase)

        // Proper hold -> ready -> release -> run -> stop
        engine.onPressDown(inspectionEnabled = false)
        assertTrue(engine.markReady() is TimerTransition.BecameReady)
        assertTrue(engine.onRelease(inspectionEnabled = false) is TimerTransition.StartedSolve)
        assertEquals(TimerPhase.RUNNING, engine.phase)

        fakeNanos += 12_345_000_000L // +12.345s
        val stopped = engine.onPressDown(inspectionEnabled = false) as TimerTransition.StoppedSolve
        assertEquals(12_345L, stopped.durationMillis)
        assertEquals(PenaltyType.NONE, stopped.penalty)
        assertEquals(TimerPhase.STOPPED_LOCKED, engine.phase)

        // Anti-accidental-loss ignores press while locked
        assertTrue(engine.onPressDown(inspectionEnabled = false) is TimerTransition.None)
        assertTrue(engine.unlockAfterStop() is TimerTransition.Unlocked)
        assertEquals(TimerPhase.IDLE, engine.phase)
    }

    @Test
    fun timerEngine_inspection15SecondsPenalties() {
        var fakeNanos = 0L
        val engine = TimerEngine(clockNanos = { fakeNanos })

        // First tap releases to start inspection
        engine.onPressDown(inspectionEnabled = true)
        assertTrue(engine.onRelease(inspectionEnabled = true) is TimerTransition.StartInspection)
        assertEquals(TimerPhase.INSPECTION, engine.phase)

        // 8s warning fires once
        fakeNanos = 8_500_000_000L
        assertEquals(8, engine.pollInspectionWarning())
        assertNull(engine.pollInspectionWarning())

        // 12s warning fires once
        fakeNanos = 12_200_000_000L
        assertEquals(12, engine.pollInspectionWarning())

        // Past 15s -> +2 penalty carried into solve
        fakeNanos = 15_600_000_000L
        engine.onPressDown(inspectionEnabled = true)
        engine.markReady()
        val start = engine.onRelease(inspectionEnabled = true) as TimerTransition.StartedSolve
        assertEquals(PenaltyType.PLUS_TWO, start.inspectionPenalty)

        // Past 17s -> DNF check
        assertEquals(PenaltyType.DNF, engine.computeInspectionPenalty(17_000L))
    }

    @Test
    fun statsEngine_ao5Ao12PenaltiesAndStreak() {
        val solves = listOf(
            solve(1, 10_000L),
            solve(2, 12_000L),
            solve(3, 14_000L),
            solve(4, 16_000L),
            solve(5, 25_000L),
        )
        val ao5 = StatsEngine.computeTrimmedAverage(solves, 5)
        assertEquals(14_000L, ao5?.valueMillis)
        assertFalse(ao5?.isDnf == true)

        val oneDnf = solves.dropLast(1) + solve(6, 9_000L, PenaltyType.DNF)
        assertEquals(14_000L, StatsEngine.computeTrimmedAverage(oneDnf, 5)?.valueMillis)

        val twoDnf = solves.dropLast(2) + solve(7, 9_000L, PenaltyType.DNF) + solve(8, 11_000L, PenaltyType.DNF)
        assertTrue(StatsEngine.computeTrimmedAverage(twoDnf, 5)?.isDnf == true)

        val twelve = (1..12).map { i -> solve(i.toLong(), i * 1_000L) }
        assertEquals(6_500L, StatsEngine.computeTrimmedAverage(twelve, 12)?.valueMillis)

        assertEquals(12_500L, TimeFormatter.parseSecondsToMillis("12.5"))
        assertEquals(62_345L, TimeFormatter.parseSecondsToMillis("1:02.345"))
    }

    @Test
    fun badgeEngine_unlocksBasedOnRealStats() {
        val solves = (1..10).mapIndexed { idx, i ->
            solve(i.toLong(), (30_000L - idx * 1_800L), dayOffset = -(idx % 7))
        }
        val stats = StatsEngine.computeStats(solves, nowMillis = solves.first().timestampMillis)
        val badges = BadgeEngine.evaluateAll(stats).associateBy { it.id }

        assertTrue(badges[BadgeId.FIRST_SOLVE]!!.unlocked)
        assertTrue(badges[BadgeId.SOLVES_10]!!.unlocked)
        assertTrue(badges[BadgeId.SUB_30]!!.unlocked)
        assertTrue(badges[BadgeId.SUB_20]!!.unlocked)
        assertTrue(badges[BadgeId.SUB_15]!!.unlocked)
        assertFalse(badges[BadgeId.SOLVES_100]!!.unlocked)
        assertFalse(badges[BadgeId.SOLVES_500]!!.unlocked)
    }

    @Test
    fun videoSavePolicy_savesPbAndWithinThreeSeconds() {
        // First valid solve -> PB
        assertEquals(VideoSaveReason.PB, evaluateVideoSaveReason(30_000L, null))
        // Strictly beats PB -> PB
        assertEquals(VideoSaveReason.PB, evaluateVideoSaveReason(29_500L, 30_000L))
        // Equal to PB -> NEAR_PB (still saved)
        assertEquals(VideoSaveReason.NEAR_PB, evaluateVideoSaveReason(30_000L, 30_000L))
        // Exactly +3.000s from 30s PB -> NEAR_PB (still saved!)
        assertEquals(VideoSaveReason.NEAR_PB, evaluateVideoSaveReason(33_000L, 30_000L))
        // +3.001s -> NONE (not saved)
        assertEquals(VideoSaveReason.NONE, evaluateVideoSaveReason(33_001L, 30_000L))
        // DNF -> NONE (not saved)
        assertEquals(VideoSaveReason.NONE, evaluateVideoSaveReason(null, 30_000L))

        val nearSolve = solve(99, 33_000L).copy(previousBestMillis = 30_000L, isPersonalBest = false)
        assertTrue(nearSolve.isNearPbVideo)
        assertEquals(3_000L, nearSolve.deltaFromPreviousBestMillis)

        val tooSlowSolve = solve(100, 33_001L).copy(previousBestMillis = 30_000L, isPersonalBest = false)
        assertFalse(tooSlowSolve.isNearPbVideo)
    }

    @Test
    fun rubikDestination_entriesAreAllNonNullAndUnique() {
        val entries = RubikDestination.entries
        assertEquals(5, entries.size)
        assertEquals(5, entries.map { it.route }.toSet().size)
    }

    @Test
    fun rankEngine_mapsAllSevenTiersAndComputesDelta() {
        val unranked = RankEngine.computeFromRatingMillis(null)
        assertTrue(unranked.isUnranked)
        assertEquals("Chưa xếp hạng", unranked.fullLabel)

        val bronze = RankEngine.computeFromRatingMillis(65_000L)
        val silver = RankEngine.computeFromRatingMillis(50_000L)
        val gold = RankEngine.computeFromRatingMillis(38_000L)
        val platinum = RankEngine.computeFromRatingMillis(28_000L)
        val diamond = RankEngine.computeFromRatingMillis(20_000L)
        val master = RankEngine.computeFromRatingMillis(15_000L)
        val challenger = RankEngine.computeFromRatingMillis(10_000L)

        assertEquals(RankTier.BRONZE, bronze.tier)
        assertEquals(RankTier.SILVER, silver.tier)
        assertEquals(RankTier.GOLD, gold.tier)
        assertEquals(RankTier.PLATINUM, platinum.tier)
        assertEquals(RankTier.DIAMOND, diamond.tier)
        assertEquals(RankTier.MASTER, master.tier)
        assertEquals(RankTier.CHALLENGER, challenger.tier)

        assertTrue(bronze.division in listOf("III", "II", "I"))
        assertEquals("", master.division)
        assertEquals("", challenger.division)
        assertTrue(challenger.rrPoints > 0)

        val firstRank = RankEngine.diff(unranked, gold, 1_000L)!!
        assertTrue(firstRank.deltaPoints > 0)
        assertNull(firstRank.promotedFrom)

        val promotion = RankEngine.diff(gold, platinum, 2_000L)!!
        assertTrue(promotion.deltaPoints > 0)
        assertEquals(RankTier.GOLD, promotion.promotedFrom)
        assertNull(promotion.demotedFrom)
        assertEquals(RankTier.PLATINUM, promotion.newTier)
    }

    @Test
    fun pipLayoutConfig_snapsFourCornersAndClamps() {
        val defaultPip = PipLayoutConfig()
        assertEquals(-0.46f, defaultPip.offsetX, 0.001f)
        assertEquals(0.64f, defaultPip.offsetY, 0.001f)

        PipCorner.entries.forEach { corner ->
            val snapped = defaultPip.snappedToCorner(corner)
            assertTrue("offsetX out of bounds for $corner", snapped.offsetX - snapped.scaleX >= -1f && snapped.offsetX + snapped.scaleX <= 1f)
            assertTrue("offsetY out of bounds for $corner", snapped.offsetY - snapped.scaleY >= -1f && snapped.offsetY + snapped.scaleY <= 1f)
            val rect = snapped.toNormalizedRect()
            assertEquals(4, rect.size)
            assertTrue(rect[0] in 0f..1f)
            assertTrue(rect[1] in 0f..1f)
            assertTrue(rect[2] in 0.1f..1f)
            assertTrue(rect[3] in 0.1f..1f)
        }

        val topLeft = defaultPip.snappedToCorner(PipCorner.TOP_LEFT).toNormalizedRect()
        val bottomRight = defaultPip.snappedToCorner(PipCorner.BOTTOM_RIGHT).toNormalizedRect()
        assertTrue("Top-left should be left of bottom-right", topLeft[0] < bottomRight[0])
        assertTrue("Top-left should be above bottom-right", topLeft[1] < bottomRight[1])

        val extremeSmall = PipLayoutConfig(offsetX = -5f, offsetY = 5f).resizedTo(PipSizePreset.SMALL)
        assertEquals(PipSizePreset.SMALL.scaleX, extremeSmall.scaleX, 0.001f)
        assertTrue(extremeSmall.offsetX - extremeSmall.scaleX >= -1f)
        assertTrue(extremeSmall.offsetY + extremeSmall.scaleY <= 1f)

        val extremeLarge = PipLayoutConfig(offsetX = 5f, offsetY = -5f).resizedTo(PipSizePreset.LARGE)
        assertEquals(PipSizePreset.LARGE.scaleX, extremeLarge.scaleX, 0.001f)
        assertTrue(extremeLarge.offsetX + extremeLarge.scaleX <= 1f)
        assertTrue(extremeLarge.offsetY - extremeLarge.scaleY >= -1f)
    }

    private fun solve(
        id: Long,
        rawMs: Long,
        penalty: PenaltyType = PenaltyType.NONE,
        dayOffset: Int = 0,
    ) = SolveRecord(
        id = id,
        cubeType = CUBE_3X3_CODE,
        rawDurationMillis = rawMs,
        rawDurationNanos = rawMs * 1_000_000L,
        penalty = penalty.code,
        scramble = "R U R' U' F' U F",
        timestampMillis = 1_735_000_000_000L + dayOffset * 86_400_000L + id * 1000L,
        solveNumber = id.toInt(),
    )
}
