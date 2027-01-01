package com.madeinhk.cantonesevoicekeyboard.ui.keyboard

import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.madeinhk.cantonesevoicekeyboard.KeyboardUiState
import com.madeinhk.cantonesevoicekeyboard.R
import com.madeinhk.cantonesevoicekeyboard.hwr.HandwritingCandidate
import com.madeinhk.cantonesevoicekeyboard.theme.BrandColors
import com.madeinhk.cantonesevoicekeyboard.theme.BrandTheme
import com.madeinhk.cantonesevoicekeyboard.theme.KeyboardStatusTextStyle

@Composable
internal fun UnifiedKeyboardToolbar(
    keyRegistry: KeyboardKeyRegistry,
    keys: TextToolbarKeys,
    secondaryAction: ToolbarSecondaryAction?,
    candidates: List<HandwritingCandidate>,
    showHandwritingCandidates: Boolean,
    voiceState: KeyboardUiState,
    voiceEnabled: Boolean = true,
    volume: Float,
    handwritingBusy: Boolean,
    handwritingError: String?,
    autofillView: View?,
    clipboard: ClipboardSuggestion?,
    surfaceOriginInRoot: Offset,
    onAutofillBoundsChanged: (Rect) -> Unit,
    handwritingCandidatePage: Int,
    onHandwritingCandidatePageChanged: (Int) -> Unit,
    toolbarMenuOpen: Boolean = false,
    simplifiedOutput: Boolean = false,
    surfaceEngine: ToolbarSurfaceEngine = DefaultToolbarSurfaceEngine,
) {
    val keyboardColors = BrandTheme.colors
    val toolbarContext = ToolbarContext(
        voice = voiceState,
        toolbarMenuOpen = toolbarMenuOpen,
        secondaryAction = secondaryAction,
        hasCandidates = showHandwritingCandidates && candidates.isNotEmpty(),
        handwritingError = handwritingError.takeIf { showHandwritingCandidates },
        handwritingBusy = showHandwritingCandidates && handwritingBusy,
        simplifiedOutput = simplifiedOutput,
    )
    val content = surfaceEngine.resolve(toolbarContext)
    val candidatesVisible = content == KeyboardToolbarContent.Candidates
    val showMenuPills = surfaceEngine.showsIdleActions(toolbarContext)
    val showCloseChevron = surfaceEngine.showsCloseChevron(toolbarContext)
    val registeredIdleActions = surfaceEngine.idleActions(toolbarContext)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(KeyboardUiDefaults.ToolbarHeight)
            .padding(horizontal = KeyboardUiDefaults.KeyboardHorizontalPadding),
        horizontalArrangement = Arrangement.spacedBy(KeyboardUiDefaults.ToolbarIconSpacing),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ToolbarMenuToggleVisual(
            key = keys.menu,
            keyRegistry = keyRegistry,
            expanded = showCloseChevron,
            showActiveDot = simplifiedOutput && !showMenuPills,
        )
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight(),
            contentAlignment = Alignment.Center,
        ) {
            when {
                voiceState == KeyboardUiState.Recording -> VoiceToolbarStatus(
                    label = stringResource(R.string.keyboard_status_recording),
                    mood = TurtleVoiceMood.Listening,
                )
                voiceState == KeyboardUiState.Transcribing -> VoiceToolbarStatus(
                    label = stringResource(R.string.keyboard_status_transcribing),
                    mood = TurtleVoiceMood.Thinking,
                )
                voiceState == KeyboardUiState.LoadingModel -> VoiceToolbarStatus(
                    label = stringResource(R.string.keyboard_status_loading_model),
                    mood = TurtleVoiceMood.Sleeping,
                )
                voiceState is KeyboardUiState.ModelNotReady -> {
                    ToolbarStatusText(voiceState.message, keyboardColors.keyboardKeyOnSurface)
                }
                voiceState is KeyboardUiState.Error -> {
                    ToolbarStatusText(voiceState.message, keyboardColors.keyboardKeyOnSurface)
                }
                showMenuPills -> ToolbarExpandedMenu(
                    actions = registeredIdleActions,
                    keys = keys,
                    keyRegistry = keyRegistry,
                    simplifiedOutput = simplifiedOutput,
                )
                content == KeyboardToolbarContent.HandwritingError -> {
                    ToolbarStatusText(checkNotNull(handwritingError), MaterialTheme.colorScheme.error)
                }
                content == KeyboardToolbarContent.Autofill -> {
                    val providerView = checkNotNull(autofillView)
                    if (LocalInspectionMode.current) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .clip(RoundedCornerShape(8.dp))
                                .background(MaterialTheme.colorScheme.surface),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = stringResource(R.string.keyboard_toolbar_autofill),
                                color = keyboardColors.keyboardKeyOnSurface,
                                style = KeyboardStatusTextStyle,
                                fontWeight = FontWeight.Medium,
                            )
                        }
                    } else {
                        AndroidView(
                            modifier = Modifier
                                .fillMaxSize()
                                .clip(RoundedCornerShape(8.dp))
                                .onGloballyPositioned { coordinates ->
                                    val bounds = coordinates.boundsInRoot()
                                    onAutofillBoundsChanged(
                                        Rect(
                                            left = bounds.left - surfaceOriginInRoot.x,
                                            top = bounds.top - surfaceOriginInRoot.y,
                                            right = bounds.right - surfaceOriginInRoot.x,
                                            bottom = bounds.bottom - surfaceOriginInRoot.y,
                                        ),
                                    )
                                },
                            factory = { context -> FrameLayout(context) },
                            update = { container ->
                                if (container.childCount != 1 || container.getChildAt(0) !== providerView) {
                                    container.removeAllViews()
                                    (providerView.parent as? ViewGroup)?.removeView(providerView)
                                    container.addView(
                                        providerView,
                                        FrameLayout.LayoutParams(
                                            ViewGroup.LayoutParams.MATCH_PARENT,
                                            ViewGroup.LayoutParams.MATCH_PARENT,
                                        ),
                                    )
                                }
                            },
                            onRelease = { container ->
                                container.removeAllViews()
                            },
                        )
                    }
                }
                candidatesVisible -> HandwritingCandidateStrip(
                    candidates = candidates,
                    keys = keys,
                    keyRegistry = keyRegistry,
                    page = handwritingCandidatePage,
                    onPageChanged = onHandwritingCandidatePageChanged,
                )
                content == KeyboardToolbarContent.Clipboard -> ClipboardToolbarChip(
                    key = keys.clipboard,
                    keyRegistry = keyRegistry,
                    clipboard = checkNotNull(clipboard),
                    keyboardColors = keyboardColors,
                )
                content == KeyboardToolbarContent.Recognizing -> ToolbarStatusText(
                    stringResource(R.string.keyboard_status_recognizing),
                    keyboardColors.keyboardKeyOnSurface,
                )
            }
        }
        if (voiceEnabled) VoiceToolbarVisual(
            volume = volume,
            state = voiceState,
            key = keys.voice,
            keyRegistry = keyRegistry,
            accessibilityDescription = stringResource(
                if ((voiceState as? KeyboardUiState.Error)?.canRetryModelDownload == true)
                    R.string.keyboard_model_retry else R.string.keyboard_toolbar_voice,
            ),
        )
    }
}

