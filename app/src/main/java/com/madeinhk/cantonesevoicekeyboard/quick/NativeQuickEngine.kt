package com.madeinhk.cantonesevoicekeyboard.quick

import android.content.Context
import android.util.Log
import com.madeinhk.cantonesevoicekeyboard.ime.InputMethodRegistry
import org.json.JSONObject

internal data class QuickLanguageEvidence(val englishProbability: Float, val chineseProbability: Float,
    val englishSupport: Float, val chineseSupport: Float) {
    val shouldCommitChinese: Boolean get() = chineseProbability >= 0.95f && chineseSupport >= 0.02f
}

internal interface QuickCandidateEngine : AutoCloseable {
    fun previewCandidates(version: Int, code: String, left: String, right: String): List<QuickCandidate> = emptyList()
    fun candidates(version: Int, code: String, left: String, right: String): List<QuickCandidate>
    fun predictions(left: String, right: String, limit: Int): List<QuickCandidate> = emptyList()
    fun languageEvidence(code: String, left: String, right: String, chinese: String): QuickLanguageEvidence? = null
    fun registerTable(tableId: Int, data: ByteArray, metaJson: String = ""): Boolean = false
    fun registerTableFd(tableId: Int, fd: Int, offset: Long, length: Long, metaJson: String = ""): Boolean = false
    override fun close() {}
}

/** Dictionary lookup, tokenization and ranking belong to the standalone Rust LM crate. */
internal class NativeQuickEngine private constructor(@Volatile private var handle: Long) : QuickCandidateEngine {
    // Reading the shared registry ID must not queue behind Chinese inference.
    // JNI retains an Arc for in-flight calls; close removes future registry access.
    fun englishContextHandle(): Long = handle
    companion object {
        init { System.loadLibrary("cantonese_engine") }

        fun load(context: Context, modelAsset: String = "language_model/model.cng"): NativeQuickEngine {
            val assets = context.applicationContext.assets
            fun read(path: String) = assets.open(path).use { it.readBytes() }
            val neural = runCatching { read(modelAsset) }.getOrElse {
                if(modelAsset!="language_model/model.cng") throw it
                Log.w("NativeQuickEngine", "Neural LM unavailable; using count fallback", it)
                ByteArray(0)
            }
            return fromBytes(read("quick/quick3.bin"),read("quick/quick5.bin"),neural,
                runCatching {read("handwriting/lm_csr.bin")}.getOrElse {ByteArray(0)},read("handwriting/labels.txt"))
                .also { registerExtraTablesFromAssets(it, assets, ::read) }
        }

        /** Same JNI constructor for packaged assets and host integration checks. */
        fun fromAssets(read:(String)->ByteArray,modelAsset:String="language_model/model.cng")=
            fromBytes(read("quick/quick3.bin"),read("quick/quick5.bin"),read(modelAsset),
                runCatching {read("handwriting/lm_csr.bin")}.getOrElse {ByteArray(0)},read("handwriting/labels.txt"))
                .also { registerExtraTables(it, read) }

        private fun registerExtraTablesFromAssets(
            engine: NativeQuickEngine,
            assets: android.content.res.AssetManager,
            read: (String) -> ByteArray,
        ) {
            for (variant in InputMethodRegistry.extraTableVariants()) {
                val metaJson = variant.meta?.toJson().orEmpty()
                val mapped = runCatching {
                    assets.openFd(variant.assetPath).use { afd ->
                        engine.registerTableFd(
                            tableId = variant.tableId,
                            fd = afd.parcelFileDescriptor.fd,
                            offset = afd.startOffset,
                            length = afd.length,
                            metaJson = metaJson,
                        )
                    }
                }.getOrDefault(false)
                if (!mapped) {
                    runCatching {
                        engine.registerTable(
                            tableId = variant.tableId,
                            data = read(variant.assetPath),
                            metaJson = metaJson,
                        )
                    }.onFailure {
                        Log.w("NativeQuickEngine", "Optional code table ${variant.assetPath} unavailable", it)
                    }
                }
            }
        }

        private fun registerExtraTables(engine: NativeQuickEngine, read: (String) -> ByteArray) {
            for (variant in InputMethodRegistry.extraTableVariants()) {
                runCatching {
                    engine.registerTable(
                        tableId = variant.tableId,
                        data = read(variant.assetPath),
                        metaJson = variant.meta?.toJson().orEmpty(),
                    )
                }.onFailure {
                    Log.w("NativeQuickEngine", "Optional code table ${variant.assetPath} unavailable", it)
                }
            }
        }

        private fun fromBytes(three:ByteArray,five:ByteArray,neural:ByteArray,counts:ByteArray,labels:ByteArray):NativeQuickEngine {
            val handle=nativeCreate(three,five,neural,counts,labels)
            check(handle != 0L) { "Could not create Quick engine" }
            return NativeQuickEngine(handle)
        }

        @JvmStatic private external fun nativeCreate(three: ByteArray, five: ByteArray,
            neural: ByteArray, counts: ByteArray, labels: ByteArray): Long
        @JvmStatic private external fun nativeCandidates(handle: Long, version: Int,
            code: String, left: String, right: String, preview: Boolean): Array<String>?
        @JvmStatic private external fun nativePredictions(handle: Long, left: String, right: String, limit: Int): Array<String>?
        @JvmStatic private external fun nativeRegisterTable(handle: Long, tableId: Int, data: ByteArray, metaJson: String): Boolean
        @JvmStatic private external fun nativeRegisterTableFd(handle: Long, tableId: Int, fd: Int, offset: Long, length: Long, metaJson: String): Boolean
        @JvmStatic private external fun nativeDestroy(handle: Long)
        @JvmStatic private external fun nativeLanguageEvidence(handle: Long, code: String, left: String,
            right: String, chinese: String): String?
    }

