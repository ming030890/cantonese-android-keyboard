package com.madeinhk.cantonesevoicekeyboard.ui.keyboard

import com.madeinhk.cantonesevoicekeyboard.KeyboardUiState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ToolbarSurfaceEngineTest {
    @Test
    fun resolvesConflictsByExplicitPriorityOrder() {
        val engine = DefaultToolbarSurfaceEngine

        // Voice beats everything (even explicit menu + autofill + candidates)
        assertEquals(
            KeyboardToolbarContent.VoiceStatus,
            engine.resolve(
                ToolbarContext(
                    voice = KeyboardUiState.Recording,
                    toolbarMenuOpen = true,
                    secondaryAction = ToolbarSecondaryAction.Autofill,
                    hasCandidates = true,
                    handwritingError = "err",
                ),
            ),
        )

        // Explicit menu beats autofill, clipboard, and candidates
        val menuOverCandidates = ToolbarContext(
            toolbarMenuOpen = true,
            secondaryAction = ToolbarSecondaryAction.Clipboard,
            hasCandidates = true,
        )
        assertEquals(KeyboardToolbarContent.Menu, engine.resolve(menuOverCandidates))
        assertTrue(engine.showsIdleActions(menuOverCandidates))
        assertTrue(engine.showsCloseChevron(menuOverCandidates))

        // Autofill beats candidates; Clipboard beats candidates
        assertEquals(
            KeyboardToolbarContent.Autofill,
            engine.resolve(ToolbarContext(secondaryAction = ToolbarSecondaryAction.Autofill, hasCandidates = true)),
        )
        assertEquals(
            KeyboardToolbarContent.Clipboard,
            engine.resolve(ToolbarContext(secondaryAction = ToolbarSecondaryAction.Clipboard, hasCandidates = true)),
        )

        // Empty context falls back to idle actions without a close chevron
        val idle = ToolbarContext()
        assertEquals(KeyboardToolbarContent.Empty, engine.resolve(idle))
        assertTrue(engine.showsIdleActions(idle))
        assertFalse(engine.showsCloseChevron(idle))
    }

    @Test
    fun supportsRegisteringCustomProvidersAndFilteringIdleActions() {
        val customProvider = object : ToolbarSurfaceProvider {
            override val id = "custom_banner"
            override val priority = ToolbarPriority.CLIPBOARD - 5
            override val content = KeyboardToolbarContent.HandwritingError
            override fun isTriggered(context: ToolbarContext): Boolean = context.simplifiedOutput
        }
        val engine = DefaultToolbarSurfaceEngine
            .withProvider(customProvider)
            .withIdleAction(
                ToolbarIdleActionSpec(
                    id = "script_toggle",
                    kind = ToolbarIdleActionKind.ScriptToggle,
                    order = 10,
                    isAvailable = { !it.handwritingBusy },
                ),
            )

        // Custom provider wins over clipboard when triggered
        assertEquals(
            KeyboardToolbarContent.HandwritingError,
            engine.resolve(
                ToolbarContext(
                    secondaryAction = ToolbarSecondaryAction.Clipboard,
                    simplifiedOutput = true,
                ),
            ),
        )
        // Idle action filter dynamically hides script_toggle when handwritingBusy
        assertEquals(
            listOf("settings"),
            engine.idleActions(ToolbarContext(handwritingBusy = true)).map { it.id },
        )
        assertEquals(
            listOf("script_toggle", "settings"),
            engine.idleActions(ToolbarContext(handwritingBusy = false)).map { it.id },
        )
    }
}
