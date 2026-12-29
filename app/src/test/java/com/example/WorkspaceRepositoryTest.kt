package com.example

import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import com.example.data.WorkspaceRepository
import com.example.data.WorkspaceTextReader
import com.example.data.UnsupportedEditorFileException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], shadows = [AtomicFileShadow::class])
class WorkspaceRepositoryTest {
    private fun repository() = WorkspaceRepository(ApplicationProvider.getApplicationContext<Context>())

    @Test fun oversizedAutosavePreservesLastReadableVersionAndAllowsRetry() = runTest {
        val repo = repository()
        val limit = "é".repeat(WorkspaceTextReader.MAX_BYTES / 2)
        repo.writeFile("notes.txt", limit)
        try {
            repo.writeFile("notes.txt", limit + "x", expected = limit)
            fail("Expected a UTF-8 byte limit error")
        } catch (_: UnsupportedEditorFileException) { }
        assertEquals(limit, repo.readFile("notes.txt"))
        repo.writeFile("notes.txt", "shortened", expected = limit)
        assertEquals("shortened", repo.readFile("notes.txt"))
    }

    @Test fun readingAndSavingCannotOverwriteRealBackupOrNewFiles() = runTest {
        val repo = repository()
        repo.writeFile("notes.txt", "original")
        repo.writeFile("notes.txt.bak", "user backup")
        repo.writeFile("notes.txt.new", "user draft")
        assertEquals("original", repo.readFile("notes.txt"))
        repo.writeFile("notes.txt", "updated")
        assertEquals("user backup", repo.readFile("notes.txt.bak"))
        assertEquals("user draft", repo.readFile("notes.txt.new"))
        assertEquals("updated", repo.readFile("notes.txt"))
    }

    @Test fun dottedFolderDoesNotSuppressDefaultPythonExtension() = runTest {
        val repo = repository()
        assertEquals("project.v2/script.py", repo.createFile("project.v2/script").relativePath)
    }

    @Test fun audioImportAndExportPreserveTheOriginalBytes() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val repo = WorkspaceRepository(context)
        val input = Uri.parse("content://test/sound.wav")
        val output = Uri.parse("content://test/export.wav")
        val bytes = byteArrayOf(82, 73, 70, 70, 0, -1, -128, 10)
        val exported = ByteArrayOutputStream()
        shadowOf(context.contentResolver).registerInputStream(input, ByteArrayInputStream(bytes))
        shadowOf(context.contentResolver).registerOutputStream(output, exported)
        val entry = repo.importFromUri(context.contentResolver, input)
        assertArrayEquals(bytes, repo.resolveWorkspaceFile(entry.relativePath).readBytes())
        try { repo.readFile(entry.relativePath); fail("Audio must not be decoded as editor text") }
        catch (_: com.example.data.UnsupportedEditorFileException) { }
        repo.exportFileBytesToUri(context.contentResolver, output, entry.relativePath)
        assertArrayEquals(bytes, exported.toByteArray())
    }

    @Test fun savingAnExistingFileReplacesItsContent() = runTest {
        val repo = repository()
        repo.writeFile("main.py", "first\n")
        repo.writeFile("main.py", "second\n")
        assertEquals("second\n", repo.readFile("main.py"))
        assertFalse(repo.resolveWorkspaceFile("main.py.new").exists())
    }

    @Test fun missingFilesAndFoldersCannotBeReadAsEmptyFiles() = runTest {
        val repo = repository()
        repo.createFolder("folder")
        try { repo.readFile("missing.py"); fail("Missing files must fail") } catch (_: IllegalArgumentException) { }
        try { repo.readFile("folder"); fail("Folders must fail") } catch (_: IllegalArgumentException) { }
        assertFalse(repo.resolveWorkspaceFile("missing.py").exists())
    }

    @Test fun duplicatePreservesBinaryBytes() = runTest {
        val repo = repository()
        val bytes = byteArrayOf(0, 127, -128, -1, 10)
        repo.resolveWorkspaceFile("image.png").writeBytes(bytes)
        val copy = repo.duplicateFile("image.png")
        assertArrayEquals(bytes, repo.resolveWorkspaceFile(copy.relativePath).readBytes())
    }

    @Test fun rootCannotBeDeletedOrRenamed() = runTest {
        val repo = repository()
        try { repo.deleteEntry("."); fail("Root deletion must fail") } catch (_: IllegalArgumentException) { }
        try { repo.renameEntry("", "moved"); fail("Root rename must fail") } catch (_: IllegalArgumentException) { }
        assertTrue(repo.workspaceDir.isDirectory)
    }

    @Test fun savedUtf8ContentRoundTripsAndListingRemainsAvailable() = runTest {
        val repo = repository()
        repo.writeFile("nested/roundtrip.py", "print('မြန်မာ 🌍')\n")
        assertEquals("print('မြန်မာ 🌍')\n", repo.readFile("nested/roundtrip.py"))
        assertTrue(repo.listAllEntries().any { it.relativePath == "nested/roundtrip.py" })
    }
}