@Composable
private fun ToolbarStatusText(text: String, color: Color) {
    Text(
        text = text,
        color = color,
        style = KeyboardStatusTextStyle,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        textAlign = TextAlign.Center,
    )
}

@Composable
private fun VoiceToolbarStatus(
    label: String,
    mood: TurtleVoiceMood,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        TurtleVoiceStatusFace(
            mood = mood,
            modifier = Modifier.size(24.dp),
        )
        Spacer(modifier = Modifier.width(6.dp))
        ToolbarStatusText(label, BrandTheme.colors.keyboardKeyOnSurface)
    }
}

@Composable
private fun VoiceToolbarVisual(
    volume: Float,
    state: KeyboardUiState,
    key: KeyModel,
    keyRegistry: KeyboardKeyRegistry,
    accessibilityDescription: String,
) {
    val keyboardColors = BrandTheme.colors
    ToolbarIconVisual(
        key = key,
        keyRegistry = keyRegistry,
        accessibilityDescription = accessibilityDescription,
    ) {
        when (state) {
            KeyboardUiState.LoadingModel,
            KeyboardUiState.Transcribing,
            -> Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .background(keyboardColors.voiceActiveContainer),
                contentAlignment = Alignment.Center,
            ) {
                CircularProgressIndicator(
                    modifier = Modifier.size(22.dp),
                    color = keyboardColors.voiceActive,
                    strokeWidth = 2.5.dp,
                )
            }
            KeyboardUiState.Recording -> RecordingToolbarIcon(
                volume = volume,
                backgroundColor = keyboardColors.voiceActive,
                pulseColor = keyboardColors.voiceActivePulse,
                iconColor = keyboardColors.voiceOnActive,
            )
            is KeyboardUiState.Error -> Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .background(Color.Transparent),
                contentAlignment = Alignment.Center,
            ) {
                if (state.canRetryModelDownload) {
                    Text(
                        text = stringResource(R.string.keyboard_model_retry),
                        color = MaterialTheme.colorScheme.primary,
                        style = KeyboardStatusTextStyle,
                        fontWeight = FontWeight.Medium,
                    )
                } else {
                    MicIcon(
                        modifier = Modifier.size(KeyboardUiDefaults.ToolbarIconSize),
                        color = keyboardColors.keyboardKeyOnSurface,
                    )
                }
            }
            is KeyboardUiState.ModelNotReady,
            KeyboardUiState.Idle -> Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .background(keyboardColors.keyboardKeySurface),
                contentAlignment = Alignment.Center,
            ) {
                MicIcon(
                    modifier = Modifier.size(20.dp),
                    color = keyboardColors.keyboardKeyOnSurface,
                )
            }
        }
    }
}

