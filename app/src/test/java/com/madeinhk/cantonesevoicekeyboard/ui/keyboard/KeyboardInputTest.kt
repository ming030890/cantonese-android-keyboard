package com.madeinhk.cantonesevoicekeyboard.ui.keyboard

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.unit.dp
import android.view.MotionEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.ExperimentalCoroutinesApi

class KeyboardInputTest {
    @Test
    fun toolbarKeysKeepStableIdentityAcrossRecomposition() {
        val registry = KeyboardKeyRegistry()
        val initial = registerTextToolbarKeys(registry)
        registry.mount(initial.settings)
        registry.mount(initial.voice)
        registry.updateSurfaceSize(width = 300, height = 100)
        registry.updateVisualBounds(initial.settings, Rect(190f, 20f, 238f, 68f))
        registry.updateVisualBounds(initial.voice, Rect(246f, 20f, 294f, 68f))

        val recomposed = registerTextToolbarKeys(registry)
        registry.updateSurfaceSize(width = 300, height = 100)

        assertSame(initial.settings, recomposed.settings)
        assertSame(initial.voice, recomposed.voice)
        assertSame(initial.clipboard, recomposed.clipboard)
        assertSame(recomposed.settings, registry.findKeyAt(220f, 40f))
        assertSame(recomposed.voice, registry.findKeyAt(270f, 40f))
    }

    @Test
    fun mountedClipboardTargetParticipatesInToolbarHitTesting() {
        val registry = KeyboardKeyRegistry()
        val voice = registerTextToolbarKeys(registry)
        registry.mount(voice.settings)
        registry.mount(voice.voice)
        registry.updateSurfaceSize(width = 300, height = 100)
        registry.updateVisualBounds(voice.settings, Rect(190f, 20f, 238f, 68f))
        registry.updateVisualBounds(voice.voice, Rect(246f, 20f, 294f, 68f))

        val clipboard = registerTextToolbarKeys(registry)
        registry.mount(clipboard.clipboard)
        registry.updateSurfaceSize(width = 300, height = 100)
        registry.updateVisualBounds(clipboard.clipboard, Rect(100f, 20f, 180f, 68f))

        assertTrue(registry.isMounted(clipboard.voice))
        assertTrue(registry.isMounted(clipboard.clipboard))
        assertSame(clipboard.clipboard, registry.findKeyAt(140f, 40f))
    }

    @Test
    fun emojiPickerPassThroughOnlyAppliesInsideActivePickerBounds() {
        val bounds = Rect(10f, 20f, 190f, 120f)

        assertTrue(shouldPassToEmojiPicker(true, bounds, 50f, 60f))
        assertFalse(shouldPassToEmojiPicker(false, bounds, 50f, 60f))
        assertFalse(shouldPassToEmojiPicker(true, bounds, 50f, 140f))
    }

    @Test
    fun providerRenderedAutofillViewBypassesKeyboardTouchControllerOnlyInsideBounds() {
        val bounds = Rect(100f, 10f, 290f, 58f)

        assertTrue(shouldPassToAutofillView(true, bounds, 150f, 30f))
        assertFalse(shouldPassToAutofillView(true, bounds, 80f, 30f))
        assertFalse(shouldPassToAutofillView(false, bounds, 150f, 30f))
    }

