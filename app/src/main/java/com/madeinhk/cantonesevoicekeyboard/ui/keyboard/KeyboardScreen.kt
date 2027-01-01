package com.madeinhk.cantonesevoicekeyboard.ui.keyboard

import android.view.View
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInteropFilter
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.madeinhk.cantonesevoicekeyboard.KeyboardUiState
import com.madeinhk.cantonesevoicekeyboard.R
import com.madeinhk.cantonesevoicekeyboard.ShiftState
import com.madeinhk.cantonesevoicekeyboard.hwr.HandwritingCandidate
import com.madeinhk.cantonesevoicekeyboard.theme.BrandTheme
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

private val KeyboardHorizontalPadding = KeyboardUiDefaults.KeyboardHorizontalPadding

@Composable
fun KeyboardScreen(
    uiState: StateFlow<KeyboardUiState>,
    volumeLevel: StateFlow<Float>,
    keyboardAction: StateFlow<KeyboardAction>,
    keyboardInputMode: StateFlow<KeyboardInputMode>,
    numPadVariant: StateFlow<NumPadVariant> = MutableStateFlow(NumPadVariant.Number),
    shiftState: StateFlow<ShiftState> = MutableStateFlow(ShiftState.Off),
    autofillSuggestionView: StateFlow<View?>,
    clipboardSuggestion: StateFlow<ClipboardSuggestion?>,
    handwritingCandidates: StateFlow<List<HandwritingCandidate>>,
    handwritingRecognizing: StateFlow<Boolean>,
    handwritingError: StateFlow<String?>,
    handwritingSession: StateFlow<Long>,
    handwritingComposing: StateFlow<String?> = MutableStateFlow(null),
    keyboardSession: StateFlow<Long> = MutableStateFlow(0L),
    quickCandidates: StateFlow<List<HandwritingCandidate>> = MutableStateFlow<List<HandwritingCandidate>>(emptyList()),
    englishCandidates: StateFlow<List<HandwritingCandidate>> = MutableStateFlow(emptyList()),
    fieldCandidates: StateFlow<List<HandwritingCandidate>> = MutableStateFlow(emptyList()),
    emailBottomRow: StateFlow<Boolean> = MutableStateFlow(false),
    cursorWordActive: StateFlow<Boolean> = MutableStateFlow(false),
    chinesePunctuation: StateFlow<Boolean?> = MutableStateFlow(null),
    swipeEnabled: StateFlow<Boolean> = MutableStateFlow(true),
    activeTableMethodId: StateFlow<String> = MutableStateFlow(com.madeinhk.cantonesevoicekeyboard.KeyboardSettings.LAYOUT_QUICK),
    simplifiedOutput: StateFlow<Boolean> = MutableStateFlow(false),
    onToggleSimplifiedOutput: () -> Unit = {},
    onQuickKey: (String) -> Unit = {},
    onTouchEvidence: (com.madeinhk.cantonesevoicekeyboard.english.EnglishTouchEvidence?) -> Unit = {},
    onSwipeGesture: (centersPx: FloatArray, pointsXyt: FloatArray) -> Unit = { _, _ -> },
    onVisiblePanelChanged: (KeyboardInputMode?) -> Unit = {},
    onToggleShift: () -> Unit = {},
    onToggleRecording: () -> Unit,
    onDeleteSurroundingText: () -> Unit,
    onCommitText: (String) -> Unit,
    onSendSpace: () -> Unit,
    onSendEnter: () -> Unit,
    onOpenSettings: () -> Unit,
    onPasteClipboard: () -> Unit,
    onHandwritingChanged: (strokes: List<List<com.madeinhk.cantonesevoicekeyboard.hwr.StrokePoint>>, canvasWidth: Float, canvasHeight: Float, pixels: ByteArray, width: Int, height: Int) -> Unit,
    onHandwritingStrokeStarted: (startsNewCharacter: Boolean) -> Unit = {},
    onHandwritingCandidatePageChanged: () -> Unit = {},
    onHandwritingCandidateSelected: (String) -> Unit,
    onAutofillTapped: () -> Unit = {},
    onEmojiPicked: (String) -> Unit,
    onKeyboardInputModeSelected: (KeyboardInputMode) -> Unit = {},
    onInterruptVoice: () -> Unit = {},
    onEmojiSearchKeyHandlerChanged: (((android.view.KeyEvent) -> Boolean)?) -> Unit = {},
    initialEmojiPanel: Boolean = false,
    initialEmojiSearch: String? = null,
    initialUppercase: Boolean = false,
    initialSymbolPanel: Boolean = false,
    initialShowMoreSymbols: Boolean = false,
    initialHandwritingCandidatePage: Int = 0,
    initialToolbarMenuOpen: Boolean = false,
    debugTouchBounds: Boolean = false,
    keyboardHapticConfig: KeyboardHapticConfig = KeyboardHapticConfig(),
) {
    val voiceEnabled by com.madeinhk.cantonesevoicekeyboard.KeyboardSettings.voiceInputEnabledFlow.collectAsState()
    val voice by uiState.collectAsState()
    val volume by volumeLevel.collectAsState()
    val action by keyboardAction.collectAsState()
    val inputMode by keyboardInputMode.collectAsState()
    val padVariant by numPadVariant.collectAsState()
    val shift by shiftState.collectAsState()
    val autofillView by autofillSuggestionView.collectAsState()
    val clipboard by clipboardSuggestion.collectAsState()
    val handwritingCandidates by handwritingCandidates.collectAsState()
    val handwritingComposing by handwritingComposing.collectAsState()
    val handwritingBusy by handwritingRecognizing.collectAsState()
    val handwritingError by handwritingError.collectAsState()
    val handwritingSession by handwritingSession.collectAsState()
    val keyboardSession by keyboardSession.collectAsState()
    val quickCandidates by quickCandidates.collectAsState()
    val englishCandidates by englishCandidates.collectAsState()
    val fieldCandidates by fieldCandidates.collectAsState()
    val emailBottomRow by emailBottomRow.collectAsState()
    val inspectingWord by cursorWordActive.collectAsState()
    val chinesePunctuation by chinesePunctuation.collectAsState()
    val swipeAllowed by swipeEnabled.collectAsState()
    val tableMethodId by activeTableMethodId.collectAsState()
    val simplified by simplifiedOutput.collectAsState()
    KeyboardScreen(
        renderState = KeyboardRenderState(
            voiceEnabled = voiceEnabled,
            voice = if (voiceEnabled) voice else KeyboardUiState.Idle,
            volume = volume,
            action = action,
            inputMode = inputMode,
            numPadVariant = padVariant,
            shiftState = shift,
            clipboard = clipboard,
            inspectingWord = inspectingWord,
            handwritingCandidates = handwritingCandidates,
            handwritingComposing = handwritingComposing,
            handwritingBusy = handwritingBusy,
            handwritingError = handwritingError,
            handwritingSession = handwritingSession,
            keyboardSession = keyboardSession,
            quickCandidates = quickCandidates,
            englishCandidates = englishCandidates,
            fieldCandidates = fieldCandidates,
            emailBottomRow = emailBottomRow,
            chinesePunctuation = chinesePunctuation,
            swipeEnabled = swipeAllowed,
            activeTableMethodId = tableMethodId,
            simplifiedOutput = simplified,
        ),
        autofillView = autofillView,
        onToggleSimplifiedOutput = onToggleSimplifiedOutput,
        onQuickKey = onQuickKey,
        onTouchEvidence = onTouchEvidence,
        onSwipeGesture = onSwipeGesture,
        onVisiblePanelChanged = onVisiblePanelChanged,
        onToggleShift = onToggleShift,
        onToggleRecording = onToggleRecording,
        onDeleteSurroundingText = onDeleteSurroundingText,
        onCommitText = onCommitText,
        onSendSpace = onSendSpace,
        onSendEnter = onSendEnter,
        onOpenSettings = onOpenSettings,
        onPasteClipboard = onPasteClipboard,
        onHandwritingChanged = onHandwritingChanged,
        onHandwritingStrokeStarted = onHandwritingStrokeStarted,
        onHandwritingCandidatePageChanged = onHandwritingCandidatePageChanged,
        onHandwritingCandidateSelected = onHandwritingCandidateSelected,
        onAutofillTapped = onAutofillTapped,
        onEmojiPicked = onEmojiPicked,
        onKeyboardInputModeSelected = onKeyboardInputModeSelected,
        onInterruptVoice = onInterruptVoice,
        onEmojiSearchKeyHandlerChanged = onEmojiSearchKeyHandlerChanged,
        initialEmojiPanel = initialEmojiPanel,
        initialEmojiSearch = initialEmojiSearch,
        initialUppercase = initialUppercase,
        initialSymbolPanel = initialSymbolPanel,
        initialShowMoreSymbols = initialShowMoreSymbols,
        initialHandwritingCandidatePage = initialHandwritingCandidatePage,
        initialToolbarMenuOpen = initialToolbarMenuOpen,
        debugTouchBounds = debugTouchBounds,
        keyboardHapticConfig = keyboardHapticConfig,
    )
}