@Composable
private fun RecordingToolbarIcon(
    volume: Float,
    backgroundColor: Color,
    pulseColor: Color,
    iconColor: Color,
) {
    val transition = rememberInfiniteTransition(label = "toolbarRecordingPulse")
    val rotation by transition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(tween(2400, easing = LinearEasing)),
        label = "listeningRingRotation",
    )
    val pulse by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 900, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "toolbarRecordingPulseProgress",
    )

    Box(
        modifier = Modifier
            .size(44.dp)
            .drawBehind {
                drawCircle(
                    color = pulseColor.copy(alpha = pulseColor.alpha * (1f - pulse)),
                    radius = (16.dp + 5.dp * pulse).toPx(),
                )
                rotate(rotation) {
                    drawCircle(
                        brush = Brush.sweepGradient(listOf(
                            Color(0xFF4285F4), Color(0xFF34A853),
                            Color(0xFFFBBC05), Color(0xFFEA4335), Color(0xFF4285F4),
                        )),
                        radius = (19.dp + pulse.dp).toPx(),
                        style = Stroke(width = 2.dp.toPx()),
                    )
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .size(32.dp)
                .scale(1f + 0.10f * pulse + 0.06f * volume.coerceIn(0f, 1f))
                .clip(CircleShape)
                .background(backgroundColor),
            contentAlignment = Alignment.Center,
        ) {
            MicIcon(modifier = Modifier.size(20.dp), color = iconColor)
        }
    }
}