    @Test
    fun autofillGestureRouterKeepsTapAndScrollCapturedThroughActionUp() {
        val router = AutofillGestureRouter()
        val bounds = Rect(100f, 10f, 290f, 58f)

        // Tap/scroll starting inside autofill stays routed to AndroidView even if finger drifts outside vertically.
        assertTrue(router.shouldPassToAutofill(true, bounds, MotionEvent.ACTION_DOWN, 150f, 30f))
        assertTrue(router.gestureCapturedByAutofill)
        assertTrue(router.shouldPassToAutofill(true, bounds, MotionEvent.ACTION_MOVE, 120f, 70f))
        assertTrue(router.shouldPassToAutofill(true, bounds, MotionEvent.ACTION_UP, 120f, 70f))
        assertFalse(router.gestureCapturedByAutofill)

        // Key press starting outside autofill never leaks into autofill even if pointer moves across toolbar.
        assertFalse(router.shouldPassToAutofill(true, bounds, MotionEvent.ACTION_DOWN, 80f, 30f))
        assertFalse(router.shouldPassToAutofill(true, bounds, MotionEvent.ACTION_MOVE, 150f, 30f))
        assertFalse(router.shouldPassToAutofill(true, bounds, MotionEvent.ACTION_UP, 150f, 30f))
    }

    @Test
    fun handwritingCanvasPassThroughOnlyAppliesInsideActiveCanvasBounds() {
        val bounds = Rect(10f, 20f, 190f, 120f)

        assertTrue(shouldPassToHandwritingCanvas(true, bounds, 50f, 60f))
        assertFalse(shouldPassToHandwritingCanvas(false, bounds, 50f, 60f))
        assertFalse(shouldPassToHandwritingCanvas(true, bounds, 50f, 140f))
    }

    @Test
    fun handwritingGestureRouterKeepsStrokeCapturedAcrossBottomBarUntilLift() {
        val router = HandwritingGestureRouter()
        val canvasBounds = Rect(4f, 52f, 408f, 367f)

        // Stroke starts inside canvas and drags downward into the bottom bar (y = 395).
        assertTrue(router.shouldPassToCanvas(true, canvasBounds, MotionEvent.ACTION_DOWN, 200f, 220f))
        assertTrue(router.strokeCapturedByCanvas)
        assertTrue(router.shouldPassToCanvas(true, canvasBounds, MotionEvent.ACTION_MOVE, 200f, 395f))
        assertTrue(router.shouldPassToCanvas(true, canvasBounds, MotionEvent.ACTION_UP, 200f, 395f))
        assertFalse(router.strokeCapturedByCanvas)

        // Subsequent tap directly on the bottom bar routes to bottom keys instead of canvas.
        assertFalse(router.shouldPassToCanvas(true, canvasBounds, MotionEvent.ACTION_DOWN, 200f, 395f))
        assertFalse(router.shouldPassToCanvas(true, canvasBounds, MotionEvent.ACTION_MOVE, 200f, 395f))
        assertFalse(router.shouldPassToCanvas(true, canvasBounds, MotionEvent.ACTION_UP, 200f, 395f))

        // Touch in the 4dp horizontal margin alongside the canvas does not leak to bottom/toolbar keys.
        assertTrue(router.shouldPassToCanvas(true, canvasBounds, MotionEvent.ACTION_DOWN, 2f, 250f))
    }

    @Test
    fun candidateToolbarCreatesSemanticTargetsAlongsideFixedVoiceKey() {
        val registry = KeyboardKeyRegistry()
        val keys = registerTextToolbarKeys(
            registry,
            candidates = listOf(
                com.madeinhk.cantonesevoicekeyboard.hwr.HandwritingCandidate("你", 0),
                com.madeinhk.cantonesevoicekeyboard.hwr.HandwritingCandidate("尼", 1),
            ),
        )

        assertEquals(KeyboardKeyKind.CandidatePrevious, keys.candidatePrevious.currentData?.kind)
        assertEquals(KeyboardKeyKind.CandidateNext, keys.candidateNext.currentData?.kind)
        assertEquals(2, keys.candidates.size)
    }

