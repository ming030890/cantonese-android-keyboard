package com.madeinhk.cantonesevoicekeyboard.ui.keyboard

import com.madeinhk.cantonesevoicekeyboard.ime.QuickMethodSpec

/**
 * Translates semantic virtual-button events into host callbacks.
 *
 * Coordinate lookup and pointer state deliberately stop before this boundary.
 */
internal class KeyboardScreenInputReceiver : KeyboardInputReceiver {
    var onTouchEvidence: (com.madeinhk.cantonesevoicekeyboard.english.EnglishTouchEvidence?) -> Unit = {}
    var onCommitText: (String) -> Unit = {}
    var onDelete: () -> Unit = {}
    var onSendSpace: () -> Unit = {}
    var onSendEnter: () -> Unit = {}
    var onToggleRecording: () -> Unit = {}
    var onOpenSettings: () -> Unit = {}
    var onToggleToolbarMenu: () -> Unit = {}
    var onToggleSimplifiedOutput: () -> Unit = {}
    var onPasteClipboard: () -> Unit = {}
    var onCandidateTapped: (String) -> Unit = {}
    var onCandidatePrevious: () -> Unit = {}
    var onCandidateNext: () -> Unit = {}
    var onOpenEmoji: () -> Unit = {}
    var onToggleUppercase: () -> Unit = {}
    var onToggleMoreSymbols: () -> Unit = {}
    var onModeSwitch: (String) -> Unit = {}
    var onInterruptVoice: () -> Unit = {}

    override fun onKeyDown(data: KeyData) {
        if (data.kind != KeyboardKeyKind.Record && data.kind != KeyboardKeyKind.Utility) {
            onInterruptVoice()
        }
        if (data.kind == KeyboardKeyKind.Delete) onDelete()
    }

    override fun onKeyUp(data: KeyData) {
        when (data.kind) {
            KeyboardKeyKind.Text -> data.text?.let(onCommitText)
            KeyboardKeyKind.Space -> onSendSpace()
            KeyboardKeyKind.Enter -> onSendEnter()
            KeyboardKeyKind.Shift -> onToggleUppercase()
            KeyboardKeyKind.ModeSwitch -> onModeSwitch(data.text.orEmpty())
            KeyboardKeyKind.SymbolMore -> onToggleMoreSymbols()
            KeyboardKeyKind.Emoji -> onOpenEmoji()
            KeyboardKeyKind.Settings -> onOpenSettings()
            KeyboardKeyKind.ToolbarMenu -> onToggleToolbarMenu()
            KeyboardKeyKind.ToggleScript -> onToggleSimplifiedOutput()
            KeyboardKeyKind.Candidate -> data.text?.let(onCandidateTapped)
            KeyboardKeyKind.CandidatePrevious -> onCandidatePrevious()
            KeyboardKeyKind.CandidateNext -> onCandidateNext()
            KeyboardKeyKind.Clipboard -> onPasteClipboard()
            KeyboardKeyKind.Record -> onToggleRecording()
            KeyboardKeyKind.Delete,
            KeyboardKeyKind.Utility,
            -> Unit
        }
    }

    override fun onKeyUp(data: KeyData, touch: com.madeinhk.cantonesevoicekeyboard.english.EnglishTouchEvidence?) {
        onTouchEvidence(touch)
        onKeyUp(data)
        onTouchEvidence(null)
    }

    override fun onKeyCancel(data: KeyData) = Unit

    override fun onKeyRepeat(data: KeyData) {
        if (data.kind == KeyboardKeyKind.Delete) onDelete()
    }
}

/** Shared by the live screen and sequence tests so text routing cannot diverge. */
internal fun dispatchKeyboardText(
    mode: KeyboardInputMode,
    text: String,
    onQuickKey: (String) -> Unit,
    onCommitText: (String) -> Unit,
    acceptsTableKey: (String) -> Boolean = QuickMethodSpec::acceptsKey,
) {
    if (mode == KeyboardInputMode.Quick && acceptsTableKey(text)) onQuickKey(text)
    else onCommitText(text)
}