@Composable
private fun ToolbarMenuToggleVisual(
    key: KeyModel,
    keyRegistry: KeyboardKeyRegistry,
    expanded: Boolean,
    showActiveDot: Boolean,
    modifier: Modifier = Modifier,
) {
    val keyboardColors = BrandTheme.colors
    val primaryColor = MaterialTheme.colorScheme.primary
    ToolbarIconVisual(
        modifier = modifier,
        key = key,
        keyRegistry = keyRegistry,
        accessibilityDescription = stringResource(
            if (expanded) R.string.keyboard_toolbar_menu_close else R.string.keyboard_toolbar_menu,
        ),
    ) {
        Box(contentAlignment = Alignment.Center) {
            if (expanded) {
                CandidateChevronIcon(
                    pointsForward = false,
                    modifier = Modifier.size(20.dp),
                    color = keyboardColors.keyboardKeyOnSurface,
                )
            } else {
                ToolbarMenuIcon(
                    modifier = Modifier.size(KeyboardUiDefaults.ToolbarSettingsIconSize),
                    color = keyboardColors.keyboardKeyOnSurface,
                )
                if (showActiveDot) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .offset(x = 4.dp, y = (-3).dp)
                            .size(6.dp)
                            .clip(CircleShape)
                            .background(primaryColor),
                    )
                }
            }
        }
    }
}

