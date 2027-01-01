package com.madeinhk.cantonesevoicekeyboard.opencc

import android.content.Context
import android.util.Log

/** Bidirectional HK Traditional <-> Simplified Chinese script converter backed by anotheropencc. */
internal interface ChineseScriptConverter : AutoCloseable {
    fun toSimplified(text: String): String
    fun toTraditional(text: String): String
    override fun close() {}
}

/**
 * Lazy, zero-copy `mmap`-backed JNI wrapper for `anotheropencc.aocc`.
 * Never loads or faults model pages until Simplified conversion is actually used.
 */
internal class NativeOpenCc(
    private val context: Context,
    private val assetPath: String = "opencc/anotheropencc.aocc",
) : ChineseScriptConverter {
    @Volatile
    private var handle: Long = 0L
    @Volatile
    private var closed = false
    @Volatile
    private var initializationFailed = false
    private val lock = Any()

    private fun ensureHandle(): Long {
        val current = handle
        if (current != 0L || closed || initializationFailed) return current
        return synchronized(lock) {
            if (handle != 0L || closed || initializationFailed) return@synchronized handle
            val assets = context.applicationContext.assets
            val created = runCatching {
                assets.openFd(assetPath).use { afd ->
                    nativeCreateFromFd(
                        afd.parcelFileDescriptor.fd,
                        afd.startOffset,
                        afd.length,
                    )
                }
            }.getOrElse {
                runCatching {
                    val bytes = assets.open(assetPath).use { it.readBytes() }
                    nativeCreateFromBytes(bytes)
                }.onFailure { err ->
                    Log.w("NativeOpenCc", "Failed to load $assetPath", err)
                }.getOrDefault(0L)
            }
            initializationFailed = created == 0L
            handle = created
            created
        }
    }

    override fun toSimplified(text: String): String {
        if (text.isEmpty()) return text
        val h = ensureHandle()
        if (h == 0L) return text
        return runCatching { nativeConvert(h, text, true) ?: text }.getOrDefault(text)
    }

    override fun toTraditional(text: String): String {
        if (text.isEmpty()) return text
        val h = ensureHandle()
        if (h == 0L) return text
        return runCatching { nativeConvert(h, text, false) ?: text }.getOrDefault(text)
    }

    override fun close() {
        val old = synchronized(lock) {
            closed = true
            val prev = handle
            handle = 0L
            prev
        }
        if (old != 0L) nativeDestroy(old)
    }

    companion object {
        init {
            System.loadLibrary("cantonese_engine")
        }

        @JvmStatic
        private external fun nativeCreateFromFd(fd: Int, offset: Long, length: Long): Long

        @JvmStatic
        private external fun nativeCreateFromBytes(data: ByteArray): Long

        @JvmStatic
        private external fun nativeConvert(handle: Long, text: String, toSimplified: Boolean): String?

        @JvmStatic
        private external fun nativeDestroy(handle: Long)
    }
}