    @Synchronized override fun candidates(version: Int, code: String, left: String, right: String): List<QuickCandidate> {
        check(handle != 0L) { "Quick engine closed" }
        return nativeCandidates(handle, version, code, left, right, false).orEmpty().mapIndexed { i, text -> QuickCandidate(text, i) }
    }

    @Synchronized override fun previewCandidates(version: Int, code: String, left: String, right: String): List<QuickCandidate> {
        check(handle != 0L) { "Quick engine closed" }
        return nativeCandidates(handle, version, code, left, right, true).orEmpty().mapIndexed { i, text -> QuickCandidate(text, i) }
    }

    @Synchronized override fun predictions(left: String, right: String, limit: Int): List<QuickCandidate> {
        check(handle != 0L) { "Quick engine closed" }
        return nativePredictions(handle, left, right, limit).orEmpty().mapIndexed { i, text -> QuickCandidate(text, i) }
    }

    @Synchronized override fun languageEvidence(code: String, left: String, right: String, chinese: String): QuickLanguageEvidence? {
        check(handle != 0L) { "Quick engine closed" }
        val result = checkNotNull(nativeLanguageEvidence(handle, code, left, right, chinese))
        if (result == "null") return null
        val json = JSONObject(result)
        return QuickLanguageEvidence(json.getDouble("englishProbability").toFloat(),
            json.getDouble("chineseProbability").toFloat(), json.getDouble("englishSupport").toFloat(),
            json.getDouble("chineseSupport").toFloat())
    }

    @Synchronized override fun registerTable(tableId: Int, data: ByteArray, metaJson: String): Boolean {
        check(handle != 0L) { "Quick engine closed" }
        return nativeRegisterTable(handle, tableId, data, metaJson)
    }

    @Synchronized override fun registerTableFd(tableId: Int, fd: Int, offset: Long, length: Long, metaJson: String): Boolean {
        check(handle != 0L) { "Quick engine closed" }
        return nativeRegisterTableFd(handle, tableId, fd, offset, length, metaJson)
    }

    @Synchronized override fun close() {
        val old = handle
        handle = 0
        if (old != 0L) nativeDestroy(old)
    }
}