@Composable
fun KeyboardScreen(
    renderState: KeyboardRenderState,
    autofillView: View? = null,
    onToggleSimplifiedOutput: () -> Unit = {},
    onQuickKey: (String) -> Unit = {},
    onTouchEvidence: (com.madeinhk.cantonesevoicekeyboard.english.EnglishTouchEvidence?) -> Unit = {},
    onSwipeGesture: (centersPx: FloatArray, pointsXyt: FloatArray) -> Unit = { _, _ -> },
    onVisiblePanelChanged: (KeyboardInputMode?) -> Unit = {},
    onToggleShift: () -> Unit = {},
    onToggleRecording: () -> Unit,
    onDeleteSurroundingText: () -> Unit,
    onCommitText: (String) -> Unit,
    onSendSpace: () -> Unit,
    onSendEnter: () -> Unit,
    onOpenSettings: () -> Unit,
    onPasteClipboard: () -> Unit,
    onHandwritingChanged: (strokes: List<List<com.madeinhk.cantonesevoicekeyboard.hwr.StrokePoint>>, canvasWidth: Float, canvasHeight: Float, pixels: ByteArray, width: Int, height: Int) -> Unit,
    onHandwritingStrokeStarted: (startsNewCharacter: Boolean) -> Unit = {},
    onHandwritingCandidatePageChanged: () -> Unit = {},
    onHandwritingCandidateSelected: (String) -> Unit,
    onAutofillTapped: () -> Unit = {},
    onEmojiPicked: (String) -> Unit,
    onKeyboardInputModeSelected: (KeyboardInputMode) -> Unit = {},
    onInterruptVoice: () -> Unit = {},
    onEmojiSearchKeyHandlerChanged: (((android.view.KeyEvent) -> Boolean)?) -> Unit = {},
    initialEmojiPanel: Boolean = false,
    initialEmojiSearch: String? = null,
    initialUppercase: Boolean = false,
    initialSymbolPanel: Boolean = false,
    initialShowMoreSymbols: Boolean = false,
    initialHandwritingCandidatePage: Int = 0,
    initialToolbarMenuOpen: Boolean = false,
    debugTouchBounds: Boolean = false,
    keyboardHapticConfig: KeyboardHapticConfig = KeyboardHapticConfig(),
) {
    val state = renderState.voice
    val volume = renderState.volume
    val action = renderState.action
    val inputMode = renderState.inputMode
    val clipboard = renderState.clipboard.takeUnless {
        renderState.inspectingWord || renderState.fieldCandidates.isNotEmpty()
    }
    val candidates = renderState.handwritingCandidates
    val qCandidates = renderState.quickCandidates
    val handwritingBusy = renderState.handwritingBusy
    val handwritingFailure = renderState.handwritingError
    val handwritingSessionId = renderState.handwritingSession

    var activePanel by remember(inputMode, renderState.keyboardSession, initialEmojiPanel, initialSymbolPanel) {
        mutableStateOf(
            when {
                initialEmojiPanel -> KeyboardPanel.Emoji
                initialSymbolPanel -> KeyboardPanel.Symbols
                else -> inputMode.toPanel()
            }
        )
    }
    var emojiSearch by remember(inputMode, renderState.keyboardSession, initialEmojiSearch) {
        mutableStateOf(EmojiSearchState(initialEmojiSearch != null, initialEmojiSearch.orEmpty()))
    }
    var searchSymbols by remember { mutableStateOf(false) }
    val emojiSearchActive = activePanel == KeyboardPanel.Emoji && emojiSearch.active
    var previousPanelBeforeNumber by remember(inputMode) {
        mutableStateOf(inputMode.toPanel())
    }
    val isQuickPanel = activePanel == KeyboardPanel.Quick
    val isHandwritingPanel = activePanel == KeyboardPanel.Handwriting
    val activeTableSpec = com.madeinhk.cantonesevoicekeyboard.ime.InputMethodRegistry
        .findById(renderState.activeTableMethodId)
        ?: com.madeinhk.cantonesevoicekeyboard.ime.QuickMethodSpec
    val activeCandidateList = when {
        isQuickPanel -> mergeDistinctCandidates(renderState.fieldCandidates, qCandidates)
        isHandwritingPanel -> mergeDistinctCandidates(renderState.fieldCandidates, candidates)
        activePanel == KeyboardPanel.AlphaNum -> mergeDistinctCandidates(renderState.fieldCandidates, renderState.englishCandidates)
        else -> renderState.fieldCandidates
    }
    var candidatePage by remember(activeCandidateList, initialHandwritingCandidatePage) {
        mutableIntStateOf(initialHandwritingCandidatePage)
    }
    var toolbarMenuOpen by remember(renderState.keyboardSession, initialToolbarMenuOpen) {
        mutableStateOf(initialToolbarMenuOpen)
    }

    val primaryColor = MaterialTheme.colorScheme.primary
    val textVariantColor = MaterialTheme.colorScheme.onSurfaceVariant
    val keyboardColors = BrandTheme.colors
    val keyboardTypography = BrandTheme.typography
    var symbolVariant by remember(inputMode, initialSymbolPanel) {
        mutableStateOf(
            if (inputMode == KeyboardInputMode.Number || inputMode == KeyboardInputMode.AlphaNum) {
                SymbolVariant.English
            } else {
                SymbolVariant.Chinese
            }
        )
    }
    var localShiftState by remember(activePanel, initialUppercase, renderState.shiftState) {
        mutableStateOf(
            if (renderState.shiftState != ShiftState.Off) renderState.shiftState
            else if (initialUppercase) ShiftState.Shifted
            else ShiftState.Off
        )
    }
    val effectiveShiftState = if (renderState.shiftState != ShiftState.Off) renderState.shiftState else localShiftState
    val isUppercase = effectiveShiftState.isUppercase
    val isCapsLock = effectiveShiftState.isCapsLock
    val punctuationVariant = renderState.chinesePunctuation?.let {
        if (it) SymbolVariant.Chinese else SymbolVariant.English
    } ?: symbolVariant
    var showMoreSymbols by remember(activePanel, initialShowMoreSymbols) {
        mutableStateOf(initialShowMoreSymbols)
    }
    var keyboardSurfaceOriginInRoot by remember { mutableStateOf(Offset.Zero) }
    var emojiPickerBoundsInSurface by remember { mutableStateOf(Rect.Zero) }
    var autofillBoundsInSurface by remember { mutableStateOf(Rect.Zero) }
    var handwritingBoundsInSurface by remember { mutableStateOf(Rect.Zero) }
    val autofillGestureRouter = remember { AutofillGestureRouter() }
    val handwritingGestureRouter = remember { HandwritingGestureRouter() }
    val keyRegistry = remember { KeyboardKeyRegistry() }
    val toolbarVisible = activePanel != KeyboardPanel.Emoji
    val toolbarState = toolbarPresentation(
        panel = activePanel.toInputMode(),
        hasAutofill = autofillView != null,
        hasClipboard = clipboard != null,
    )
    val toolbarKeys = if (toolbarVisible) {
        registerTextToolbarKeys(
            keyRegistry,
            candidates = activeCandidateList,
        )
    } else {
        null
    }
    val inputReceiver = remember { KeyboardScreenInputReceiver() }
    // The receiver survives layout/session changes; its closures must target the current state.
    val currentSearch by rememberUpdatedState(emojiSearch)
    val updateSearch by rememberUpdatedState<(EmojiSearchState) -> Unit>({ emojiSearch = it })
    SideEffect {
        onEmojiSearchKeyHandlerChanged(if (emojiSearchActive) { event ->
            handleEmojiSearchKey(event, currentSearch) { updateSearch(it) }
        } else null)
    }
    DisposableEffect(onEmojiSearchKeyHandlerChanged) {
        onDispose { onEmojiSearchKeyHandlerChanged(null) }
    }
    val searchReceiver = remember(inputReceiver) {
        EmojiSearchInputReceiver(inputReceiver, { currentSearch }, { updateSearch(it) })
    }
    val inputDispatcher = remember(searchReceiver) {
        CoroutineKeyboardInputDispatcher(searchReceiver)
    }
    val currentSwipeCallback by rememberUpdatedState(onSwipeGesture)
    val swipeActiveAllowed by rememberUpdatedState(
        renderState.swipeEnabled &&
            (activePanel == KeyboardPanel.AlphaNum ||
                (activePanel == KeyboardPanel.Quick && activeTableSpec.swipeSupported)) &&
            !emojiSearchActive
    )
    val swipeDetector = remember(keyRegistry) {
        KeyboardSwipeDetector(
            keyRegistry = keyRegistry,
            isEnabled = { swipeActiveAllowed },
            onSwipeCompleted = { centersPx, pointsXyt ->
                toolbarMenuOpen = false
                if (localShiftState == ShiftState.Shifted) {
                    localShiftState = ShiftState.Off
                }
                currentSwipeCallback(centersPx, pointsXyt)
            },
        )
    }
    val touchController = remember(keyRegistry, inputDispatcher, searchReceiver, swipeDetector) {
        KeyboardTouchController(
            keyRegistry = keyRegistry,
            inputDispatcher = inputDispatcher,
            inputReceiver = searchReceiver,
            onGestureDown = swipeDetector::onPointerDown,
            onGestureMove = swipeDetector::onPointerMove,
            onGestureUp = swipeDetector::onPointerUp,
            onGestureCancel = swipeDetector::onCancel,
        )
    }
    val hostView = LocalView.current
    SideEffect {
        inputReceiver.onTouchEvidence = onTouchEvidence
        inputReceiver.onCommitText = { text ->
            toolbarMenuOpen = false
            dispatchKeyboardText(
                activePanel.toInputMode(),
                text,
                onQuickKey,
                onCommitText,
                activeTableSpec::acceptsKey,
            )
        }
        inputReceiver.onDelete = {
            toolbarMenuOpen = false
            onDeleteSurroundingText()
        }
        inputReceiver.onSendSpace = {
            toolbarMenuOpen = false
            onSendSpace()
        }
        inputReceiver.onSendEnter = {
            toolbarMenuOpen = false
            onSendEnter()
        }
        inputReceiver.onToggleRecording = {
            toolbarMenuOpen = false
            onToggleRecording()
        }
        inputReceiver.onOpenSettings = {
            toolbarMenuOpen = false
            onOpenSettings()
        }
        inputReceiver.onToggleToolbarMenu = {
            toolbarMenuOpen = !toolbarMenuOpen
        }
        inputReceiver.onToggleSimplifiedOutput = onToggleSimplifiedOutput
        inputReceiver.onPasteClipboard = {
            toolbarMenuOpen = false
            onPasteClipboard()
        }
        inputReceiver.onCandidateTapped = { candidate ->
            toolbarMenuOpen = false
            onHandwritingCandidateSelected(candidate)
        }
        inputReceiver.onInterruptVoice = onInterruptVoice
        inputReceiver.onCandidatePrevious = {
            candidatePage = (candidatePage - 1).coerceAtLeast(0)
        }
        inputReceiver.onCandidateNext = {
            candidatePage++
        }
        inputReceiver.onOpenEmoji = { toolbarMenuOpen = false; swipeDetector.onCancel(); emojiSearch = emojiSearch.close(); searchSymbols = false; onVisiblePanelChanged(null); activePanel = KeyboardPanel.Emoji }
        inputReceiver.onToggleUppercase = {
            localShiftState = when (localShiftState) {
                ShiftState.Off -> ShiftState.Shifted
                ShiftState.Shifted -> ShiftState.Off
                ShiftState.CapsLock -> ShiftState.Off
            }
            onToggleShift()
        }
        inputReceiver.onToggleMoreSymbols = { showMoreSymbols = !showMoreSymbols }
        inputReceiver.onModeSwitch = modeSwitch@{ target ->
            toolbarMenuOpen = false
            swipeDetector.onCancel()
            if (emojiSearchActive && target in listOf("number.english", "alpha")) {
                searchSymbols = target == "number.english"
                return@modeSwitch
            }
            emojiSearch = emojiSearch.close()
            when (target) {
                "number.chinese" -> {
                    previousPanelBeforeNumber = activePanel
                    symbolVariant = SymbolVariant.Chinese
                    activePanel = KeyboardPanel.Symbols
                }
                "number.english" -> {
                    previousPanelBeforeNumber = activePanel
                    symbolVariant = SymbolVariant.English
                    activePanel = KeyboardPanel.Symbols
                }
                "alpha" -> activePanel = KeyboardPanel.AlphaNum
                "quick" -> activePanel = KeyboardPanel.Quick
                "handwriting" -> activePanel = KeyboardPanel.Handwriting
            }
            onVisiblePanelChanged(activePanel.toInputMode())
            if (activePanel != KeyboardPanel.Symbols && activePanel != KeyboardPanel.NumPad) {
                onKeyboardInputModeSelected(activePanel.toInputMode())
            }
        }
        touchController.setHapticHandler { performKeyboardHaptic(hostView, keyboardHapticConfig) }
    }
    SideEffect {
        if (autofillView == null) {
            autofillBoundsInSurface = Rect.Zero
            autofillGestureRouter.reset()
        }
        if (!isHandwritingPanel) {
            handwritingBoundsInSurface = Rect.Zero
            handwritingGestureRouter.reset()
        }
    }
    DisposableEffect(touchController) {
        onDispose { touchController.dispose() }
    }
    val isAlphaPanel = activePanel == KeyboardPanel.AlphaNum || (emojiSearchActive && !searchSymbols)
    val isTextPanel = emojiSearchActive || activePanel == KeyboardPanel.AlphaNum ||
        activePanel == KeyboardPanel.Symbols ||
        activePanel == KeyboardPanel.NumPad ||
        activePanel == KeyboardPanel.Quick
    // Android exposes the IME dismiss/switch controls as a caption bar.
    // Union takes the maximum on each edge rather than double-counting bars.
    val systemPadding = WindowInsets.navigationBars
        .union(WindowInsets.captionBar)
        .union(WindowInsets.displayCutout)
        .asPaddingValues()
    val keyboardHeight = when {
        emojiSearchActive -> KeyboardUiDefaults.EmojiSearchSurfaceHeightDp.dp
        activePanel == KeyboardPanel.Emoji -> KeyboardUiDefaults.EmojiSurfaceHeightDp.dp
        activePanel == KeyboardPanel.Handwriting -> KeyboardUiDefaults.HandwritingSurfaceHeightDp.dp
        else -> KeyboardUiDefaults.KeyboardSurfaceHeightDp.dp
    }
    val isWritingPanel = isTextPanel || activePanel == KeyboardPanel.Handwriting
    val keyboardTopPadding =
        if (isWritingPanel) KeyboardUiDefaults.WritingTopPadding else 12.dp
    val keyboardBottomPadding = systemPadding.calculateBottomPadding()
    val keyboardVerticalArrangement =
        if (isWritingPanel) Arrangement.Top else Arrangement.SpaceBetween
    // Main Keyboard container with premium glassmorphic/charcoal aesthetics
    BoxWithConstraints(
        modifier = Modifier
            .fillMaxWidth()
            .height(keyboardHeight)
            .background(brush = keyboardColors.keyboardBackground)
            .onGloballyPositioned { coordinates ->
                keyboardSurfaceOriginInRoot = coordinates.boundsInRoot().topLeft
                keyRegistry.updateSurfaceCoordinates(coordinates)
            }
            .pointerInteropFilter { event ->
                val passToHandwriting = handwritingGestureRouter.shouldPassToCanvas(
                    handwritingPanelActive = activePanel == KeyboardPanel.Handwriting,
                    handwritingBounds = handwritingBoundsInSurface,
                    actionMasked = event.actionMasked,
                    x = event.x,
                    y = event.y,
                )
                val passToAutofill = autofillGestureRouter.shouldPassToAutofill(
                    autofillViewPresent = autofillView != null,
                    autofillBounds = autofillBoundsInSurface,
                    actionMasked = event.actionMasked,
                    x = event.x,
                    y = event.y,
                )
                if (shouldPassToEmojiPicker(
                        emojiPanelActive = activePanel == KeyboardPanel.Emoji,
                        emojiPickerBounds = emojiPickerBoundsInSurface,
                        x = event.x,
                        y = event.y
                    )
                    || passToAutofill
                    || passToHandwriting
                ) {
                    false
                } else {
                    touchController.onMotionEvent(event)
                }
            }
            .drawWithContent {
                drawContent()
                @Suppress("UNUSED_VARIABLE")
                val swipeFrame = swipeDetector.trailVersion
                val trail = swipeDetector.currentTrailOffsets()
                if (trail.size >= 2) {
                    drawSwipeTrail(trail, primaryColor)
                }
                if (debugTouchBounds) {
                    drawKeyboardDiagnostics(keyRegistry, touchController)
                }
            }
    ) {
        val availableWidth = (maxWidth - KeyboardHorizontalPadding * 2
            - systemPadding.calculateLeftPadding(androidx.compose.ui.unit.LayoutDirection.Ltr)
            - systemPadding.calculateRightPadding(androidx.compose.ui.unit.LayoutDirection.Ltr)).coerceAtLeast(1.dp)
        // Share the safe area below the toolbar equally across all four rows.
        val textRowHeight = (maxHeight - keyboardTopPadding - keyboardBottomPadding -
            if (emojiSearchActive) KeyboardUiDefaults.EmojiSearchPanelHeightDp.dp else KeyboardUiDefaults.ToolbarHeight) / 4
        val standardKeyTouchWidth =
            availableWidth / KeyboardUiDefaults.StandardRowUnits
        Box(
            modifier = Modifier
                .fillMaxSize()
                // Reserve the system-owned IME navigation area inside the surface.
                .padding(
                    start = KeyboardHorizontalPadding + systemPadding.calculateStartPadding(androidx.compose.ui.platform.LocalLayoutDirection.current),
                    end = KeyboardHorizontalPadding + systemPadding.calculateEndPadding(androidx.compose.ui.platform.LocalLayoutDirection.current),
                    top = keyboardTopPadding,
                    bottom = keyboardBottomPadding
                )
        ) {
            Column(
                modifier = Modifier.fillMaxSize(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = keyboardVerticalArrangement
            ) {
            if (toolbarVisible) {
                UnifiedKeyboardToolbar(
                    keyRegistry = keyRegistry,
                    keys = checkNotNull(toolbarKeys),
                    secondaryAction = toolbarState.secondaryAction,
                    candidates = activeCandidateList,
                    showHandwritingCandidates = isHandwritingPanel || activeCandidateList.isNotEmpty(),
                    voiceState = if (renderState.voiceEnabled) state else KeyboardUiState.Idle,
                    voiceEnabled = renderState.voiceEnabled,
                    volume = volume,
                    handwritingBusy = if (isHandwritingPanel) handwritingBusy else false,
                    handwritingError = if (isHandwritingPanel) handwritingFailure else null,
                    autofillView = autofillView,
                    clipboard = clipboard,
                    surfaceOriginInRoot = keyboardSurfaceOriginInRoot,
                    onAutofillBoundsChanged = { autofillBoundsInSurface = it },
                    handwritingCandidatePage = candidatePage,
                    onHandwritingCandidatePageChanged = { page ->
                        if (isHandwritingPanel && page != candidatePage) {
                            onHandwritingCandidatePageChanged()
                        }
                        candidatePage = page
                    },
                    toolbarMenuOpen = toolbarMenuOpen,
                    simplifiedOutput = renderState.simplifiedOutput,
                )
            }

            when (activePanel) {
                KeyboardPanel.Emoji -> {
                    EmojiPickerPanel(
                        modifier = Modifier
                            .fillMaxWidth()
                            .then(if (emojiSearchActive) Modifier.height(KeyboardUiDefaults.EmojiSearchPanelHeightDp.dp) else Modifier.weight(1f))
                            .onGloballyPositioned { coordinates ->
                                val bounds = coordinates.boundsInRoot()
                                emojiPickerBoundsInSurface = Rect(
                                    left = bounds.left - keyboardSurfaceOriginInRoot.x,
                                    top = bounds.top - keyboardSurfaceOriginInRoot.y,
                                    right = bounds.right - keyboardSurfaceOriginInRoot.x,
                                    bottom = bounds.bottom - keyboardSurfaceOriginInRoot.y
                                )
                            },
                        onEmojiPicked = onEmojiPicked,
                        onBackToKeyboard = {
                            activePanel = inputMode.toPanel()
                            onVisiblePanelChanged(inputMode)
                        },
                        onDelete = onDeleteSurroundingText,
                        search = emojiSearch,
                        onSearchChanged = { next ->
                            if (next.active && !emojiSearch.active) searchSymbols = false
                            emojiSearch = next
                        },
                    )
                    if (emojiSearchActive) {
                        if (searchSymbols) NumberPanel(
                            rowHeight = textRowHeight,
                            modifier = Modifier.fillMaxWidth().height(textRowHeight * 3),
                            variant = if (emojiSearchActive) SymbolVariant.English else punctuationVariant, keyRegistry = keyRegistry,
                            showMoreSymbols = showMoreSymbols, standardKeyTouchWidth = standardKeyTouchWidth,
                        ) else AlphaNumPanel(
                            rowHeight = textRowHeight,
                            modifier = Modifier.fillMaxWidth().height(textRowHeight * 3),
                            keyRegistry = keyRegistry, isUppercase = isUppercase,
                            isCapsLock = isCapsLock,
                            standardKeyTouchWidth = standardKeyTouchWidth,
                        )
                    }
                }
                KeyboardPanel.Symbols -> {
                    NumberPanel(
                        rowHeight = textRowHeight,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(textRowHeight * 3),
                        variant = punctuationVariant,
                        keyRegistry = keyRegistry,
                        showMoreSymbols = showMoreSymbols,
                        standardKeyTouchWidth = standardKeyTouchWidth,
                    )
                }
                KeyboardPanel.NumPad -> {
                    NumPadPanel(
                        rowHeight = textRowHeight,
                        action = action,
                        keyRegistry = keyRegistry,
                        variant = renderState.numPadVariant,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(textRowHeight * 4),
                    )
                }
                KeyboardPanel.AlphaNum -> {
                    AlphaNumPanel(
                        rowHeight = textRowHeight,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(textRowHeight * 3),
                        keyRegistry = keyRegistry,
                        isUppercase = isUppercase,
                        isCapsLock = isCapsLock,
                        standardKeyTouchWidth = standardKeyTouchWidth,
                    )
                }
                KeyboardPanel.Quick -> {
                    TableKeyboardPanel(
                        layout = activeTableSpec.layout,
                        rowHeight = textRowHeight,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(textRowHeight * 3),
                        keyRegistry = keyRegistry,
                        isUppercase = isUppercase,
                        isCapsLock = isCapsLock,
                        standardKeyTouchWidth = standardKeyTouchWidth,
                    )
                }
                KeyboardPanel.Handwriting -> {
                    HandwritingPanel(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                        sessionKey = handwritingSessionId,
                        onStrokeStarted = { startsNew ->
                            toolbarMenuOpen = false
                            onHandwritingStrokeStarted(startsNew)
                        },
                        onBoundsChanged = { bounds ->
                            handwritingBoundsInSurface = bounds.translate(
                                -keyboardSurfaceOriginInRoot.x,
                                -keyboardSurfaceOriginInRoot.y,
                            )
                        },
                        onStrokesChanged = onHandwritingChanged,
                    )
                }
            }

            if (isQuickPanel) {
                QuickBottomRow(
                    rowHeight = textRowHeight,
                    action = action,
                    keyRegistry = keyRegistry,
                    modeSwitchLabel = activeTableSpec.layout.bottomBar.modeSwitchLabel,
                    modeSwitchTarget = activeTableSpec.layout.bottomBar.modeSwitchTarget,
                    commaValue = if (renderState.chinesePunctuation != false) activeTableSpec.layout.bottomBar.commaValue else ",",
                    periodValue = if (renderState.chinesePunctuation != false) activeTableSpec.layout.bottomBar.periodValue else ".",
                    spaceLabel = activeTableSpec.layout.bottomBar.spaceLabel,
                    centerCjkPunctuation = activeTableSpec.layout.bottomBar.centerCjkPunctuation,
                )
            } else if (isAlphaPanel) {
                val emailRow = renderState.emailBottomRow && !emojiSearchActive
                AlphaNumBottomRow(
                    rowHeight = textRowHeight,
                    action = if (emojiSearchActive) KeyboardAction.Done else action,
                    keyRegistry = keyRegistry,
                    modeSwitchLabel = "?123",
                    modeSwitchTarget = "number.english",
                    commaValue = when {
                        emailRow -> "@"
                        renderState.chinesePunctuation == true && !emojiSearchActive -> "，"
                        else -> ","
                    },
                    periodValue = if (renderState.chinesePunctuation == true && !emojiSearchActive && !emailRow) "。" else "."
                )
            } else if (activePanel == KeyboardPanel.Symbols || (emojiSearchActive && searchSymbols)) {
                val backTarget = if (emojiSearchActive) "alpha" else when (previousPanelBeforeNumber) {
                    KeyboardPanel.Quick -> "quick"
                    KeyboardPanel.Handwriting -> "handwriting"
                    else -> "alpha"
                }
                val backLabel = if (emojiSearchActive) "ABC" else when (previousPanelBeforeNumber) {
                    KeyboardPanel.Quick -> activeTableSpec.shortLabel
                    KeyboardPanel.Handwriting -> "手寫"
                    else -> "ABC"
                }
                AlphaNumBottomRow(
                    rowHeight = textRowHeight,
                    action = if (emojiSearchActive) KeyboardAction.Done else action,
                    keyRegistry = keyRegistry,
                    modeSwitchLabel = backLabel,
                    modeSwitchTarget = backTarget,
                    commaValue = ",".toSymbolCommitValue(if (emojiSearchActive) SymbolVariant.English else punctuationVariant),
                    periodValue = ".".toSymbolCommitValue(if (emojiSearchActive) SymbolVariant.English else punctuationVariant)
                )
            } else if (activePanel != KeyboardPanel.Emoji && activePanel != KeyboardPanel.NumPad) {
                // Bottom Functional Keys Row (Space, Delete, Enter, Switch)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(KeyboardUiDefaults.RowHeight),
                    horizontalArrangement = Arrangement.spacedBy(
                        KeyboardUiDefaults.BottomRowKeySpacing
                    ),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    KeyVisual(
                        key = keyRegistry.key(
                            id = "bottom.mode.number",
                            data = KeyData(
                                keyId = "bottom.mode.number",
                                kind = KeyboardKeyKind.ModeSwitch,
                                text = "number.chinese",
                            ),
                            rowId = "bottom"
                        ),
                        keyRegistry = keyRegistry,
                        modifier = Modifier.weight(0.75f),
                        shape = RoundedCornerShape(8.dp),
                        pressedScale = 0.92f,
                        restingElevation = 2.dp,
                        verticalPadding = 8.dp,
                        utilityStyle = true,
                    ) {
                        ModeKeyLabel("?123")
                    }

                    // Space Key (morphs into "✓ <1st candidate>" while handwriting has a live match)
                    val handwritingConfirmCandidate = renderState.handwritingComposing
                        ?.takeIf { isHandwritingPanel && it.isNotEmpty() }
                    KeyVisual(
                        key = keyRegistry.key(
                            id = "bottom.space",
                            data = KeyData("bottom.space", KeyboardKeyKind.Space),
                            rowId = "bottom"
                        ),
                        keyRegistry = keyRegistry,
                        modifier = Modifier.weight(2.85f),
                        backgroundColor = if (handwritingConfirmCandidate != null) {
                            keyboardColors.voiceActiveContainer
                        } else {
                            Color.Unspecified
                        },
                        borderColor = if (handwritingConfirmCandidate != null) {
                            primaryColor.copy(alpha = 0.55f)
                        } else {
                            Color.Unspecified
                        },
                        shape = RoundedCornerShape(8.dp),
                        pressedScale = 0.92f,
                        restingElevation = 2.dp,
                        verticalPadding = 8.dp,
                        utilityStyle = true,
                        accessibilityDescription = handwritingConfirmCandidate?.let {
                            stringResource(R.string.keyboard_handwriting_confirm_candidate, it)
                        },
                    ) {
                        if (handwritingConfirmCandidate != null) {
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.padding(horizontal = 8.dp),
                            ) {
                                KeyboardActionIcon(
                                    action = KeyboardAction.Done,
                                    modifier = Modifier.size(16.dp),
                                    color = primaryColor,
                                )
                                Text(
                                    text = handwritingConfirmCandidate,
                                    color = keyboardColors.keyboardKeyOnSurface,
                                    style = keyboardTypography.keyboardModeSwitchKey.copy(
                                        fontSize = 18.sp,
                                        fontWeight = FontWeight.Medium,
                                    ),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        } else {
                            Text(
                                text = stringResource(R.string.keyboard_key_space),
                                color = textVariantColor,
                                style = keyboardTypography.keyboardSpaceKey
                            )
                        }
                    }

                    // Delete Key
                    KeyVisual(
                        key = keyRegistry.key(
                            id = "bottom.delete",
                            data = KeyData("bottom.delete", KeyboardKeyKind.Delete),
                            rowId = "bottom"
                        ),
                        keyRegistry = keyRegistry,
                        modifier = Modifier
                            .weight(KeyboardUiDefaults.StandardKeyWidthFactor),
                        shape = RoundedCornerShape(8.dp),
                        pressedScale = 0.92f,
                        restingElevation = 2.dp,
                        verticalPadding = 8.dp,
                        utilityStyle = true
                    ) {
                        BackspaceIcon(modifier = Modifier.size(20.dp), color = textVariantColor)
                    }

                    // Enter Key - filled accent so the primary commit action stands out.
                    KeyVisual(
                        key = keyRegistry.key(
                            id = "bottom.enter",
                            data = KeyData("bottom.enter", KeyboardKeyKind.Enter),
                            rowId = "bottom"
                        ),
                        keyRegistry = keyRegistry,
                        modifier = Modifier.weight(1.1f),
                        backgroundColor = primaryColor,
                        borderColor = primaryColor,
                        shape = RoundedCornerShape(8.dp),
                        pressedScale = 0.92f,
                        restingElevation = 2.dp,
                        verticalPadding = 8.dp,
                        utilityStyle = true
                    ) {
                        KeyboardActionIcon(
                            action = action,
                            modifier = Modifier.size(22.dp),
                            color = MaterialTheme.colorScheme.onPrimary,
                        )
                    }
                }
            }
            }
        }
    }
}

private enum class KeyboardPanel {
    Handwriting,
    Emoji,
    Symbols,
    NumPad,
    AlphaNum,
    Quick,
}

private fun KeyboardInputMode.toPanel(): KeyboardPanel =
    when (this) {
        KeyboardInputMode.Handwriting -> KeyboardPanel.Handwriting
        KeyboardInputMode.Number -> KeyboardPanel.NumPad
        KeyboardInputMode.AlphaNum -> KeyboardPanel.AlphaNum
        KeyboardInputMode.Quick -> KeyboardPanel.Quick
    }

private fun KeyboardPanel.toInputMode(): KeyboardInputMode =
    when (this) {
        KeyboardPanel.Handwriting, KeyboardPanel.Emoji -> KeyboardInputMode.Handwriting
        KeyboardPanel.Symbols, KeyboardPanel.NumPad -> KeyboardInputMode.Number
        KeyboardPanel.AlphaNum -> KeyboardInputMode.AlphaNum
        KeyboardPanel.Quick -> KeyboardInputMode.Quick
    }

private fun mergeDistinctCandidates(
    primary: List<com.madeinhk.cantonesevoicekeyboard.hwr.HandwritingCandidate>,
    secondary: List<com.madeinhk.cantonesevoicekeyboard.hwr.HandwritingCandidate>,
): List<com.madeinhk.cantonesevoicekeyboard.hwr.HandwritingCandidate> {
    if (primary.isEmpty()) return secondary
    if (secondary.isEmpty()) return primary
    return (primary + secondary)
        .distinctBy { it.text }
        .mapIndexed { index, candidate -> candidate.copy(rank = index) }
}
