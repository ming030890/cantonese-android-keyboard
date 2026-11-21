package com.madeinhk.cantonesevoicekeyboard.english

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SwipeTelemetryTest {
    private val sampleCenters = FloatArray(52) { (it * 10).toFloat() }
    private val samplePoints = floatArrayOf(10f, 20f, 0f, 50f, 25f, 40f, 90f, 30f, 80f)
    private val sampleCandidates = listOf(
        EnglishCandidate("there", -2.1, 0.0, 0, 0),
        EnglishCandidate("these", -2.8, 0.0, 0, 0),
        EnglishCandidate("three", -3.4, 0.0, 0, 0),
    )

    @Test
    fun emitsCandidateSelectedWithGestureAndCorrectWord() {
        var now = 1_000L
        val episodes = mutableListOf<SwipeEpisode>()
        val tracker = SwipeEditTracker(now = { now }) { episodes += it }

        tracker.onSwipeCommitted("I went ", "there", sampleCandidates, 0, false, sampleCenters, samplePoints)
        now += 500L
        tracker.onSwipeCandidateSelected("these")

        assertEquals(1, episodes.size)
        val ep = episodes.single()
        assertEquals("swipe_candidate_selected", ep.signal)
        assertEquals("there", ep.autoCommitted)
        assertEquals("these", ep.target)
        assertEquals("english", ep.layout)
        assertEquals(52, ep.centers.size)
        assertEquals(9, ep.points.size)
        val json = ep.toJson()
        assertEquals("swipe", json.getString("kind"))
        assertEquals("these", json.getString("target"))
        assertEquals(3, json.getJSONArray("candidates").length())
    }

    @Test
    fun emitsBackspaceRetypeWhenUserDeletesSwipeAndTypesIntendedWord() {
        var now = 2_000L
        val episodes = mutableListOf<SwipeEpisode>()
        val tracker = SwipeEditTracker(now = { now }) { episodes += it }

        tracker.onSwipeCommitted("hello ", "world", sampleCandidates, 0, true, sampleCenters, samplePoints)
        now += 400L
        tracker.onSwipeDeleted()
        now += 1_200L
        // Leading space deleted by backspace, so left context may lack trailing space
        tracker.onWordCommittedAfterSwipe("hello", "would")

        assertEquals(1, episodes.size)
        assertEquals("swipe_backspace_retype", episodes.single().signal)
        assertEquals("world", episodes.single().autoCommitted)
        assertEquals("would", episodes.single().target)
        assertEquals("quick", episodes.single().layout)
    }

    @Test
    fun emitsBackspaceReswipeWhenUserDeletesAndReswipesDifferentWord() {
        var now = 3_000L
        val episodes = mutableListOf<SwipeEpisode>()
        val tracker = SwipeEditTracker(now = { now }) { episodes += it }

        tracker.onSwipeCommitted("see you ", "tomorrow", sampleCandidates, 0, false, sampleCenters, samplePoints)
        now += 300L
        tracker.onSwipeDeleted()
        now += 900L
        tracker.onSwipeCommitted("see you ", "tonight", sampleCandidates, 0, false, sampleCenters, samplePoints)
        now += 500L
        tracker.onSessionFinished()

        assertEquals(2, episodes.size)
        assertEquals("swipe_backspace_reswipe", episodes[0].signal)
        assertEquals("tomorrow", episodes[0].autoCommitted)
        assertEquals("tonight", episodes[0].target)
        assertEquals("swipe_accepted", episodes[1].signal)
        assertEquals("tonight", episodes[1].target)
    }

    @Test
    fun emitsCursorInspectRepairAndDeletedFallback() {
        var now = 4_000L
        val episodes = mutableListOf<SwipeEpisode>()
        val tracker = SwipeEditTracker(now = { now }) { episodes += it }

        tracker.onSwipeCommitted("my ", "phone", sampleCandidates, 0, false, sampleCenters, samplePoints)
        now += 600L
        tracker.onCursorWordReplaced("my ", "phone", "photo")

        tracker.onSwipeCommitted("my photo ", "is", sampleCandidates, 0, false, sampleCenters, samplePoints)
        now += 600L
        tracker.onSwipeDeleted()
        now += 600L
        tracker.onSessionFinished()

        assertEquals(2, episodes.size)
        assertEquals("swipe_cursor_inspect_repair", episodes[0].signal)
        assertEquals("photo", episodes[0].target)
        assertEquals("swipe_deleted", episodes[1].signal)
        assertTrue(episodes[1].target.isEmpty())
    }
}