    @Test
    fun firstCandidateReplacesHiddenSettingsInHitTesting() {
        val registry = KeyboardKeyRegistry()
        val initial = registerTextToolbarKeys(registry)
        registry.mount(initial.settings)
        registry.updateSurfaceSize(width = 300, height = 100)
        registry.updateVisualBounds(initial.settings, Rect(0f, 20f, 48f, 68f))

        registry.unmount(initial.settings)
        val candidates = registerTextToolbarKeys(
            registry,
            candidates = listOf(
                com.madeinhk.cantonesevoicekeyboard.hwr.HandwritingCandidate("你", 0),
            ),
        )
        registry.mount(candidates.candidates[0])
        registry.updateSurfaceSize(width = 300, height = 100)
        registry.updateVisualBounds(candidates.candidates[0], Rect(0f, 20f, 62f, 68f))

        assertFalse(registry.isMounted(candidates.settings))
        assertSame(candidates.candidates[0], registry.findKeyAt(24f, 40f))
    }

    @Test
    fun keyUnmountedDuringPressDoesNotDispatchItsOriginalAction() {
        val settings = KeyData("toolbar.settings", KeyboardKeyKind.Settings, text = "Settings")

        assertTrue(
            shouldDispatchOriginalKeyUp(
                dataOnDown = settings,
                currentData = settings,
                targetStillMounted = true,
            ),
        )
        assertFalse(
            shouldDispatchOriginalKeyUp(
                dataOnDown = settings,
                currentData = settings,
                targetStillMounted = false,
            ),
        )
    }

    @Test
    fun candidateCapacityAdaptsToVisiblePageArrows() {
        assertEquals(1, handwritingCandidateCapacity(150.dp, arrowCount = 2))
        assertEquals(2, handwritingCandidateCapacity(256.dp, arrowCount = 2))
        assertEquals(3, handwritingCandidateCapacity(296.dp, arrowCount = 2))
        assertEquals(4, handwritingCandidateCapacity(296.dp, arrowCount = 1))
    }

    @Test
    fun candidatePagesReclaimSpaceFromHiddenArrows() {
        val pages = handwritingCandidatePages(candidateCount = 10, availableWidth = 296.dp)

        assertEquals(
            listOf(
                HandwritingCandidatePage(0, 4, hasPrevious = false, hasNext = true),
                HandwritingCandidatePage(4, 3, hasPrevious = true, hasNext = true),
                HandwritingCandidatePage(7, 4, hasPrevious = true, hasNext = false),
            ),
            pages,
        )
    }

    @Test
    fun candidatePagesUseBothArrowSlotsWhenPaginationIsUnnecessary() {
        assertEquals(
            listOf(
                HandwritingCandidatePage(0, 4, hasPrevious = false, hasNext = false),
            ),
            handwritingCandidatePages(candidateCount = 3, availableWidth = 296.dp),
        )
    }

    @Test fun candidatePagesUseMeasuredWordAndPhraseWidths() {
        val widths = listOf(124.dp, 156.dp, 136.dp, 112.dp, 172.dp)
        val pages = textCandidatePages(widths, 330.dp)
        assertEquals(2, pages.first().capacity)
        assertEquals(0, pages.first().firstCandidate)
        assertTrue(pages.first().hasNext)
        assertEquals(widths.indices.toList(), pages.flatMap { page ->
            (page.firstCandidate until page.firstCandidate + page.capacity).toList()
        })
        assertEquals(1, textCandidatePages(widths, 220.dp).first().capacity)
        assertEquals(listOf(HandwritingCandidatePage(0, 2, false, false)),
            textCandidatePages(listOf(124.dp, 156.dp), 330.dp))
        assertEquals(listOf(HandwritingCandidatePage(0, 1, false, false)),
            textCandidatePages(listOf(800.dp), 220.dp))
    }

    @Test fun candidateChipsUseConsistentFontSizeAcrossScriptsAndWordLengths() {
        val samples = listOf("a", "ut", "the", "that", "enough", "problems", "don’t", "you have", "你", "兒歌")
        val sizes = samples.map(::candidateFontSize).distinct()
        assertEquals("All candidate chips must share one consistent font size", listOf(KeyboardUiDefaults.CandidateFontSize), sizes)
    }

