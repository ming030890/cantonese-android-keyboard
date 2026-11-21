package com.madeinhk.cantonesevoicekeyboard

import android.content.Context
import android.net.Uri

/** Prompted handwriting sync is only wired in debug builds with INTERNAL_TOOLS = true. */
@Suppress("UNUSED_PARAMETER")
internal object PromptedHandwritingSync {
    fun enqueue(context: Context) = Unit

    suspend fun syncPending(context: Context, treeUri: Uri): PromptedSyncResult =
        error("Prompted handwriting sync is available only in debug builds")
}
