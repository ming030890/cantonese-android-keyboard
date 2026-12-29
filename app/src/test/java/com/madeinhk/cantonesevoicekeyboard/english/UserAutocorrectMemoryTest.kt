package com.madeinhk.cantonesevoicekeyboard.english

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class UserAutocorrectMemoryTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun singleAccidentalUndoDoesNotSuppressUntilRepeated() {
        val memory = UserAutocorrectMemory()
        assertFalse(memory.shouldSuppressAutoCommit("coz", "cozy"))

        // One accidental undo does not permanently disable autocorrect.
        memory.recordRejection("coz", "cozy")
        assertFalse(memory.shouldSuppressAutoCommit("coz", "cozy"))

        // Second undo confirms the user's preference.
        memory.recordRejection("coz", "cozy")
        assertTrue(memory.shouldSuppressAutoCommit("coz", "cozy"))
        assertTrue(memory.shouldSuppressAutoCommit("COZ", "cos"))
        // Pure capitalization changes remain allowed.
        assertFalse(memory.shouldSuppressAutoCommit("coz", "Coz"))
    }

    @Test
    fun persistsCountsAcrossReloadsAndIsReversibleByExplicitSelection() {
        val file = File(tempFolder.root, "user_autocorrect_memory.json")
        val first = UserAutocorrectMemory(storageFile = file)
        first.recordRejection("gboard", "board")
        first.recordRejection("gboard", "board")
        var attempts = 0
        while (!file.exists() && attempts < 50) {
            Thread.sleep(10)
            attempts++
        }
        assertTrue("Expected memory file to be persisted", file.exists())

        val reloaded = UserAutocorrectMemory(storageFile = file)
        assertTrue(reloaded.shouldSuppressAutoCommit("gboard", "board"))

        // Explicitly tapping a correction reverses suppression immediately.
        reloaded.recordSelection("gboard", "board")
        assertFalse(reloaded.shouldSuppressAutoCommit("gboard", "board"))

        // Explicitly tapping the literal chip suppresses immediately.
        reloaded.recordSelection("gboard", "gboard")
        assertTrue(reloaded.shouldSuppressAutoCommit("gboard", "board"))
    }

    @Test
    fun respectsPrivateEditorNoPersonalizedLearningGuard() {
        var allowed = true
        val memory = UserAutocorrectMemory(allowsLearning = { allowed })
        memory.recordRejection("toby", "Tony")
        memory.recordRejection("toby", "Tony")
        assertTrue(memory.shouldSuppressAutoCommit("toby", "Tony"))

        allowed = false
        assertFalse(memory.shouldSuppressAutoCommit("toby", "Tony"))
        memory.recordRejection("secretword", "secret")
        memory.recordRejection("secretword", "secret")

        allowed = true
        assertFalse(memory.shouldSuppressAutoCommit("secretword", "secret"))
    }
}