    @Test
    fun candidateKeysRemovedWhenRecognitionReturnsFewerResults() {
        val registry = KeyboardKeyRegistry()
        val initial = registerTextToolbarKeys(
            registry,
            candidates = listOf(
                com.madeinhk.cantonesevoicekeyboard.hwr.HandwritingCandidate("你", 0),
                com.madeinhk.cantonesevoicekeyboard.hwr.HandwritingCandidate("尼", 1),
            ),
        )
        registry.mount(initial.candidates[1])
        registry.updateSurfaceSize(width = 300, height = 100)
        registry.updateVisualBounds(initial.candidates[1], Rect(100f, 20f, 150f, 68f))

        registry.unmount(initial.candidates[1])
        val updated = registerTextToolbarKeys(
            registry,
            candidates = listOf(
                com.madeinhk.cantonesevoicekeyboard.hwr.HandwritingCandidate("你", 0),
            ),
        )
        registry.updateSurfaceSize(width = 300, height = 100)

        assertEquals(1, updated.candidates.size)
        assertTrue(registry.findKeyAt(125f, 40f) == null)
    }

    @Test
    fun unmountedCandidateGeometryDoesNotShrinkActiveCandidateHitArea() {
        val registry = KeyboardKeyRegistry()
        val staleCandidate = registry.key(
            "candidate.stale",
            KeyData("candidate.stale", KeyboardKeyKind.Candidate, text = "舊"),
            "toolbar",
        )
        val activeCandidate = registry.key(
            "candidate.active",
            KeyData("candidate.active", KeyboardKeyKind.Candidate, text = "新"),
            "toolbar",
        )
        val next = registry.key(
            "candidate.next",
            KeyData("candidate.next", KeyboardKeyKind.CandidateNext),
            "toolbar",
        )
        registry.mount(activeCandidate)
        registry.mount(next)
        registry.updateSurfaceSize(width = 200, height = 100)
        registry.updateVisualBounds(staleCandidate, Rect(0f, 20f, 100f, 68f))
        registry.updateVisualBounds(activeCandidate, Rect(0f, 20f, 100f, 68f))
        registry.updateVisualBounds(next, Rect(100f, 20f, 148f, 68f))

        assertSame(activeCandidate, registry.findKeyAt(10f, 40f))
        assertSame(activeCandidate, registry.findKeyAt(90f, 40f))
        assertSame(next, registry.findKeyAt(120f, 40f))
    }

    @Test
    fun touchBounds_fillVisualSpacingAndKeyboardEdges() {
        val registry = KeyboardKeyRegistry()
        val left = registry.key("left", KeyData("left", KeyboardKeyKind.Text, text = "a"), "row")
        val right = registry.key("right", KeyData("right", KeyboardKeyKind.Text, text = "b"), "row")
        registry.mount(left)
        registry.mount(right)
        registry.updateSurfaceSize(width = 300, height = 100)
        registry.updateVisualBounds(left, Rect(12f, 20f, 140f, 80f))
        registry.updateVisualBounds(right, Rect(160f, 20f, 288f, 80f))

        assertEquals(0f, left.geometry.touchBounds.left)
        assertEquals(150f, left.geometry.touchBounds.right)
        assertEquals(150f, right.geometry.touchBounds.left)
        assertEquals(300f, right.geometry.touchBounds.right)
        assertEquals(100f, left.geometry.touchBounds.bottom)
        assertSame(left, registry.findKeyAt(149.5f, 50f))
        assertSame(right, registry.findKeyAt(150.5f, 50f))
    }