@Composable
private fun ToolbarExpandedMenu(
    actions: List<ToolbarIdleActionSpec>,
    keys: TextToolbarKeys,
    keyRegistry: KeyboardKeyRegistry,
    simplifiedOutput: Boolean,
) {
    Row(
        modifier = Modifier
            .widthIn(max = 264.dp)
            .fillMaxWidth()
            .fillMaxHeight(),
        horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        actions.forEach { action ->
            when (action.kind) {
                ToolbarIdleActionKind.ScriptToggle -> ToolbarScriptTogglePill(
                    key = keys.toggleScript,
                    keyRegistry = keyRegistry,
                    simplifiedOutput = simplifiedOutput,
                    modifier = Modifier.weight(1f),
                )
                ToolbarIdleActionKind.Settings -> ToolbarSettingsPill(
                    key = keys.settings,
                    keyRegistry = keyRegistry,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
private fun ToolbarScriptTogglePill(
    key: KeyModel,
    keyRegistry: KeyboardKeyRegistry,
    simplifiedOutput: Boolean,
    modifier: Modifier = Modifier,
) {
    val keyboardColors = BrandTheme.colors
    val primaryColor = MaterialTheme.colorScheme.primary
    val activeColor = if (simplifiedOutput) primaryColor else keyboardColors.keyboardKeyOnSurface
    val mutedColor = keyboardColors.keyboardKeyOnSurface.copy(alpha = if (simplifiedOutput) 0.62f else 0.42f)
    val accessibilityDescription = stringResource(
        if (simplifiedOutput) R.string.keyboard_toolbar_script_simplified
        else R.string.keyboard_toolbar_script_traditional,
    )
    KeyVisual(
        modifier = modifier
            .height(36.dp)
            .semantics { contentDescription = accessibilityDescription },
        key = key,
        keyRegistry = keyRegistry,
        accessibilityDescription = accessibilityDescription,
        backgroundColor = if (simplifiedOutput) keyboardColors.voiceActiveContainer else keyboardColors.keyboardKeySurface,
        borderColor = if (simplifiedOutput) primaryColor.copy(alpha = 0.45f) else Color.Unspecified,
        shape = RoundedCornerShape(percent = 50),
        restingElevation = 0.dp,
        pressedScale = 0.96f,
        horizontalInset = 0.dp,
        verticalInset = 1.dp,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "繁",
                color = if (!simplifiedOutput) activeColor else mutedColor,
                fontSize = 15.sp,
                fontWeight = if (!simplifiedOutput) FontWeight.Bold else FontWeight.Normal,
                maxLines = 1,
            )
            Text(
                text = "/",
                color = mutedColor,
                fontSize = 13.sp,
                maxLines = 1,
            )
            Text(
                text = "简",
                color = if (simplifiedOutput) activeColor else mutedColor,
                fontSize = 15.sp,
                fontWeight = if (simplifiedOutput) FontWeight.Bold else FontWeight.Normal,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun ToolbarSettingsPill(
    key: KeyModel,
    keyRegistry: KeyboardKeyRegistry,
    modifier: Modifier = Modifier,
) {
    val keyboardColors = BrandTheme.colors
    val label = stringResource(R.string.keyboard_toolbar_settings)
    KeyVisual(
        modifier = modifier
            .height(36.dp)
            .semantics { contentDescription = label },
        key = key,
        keyRegistry = keyRegistry,
        accessibilityDescription = label,
        backgroundColor = keyboardColors.keyboardKeySurface,
        shape = RoundedCornerShape(percent = 50),
        restingElevation = 0.dp,
        pressedScale = 0.96f,
        horizontalInset = 0.dp,
        verticalInset = 1.dp,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SettingsIcon(
                modifier = Modifier.size(18.dp),
                color = keyboardColors.keyboardKeyOnSurface,
            )
            Text(
                text = label,
                color = keyboardColors.keyboardKeyOnSurface,
                style = KeyboardStatusTextStyle,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
internal fun ClipboardToolbarChip(
    key: KeyModel,
    keyRegistry: KeyboardKeyRegistry,
    clipboard: ClipboardSuggestion,
    keyboardColors: BrandColors,
    modifier: Modifier = Modifier,
    thumbnail: ImageBitmap? = rememberClipboardThumbnail(clipboard),
) {
    val description = when {
        clipboard.isSensitive -> stringResource(R.string.keyboard_toolbar_paste)
        clipboard.isImage -> stringResource(R.string.keyboard_toolbar_paste_image)
        else -> stringResource(
            R.string.keyboard_toolbar_clipboard_preview,
            clipboard.preview.orEmpty(),
        )
    }
    val chipWidth = when {
        clipboard.isSensitive -> 132.dp
        clipboard.isImage -> 140.dp
        else -> 220.dp
    }
    ToolbarChipVisual(
        key = key,
        keyRegistry = keyRegistry,
        accessibilityDescription = description,
        modifier = modifier.width(chipWidth),
    ) {
        if (clipboard.isImage && !clipboard.isSensitive && thumbnail != null) {
            Image(
                bitmap = thumbnail,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.size(32.dp).clip(RoundedCornerShape(6.dp)),
            )
        } else if (clipboard.isImage) {
            ImageIcon(
                modifier = Modifier.size(20.dp),
                color = keyboardColors.keyboardKeyOnSurface,
            )
        } else {
            ClipboardIcon(
                modifier = Modifier.size(20.dp),
                color = keyboardColors.keyboardKeyOnSurface,
            )
        }
        Spacer(modifier = Modifier.width(8.dp))
        Text(
            text = when {
                clipboard.isSensitive -> stringResource(R.string.keyboard_toolbar_paste)
                clipboard.isImage -> stringResource(R.string.keyboard_toolbar_paste_image)
                else -> clipboard.preview.orEmpty()
            },
            color = keyboardColors.keyboardKeyOnSurface,
            style = KeyboardStatusTextStyle,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.widthIn(max = 160.dp),
        )
    }
}

@Composable
private fun ToolbarChipVisual(
    modifier: Modifier,
    key: KeyModel,
    keyRegistry: KeyboardKeyRegistry,
    accessibilityDescription: String,
    content: @Composable RowScope.() -> Unit,
) {
    KeyVisual(
        modifier = modifier
            .height(44.dp)
            .semantics { contentDescription = accessibilityDescription },
        key = key,
        keyRegistry = keyRegistry,
        accessibilityDescription = accessibilityDescription,
        backgroundColor = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(percent = 50),
        restingElevation = 0.dp,
        pressedScale = 0.98f,
        horizontalInset = 0.dp,
        verticalInset = 2.dp,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
            content = content,
        )
    }
}
