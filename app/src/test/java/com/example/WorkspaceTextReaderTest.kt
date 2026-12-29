package com.example

import com.example.data.UnsupportedEditorFileException
import com.example.data.WorkspaceTextReader
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.RandomAccessFile

class WorkspaceTextReaderTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun audioFilesAreRejectedBeforeOpeningTheirStream() {
        for (extension in listOf("mp3", "WAV", "m4a", "ogg", "flac", "opus", "aac")) {
            val file = temp.newFile("recording.$extension")
            assertThrows(UnsupportedEditorFileException::class.java) {
                WorkspaceTextReader.read(file) { error("Audio bytes must never reach the editor") }
            }
        }
    }

    @Test fun binaryContentWithATextExtensionIsRejected() {
        val file = temp.newFile("disguised.txt").apply { writeBytes(byteArrayOf(73, 68, 51, 0, 0, 1)) }
        assertThrows(UnsupportedEditorFileException::class.java) { WorkspaceTextReader.read(file) }
    }

    @Test fun invalidUtf8IsRejectedWithoutReplacementCharacters() {
        val file = temp.newFile("invalid.txt").apply { writeBytes(byteArrayOf(-1, -2, 10)) }
        assertThrows(UnsupportedEditorFileException::class.java) { WorkspaceTextReader.read(file) }
    }

    @Test fun largeFilesAreRejectedBeforeAllocationOrReading() {
        val file = temp.newFile("large.py")
        RandomAccessFile(file, "rw").use { it.setLength(WorkspaceTextReader.MAX_BYTES.toLong() + 1) }
        assertThrows(UnsupportedEditorFileException::class.java) {
            WorkspaceTextReader.read(file) { error("Oversized files must not be read") }
        }
    }

    @Test fun filesThatGrowDuringReadingAreStillBoundedAndClosed() {
        val file = temp.newFile("growing.txt")
        var closed = false
        val stream = object : ByteArrayInputStream(ByteArray(WorkspaceTextReader.MAX_BYTES + 100) { 65 }) {
            override fun close() { closed = true; super.close() }
        }
        assertThrows(UnsupportedEditorFileException::class.java) { WorkspaceTextReader.read(file) { stream } }
        assertTrue(closed)
        assertEquals(99, stream.available())
    }

    @Test fun normalUnicodeTextAndEmptyFilesRemainEditable() {
        val text = "# မြန်မာ 🌍\n\tprint('hello')\r\n"
        val file = temp.newFile("hello.py").apply { writeText(text) }
        assertEquals(text, WorkspaceTextReader.read(file))
        assertEquals("", WorkspaceTextReader.read(temp.newFile("empty.py")))
    }
}