    @Test
    fun rowsMeetVerticallyAndHitTestingUsesTouchBounds() {
        val registry = KeyboardKeyRegistry()
        val top = registry.key("top", KeyData("top", KeyboardKeyKind.Text, text = "a"), "top")
        val bottom = registry.key("bottom", KeyData("bottom", KeyboardKeyKind.Text, text = "b"), "bottom")
        registry.mount(top)
        registry.mount(bottom)
        registry.updateSurfaceSize(width = 200, height = 120)
        registry.updateVisualBounds(top, Rect(20f, 10f, 180f, 40f))
        registry.updateVisualBounds(bottom, Rect(20f, 70f, 180f, 100f))

        assertEquals(55f, top.geometry.touchBounds.bottom)
        assertEquals(55f, bottom.geometry.touchBounds.top)
        // This point is in the visual gap, but it must still be touchable.
        assertSame(top, registry.findKeyAt(10f, 50f))
        assertSame(bottom, registry.findKeyAt(10f, 60f))
    }

    @Test
    fun movementToleranceUsesVisibleBounds() {
        val bounds = Rect(100f, 100f, 200f, 200f)

        assertTrue(isWithinActiveKeyTolerance(Offset(95f, 90f), bounds))
        assertTrue(isWithinActiveKeyTolerance(Offset(205f, 230f), bounds))
        assertFalse(isWithinActiveKeyTolerance(Offset(89f, 100f), bounds))
        assertFalse(isWithinActiveKeyTolerance(Offset(100f, 236f), bounds))
    }

