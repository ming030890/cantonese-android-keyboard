package com.madeinhk.cantonesevoicekeyboard.ui.keyboard

import com.madeinhk.cantonesevoicekeyboard.KeyboardUiState

/**
 * Snapshot of all signals evaluated by registered [ToolbarSurfaceProvider]s
 * and [ToolbarIdleActionSpec]s to decide what owns the middle toolbar strip.
 */
internal data class ToolbarContext(
    val voice: KeyboardUiState = KeyboardUiState.Idle,
    val toolbarMenuOpen: Boolean = false,
    val secondaryAction: ToolbarSecondaryAction? = null,
    val hasCandidates: Boolean = false,
    val handwritingError: String? = null,
    val handwritingBusy: Boolean = false,
    val simplifiedOutput: Boolean = false,
)

/** Explicit priority bands (lower number = higher priority). */
internal object ToolbarPriority {
    const val VOICE_STATUS = 10
    const val EXPLICIT_MENU = 20
    const val HANDWRITING_ERROR = 30
    const val AUTOFILL = 40
    const val CLIPBOARD = 50
    const val CANDIDATES = 60
    const val RECOGNIZING = 70
    const val IDLE_BAR = 100
}

/**
 * A feature that competes for the middle toolbar slot.
 * Each feature declares its own [priority] and [isTriggered] condition.
 */
internal interface ToolbarSurfaceProvider {
    val id: String
    val priority: Int
    val content: KeyboardToolbarContent
    fun isTriggered(context: ToolbarContext): Boolean
}

/** Built-in action kinds that can register into the idle / expanded toolbar bar. */
internal enum class ToolbarIdleActionKind {
    ScriptToggle,
    Settings,
}

/**
 * A feature registered to appear in the idle / expanded toolbar bar.
 * [isAvailable] lets a feature opt in/out dynamically based on [ToolbarContext].
 */
internal data class ToolbarIdleActionSpec(
    val id: String,
    val kind: ToolbarIdleActionKind,
    val order: Int,
    val isAvailable: (ToolbarContext) -> Boolean = { true },
)

/**
 * Pluggable arbitration engine for the keyboard toolbar strip.
 *
 * Features register either as competing [ToolbarSurfaceProvider]s (deciding which
 * mode owns the strip when multiple triggers are active simultaneously) or as
 * [ToolbarIdleActionSpec]s shown when the bar is idle or explicitly expanded via `⊞`.
 */
internal class ToolbarSurfaceEngine(
    providers: List<ToolbarSurfaceProvider>,
    idleActions: List<ToolbarIdleActionSpec>,
) {
    private val sortedProviders: List<ToolbarSurfaceProvider> =
        providers.sortedBy { it.priority }
    private val sortedIdleActions: List<ToolbarIdleActionSpec> =
        idleActions.sortedBy { it.order }

    /** Resolves the highest-priority triggered surface (ignoring explicit `⊞` menu override). */
    fun resolveUnderlying(context: ToolbarContext): KeyboardToolbarContent =
        sortedProviders
            .firstOrNull { it.priority != ToolbarPriority.EXPLICIT_MENU && it.isTriggered(context) }
            ?.content
            ?: KeyboardToolbarContent.Empty

    /** Resolves the winning surface for [context], including explicit `⊞` menu override. */
    fun resolve(context: ToolbarContext): KeyboardToolbarContent =
        sortedProviders
            .firstOrNull { it.isTriggered(context) }
            ?.content
            ?: KeyboardToolbarContent.Empty

    /** True when the idle/menu action pills should be rendered in the middle strip. */
    fun showsIdleActions(context: ToolbarContext): Boolean =
        when (resolve(context)) {
            KeyboardToolbarContent.Menu,
            KeyboardToolbarContent.Empty,
            -> true
            else -> false
        }

    /** True when the far-left `⊞` should flip to `<` (there is underlying content to return to). */
    fun showsCloseChevron(context: ToolbarContext): Boolean =
        context.toolbarMenuOpen &&
            resolve(context) == KeyboardToolbarContent.Menu &&
            resolveUnderlying(context) != KeyboardToolbarContent.Empty

    /** Returns the registered idle/menu actions eligible for [context], in display order. */
    fun idleActions(context: ToolbarContext): List<ToolbarIdleActionSpec> =
        sortedIdleActions.filter { it.isAvailable(context) }

    fun withProvider(provider: ToolbarSurfaceProvider): ToolbarSurfaceEngine =
        ToolbarSurfaceEngine(
            providers = sortedProviders.filterNot { it.id == provider.id } + provider,
            idleActions = sortedIdleActions,
        )

    fun withIdleAction(action: ToolbarIdleActionSpec): ToolbarSurfaceEngine =
        ToolbarSurfaceEngine(
            providers = sortedProviders,
            idleActions = sortedIdleActions.filterNot { it.id == action.id } + action,
        )
}

private class LambdaSurfaceProvider(
    override val id: String,
    override val priority: Int,
    override val content: KeyboardToolbarContent,
    private val predicate: (ToolbarContext) -> Boolean,
) : ToolbarSurfaceProvider {
    override fun isTriggered(context: ToolbarContext): Boolean = predicate(context)
}

/** Default production registry of toolbar surface providers and idle bar actions. */
internal val DefaultToolbarSurfaceEngine: ToolbarSurfaceEngine = ToolbarSurfaceEngine(
    providers = listOf(
        LambdaSurfaceProvider(
            id = "voice_status",
            priority = ToolbarPriority.VOICE_STATUS,
            content = KeyboardToolbarContent.VoiceStatus,
        ) { it.voice != KeyboardUiState.Idle },
        LambdaSurfaceProvider(
            id = "explicit_menu",
            priority = ToolbarPriority.EXPLICIT_MENU,
            content = KeyboardToolbarContent.Menu,
        ) { it.toolbarMenuOpen },
        LambdaSurfaceProvider(
            id = "handwriting_error",
            priority = ToolbarPriority.HANDWRITING_ERROR,
            content = KeyboardToolbarContent.HandwritingError,
        ) { it.handwritingError != null },
        LambdaSurfaceProvider(
            id = "autofill",
            priority = ToolbarPriority.AUTOFILL,
            content = KeyboardToolbarContent.Autofill,
        ) { it.secondaryAction == ToolbarSecondaryAction.Autofill },
        LambdaSurfaceProvider(
            id = "clipboard",
            priority = ToolbarPriority.CLIPBOARD,
            content = KeyboardToolbarContent.Clipboard,
        ) { it.secondaryAction == ToolbarSecondaryAction.Clipboard },
        LambdaSurfaceProvider(
            id = "candidates",
            priority = ToolbarPriority.CANDIDATES,
            content = KeyboardToolbarContent.Candidates,
        ) { it.hasCandidates },
        LambdaSurfaceProvider(
            id = "recognizing",
            priority = ToolbarPriority.RECOGNIZING,
            content = KeyboardToolbarContent.Recognizing,
        ) { it.handwritingBusy },
    ),
    idleActions = listOf(
        ToolbarIdleActionSpec(
            id = "script_toggle",
            kind = ToolbarIdleActionKind.ScriptToggle,
            order = 10,
        ),
        ToolbarIdleActionSpec(
            id = "settings",
            kind = ToolbarIdleActionKind.Settings,
            order = 20,
        ),
    ),
)
