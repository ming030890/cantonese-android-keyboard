package com.madeinhk.cantonesevoicekeyboard.english

import org.json.JSONObject
import java.io.File
import java.util.Locale
import java.util.concurrent.Executors

/**
 * Persistent, reversible memory of words the user repeatedly undid or explicitly kept literal.
 *
 * Requires [suppressAfterUndos] (default 2) undo events before suppressing future auto-commits
 * so a single accidental Backspace does not disable autocorrect for a real typo. Explicitly
 * tapping the literal word chip suppresses immediately; tapping any correction reverses it.
 *
 * Respects private/no-personalized-learning editors via [allowsLearning]: when disallowed,
 * personal preferences are neither read nor written.
 */
internal class UserAutocorrectMemory(
    private val storageFile: File? = null,
    private val allowsLearning: () -> Boolean = { true },
    private val maxEntries: Int = 2048,
    private val suppressAfterUndos: Int = 2,
) {
    private data class Entry(val count: Int, val lastTs: Long)

    private val lock = Any()
    private val rejectedWords = LinkedHashMap<String, Entry>(64, 0.75f, true)
    private var loaded = false

    private fun ensureLoadedLocked() {
        if (loaded) return
        loaded = true
        val file = storageFile ?: return
        if (!file.exists()) return
        runCatching {
            val root = JSONObject(file.readText(Charsets.UTF_8))
            val obj = root.optJSONObject("rejectedWords") ?: return
            val keys = obj.keys()
            val entries = mutableListOf<Pair<String, Entry>>()
            while (keys.hasNext()) {
                val k = keys.next()
                if (k.isEmpty()) continue
                val child = obj.optJSONObject(k)
                val entry = if (child != null) {
                    Entry(
                        count = child.optInt("count", 1).coerceAtLeast(1),
                        lastTs = child.optLong("ts", 0L),
                    )
                } else {
                    Entry(count = suppressAfterUndos, lastTs = obj.optLong(k, 0L))
                }
                entries.add(k to entry)
            }
            entries.sortBy { it.second.lastTs }
            for ((k, entry) in entries.takeLast(maxEntries)) {
                rejectedWords[k] = entry
            }
        }
    }

    private fun persistSnapshot(snapshot: Map<String, Entry>) {
        val file = storageFile ?: return
        ioExecutor.execute {
            runCatching {
                file.parentFile?.mkdirs()
                val root = JSONObject()
                val obj = JSONObject()
                for ((k, entry) in snapshot) {
                    obj.put(k, JSONObject().put("count", entry.count).put("ts", entry.lastTs))
                }
                root.put("version", 2)
                root.put("rejectedWords", obj)
                val tmp = File(file.parentFile, "${file.name}.tmp")
                tmp.writeText(root.toString(), Charsets.UTF_8)
                if (!tmp.renameTo(file)) {
                    file.writeText(root.toString(), Charsets.UTF_8)
                    tmp.delete()
                }
            }
        }
    }

    private fun normalize(word: String): String =
        word.trim().replace('’', '\'').lowercase(Locale.ROOT)

    fun recordRejection(word: String, replacement: String) {
        if (!allowsLearning()) return
        val key = normalize(word)
        val rep = normalize(replacement)
        if (key.isEmpty() || key == rep) return
        val snapshot: Map<String, Entry>
        synchronized(lock) {
            ensureLoadedLocked()
            val prev = rejectedWords[key]?.count ?: 0
            rejectedWords[key] = Entry(count = (prev + 1).coerceAtMost(100), lastTs = System.currentTimeMillis())
            while (rejectedWords.size > maxEntries) {
                val oldest = rejectedWords.entries.iterator().next().key
                rejectedWords.remove(oldest)
            }
            snapshot = LinkedHashMap(rejectedWords)
        }
        persistSnapshot(snapshot)
    }

    fun recordSelection(word: String, replacement: String) {
        if (!allowsLearning()) return
        val key = normalize(word)
        val rep = normalize(replacement)
        if (key.isEmpty()) return
        val snapshot: Map<String, Entry>?
        synchronized(lock) {
            ensureLoadedLocked()
            if (key == rep) {
                val prev = rejectedWords[key]?.count ?: 0
                rejectedWords[key] = Entry(
                    count = maxOf(prev + 1, suppressAfterUndos).coerceAtMost(100),
                    lastTs = System.currentTimeMillis(),
                )
                while (rejectedWords.size > maxEntries) {
                    val oldest = rejectedWords.entries.iterator().next().key
                    rejectedWords.remove(oldest)
                }
                snapshot = LinkedHashMap(rejectedWords)
            } else if (rejectedWords.remove(key) != null) {
                snapshot = LinkedHashMap(rejectedWords)
            } else {
                snapshot = null
            }
        }
        if (snapshot != null) persistSnapshot(snapshot)
    }

    fun shouldSuppressAutoCommit(word: String, correction: String?): Boolean {
        if (correction.isNullOrEmpty() || !allowsLearning()) return false
        val key = normalize(word)
        val corr = normalize(correction)
        if (key.isEmpty() || key == corr) return false
        synchronized(lock) {
            ensureLoadedLocked()
            return (rejectedWords[key]?.count ?: 0) >= suppressAfterUndos
        }
    }

    fun clear() {
        synchronized(lock) {
            loaded = true
            rejectedWords.clear()
        }
        val file = storageFile ?: return
        ioExecutor.execute { runCatching { file.delete() } }
    }

    companion object {
        private val ioExecutor = Executors.newSingleThreadExecutor { r ->
            Thread(r, "user-autocorrect-memory").apply { isDaemon = true }
        }
    }
}