    @Test
    fun rolloverFinalizesTextButNotModifierOrLongPress() {
        val character = KeyModel("a").apply {
            currentData = KeyData("a", KeyboardKeyKind.Text, text = "a")
        }
        val shift = KeyModel("shift").apply {
            currentData = KeyData("shift", KeyboardKeyKind.Shift)
        }
        val characterPointer = KeyboardPointerState(pointerId = 1, activeKey = character, dataOnDown = character.currentData)
        val shiftPointer = KeyboardPointerState(pointerId = 2, activeKey = shift, dataOnDown = shift.currentData)

        assertTrue(shouldFinalizeForRollover(characterPointer, character))
        assertFalse(shouldFinalizeForRollover(shiftPointer, shift))
        characterPointer.longPressTriggered = true
        assertFalse(shouldFinalizeForRollover(characterPointer, character))
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun longPressCanBlockUpAndRepeatStopsOnUp() = runTest {
        val events = mutableListOf<String>()
        val receiver = object : KeyboardInputReceiver {
            override fun onKeyDown(data: KeyData) { events += "down" }
            override fun onKeyUp(data: KeyData) { events += "up" }
            override fun onKeyCancel(data: KeyData) { events += "cancel" }
            override fun onKeyRepeat(data: KeyData) { events += "repeat" }
        }
        val dispatcher = CoroutineKeyboardInputDispatcher(
            receiver = receiver,
            scope = this,
            longPressDelayMillis = 100L,
            repeatIntervalMillis = 10L,
            nowMillis = { 0L }
        )
        val delete = KeyData("delete", KeyboardKeyKind.Delete)
        val repeatInfo = dispatcher.sendDown(delete, onRepeat = {
            receiver.onKeyRepeat(delete)
            true
        })

        advanceTimeBy(121L)
        runCurrent()
        assertTrue(events.count { it == "repeat" } >= 2)
        dispatcher.sendUp(delete, repeatInfo)
        val repeatsAfterUp = events.count { it == "repeat" }
        advanceTimeBy(100L)
        assertEquals(repeatsAfterUp, events.count { it == "repeat" })

        val consuming = KeyData(
            keyId = "long",
            kind = KeyboardKeyKind.Text,
            text = "x",
            longPressEnabled = true
        )
        val consumingInfo = dispatcher.sendDown(consuming, onLongPress = { true })
        advanceTimeBy(100L)
        runCurrent()
        dispatcher.sendUp(consuming, consumingInfo)
        assertFalse(events.takeLast(1).contains("up"))
    }

    @Test
    fun calculateRepeatIntervalAcceleratesSmoothly() {
        assertEquals(45L, calculateRepeatInterval(0, 45L, 18L))
        assertEquals(45L, calculateRepeatInterval(5, 45L, 18L))
        assertEquals(43L, calculateRepeatInterval(6, 45L, 18L))
        assertEquals(35L, calculateRepeatInterval(10, 45L, 18L))
        assertEquals(27L, calculateRepeatInterval(14, 45L, 18L))
        assertEquals(25L, calculateRepeatInterval(15, 45L, 18L))
        assertEquals(25L, calculateRepeatInterval(29, 45L, 18L))
        assertEquals(18L, calculateRepeatInterval(30, 45L, 18L))
        assertEquals(18L, calculateRepeatInterval(100, 45L, 18L))
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    @Test
    fun continuousRepeatAcceleratesOverTime() = runTest {
        val timestamps = mutableListOf<Long>()
        val receiver = object : KeyboardInputReceiver {
            override fun onKeyDown(data: KeyData) {}
            override fun onKeyUp(data: KeyData) {}
            override fun onKeyCancel(data: KeyData) {}
            override fun onKeyRepeat(data: KeyData) {
                timestamps += testScheduler.currentTime
            }
        }
        val dispatcher = CoroutineKeyboardInputDispatcher(
            receiver = receiver,
            scope = this,
            longPressDelayMillis = 350L,
            repeatIntervalMillis = 45L,
            minRepeatIntervalMillis = 18L,
            nowMillis = { 0L }
        )
        val delete = KeyData("delete", KeyboardKeyKind.Delete)
        val info = dispatcher.sendDown(delete, onRepeat = {
            receiver.onKeyRepeat(delete)
            true
        })

        // Advance 2 seconds
        advanceTimeBy(2000L)
        runCurrent()
        dispatcher.sendUp(delete, info)

        // Verify that more than 50 repeats happened in 2 seconds (faster than previous ~28)
        assertTrue("Expected > 50 repeats in 2s, got ${timestamps.size}", timestamps.size > 50)

        // Verify acceleration: earlier intervals are longer, later intervals are shorter
        val earlyInterval = timestamps[2] - timestamps[1]
        val lateInterval = timestamps[timestamps.size - 1] - timestamps[timestamps.size - 2]
        assertEquals(45L, earlyInterval)
        assertEquals(18L, lateInterval)
        assertTrue(lateInterval < earlyInterval)
    }

    @Test
    fun typingKeysTriggerVoiceInterruptionOnKeyDown() {
        val receiver = KeyboardScreenInputReceiver()
        var interruptedCount = 0
        receiver.onInterruptVoice = { interruptedCount++ }

        receiver.onKeyDown(KeyData("a", KeyboardKeyKind.Text, text = "a"))
        assertEquals(1, interruptedCount)

        receiver.onKeyDown(KeyData("space", KeyboardKeyKind.Space))
        assertEquals(2, interruptedCount)

        receiver.onKeyDown(KeyData("enter", KeyboardKeyKind.Enter))
        assertEquals(3, interruptedCount)

        receiver.onKeyDown(KeyData("delete", KeyboardKeyKind.Delete))
        assertEquals(4, interruptedCount)

        receiver.onKeyDown(KeyData("mode", KeyboardKeyKind.ModeSwitch))
        assertEquals(5, interruptedCount)

        receiver.onKeyDown(KeyData("emoji", KeyboardKeyKind.Emoji))
        assertEquals(6, interruptedCount)

        receiver.onKeyDown(KeyData("candidate", KeyboardKeyKind.Candidate, text = "你"))
        assertEquals(7, interruptedCount)

        receiver.onKeyDown(KeyData("paste", KeyboardKeyKind.Clipboard))
        assertEquals(8, interruptedCount)

        // Record key should NOT interrupt voice (it toggles voice)
        receiver.onKeyDown(KeyData("mic", KeyboardKeyKind.Record))
        assertEquals(8, interruptedCount)
    }
}
