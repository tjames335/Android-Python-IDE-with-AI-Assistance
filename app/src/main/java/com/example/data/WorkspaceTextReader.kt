package com.example.data

import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction

class UnsupportedEditorFileException(message: String) : IOException(message)

/** Only bounded text belongs in the editor. Imported assets stay byte-for-byte in the workspace. */
object WorkspaceTextReader {
    const val MAX_BYTES = 1_048_576
    private val binaryExtensions = setOf(
        "mp3", "wav", "ogg", "oga", "opus", "m4a", "aac", "flac", "aiff", "aif", "amr", "wma", "mid", "midi",
        "mp4", "m4v", "mov", "webm", "mkv", "avi", "3gp", "pdf", "zip", "gz", "7z", "rar",
        "pyc", "pyo", "so", "dll", "exe", "apk", "jar", "ttf", "otf", "woff", "woff2",
        "png", "jpg", "jpeg", "webp", "gif", "bmp", "ico", "heic", "avif"
    )

    fun read(file: File, open: () -> InputStream = { file.inputStream() }): String {
        if (file.extension.lowercase() in binaryExtensions) {
            throw UnsupportedEditorFileException("${file.name} is an asset, not an editable text file")
        }
        if (file.length() > MAX_BYTES) tooLarge(file)
        val bytes = ByteArray(MAX_BYTES + 1)
        val size = open().use { input ->
            var count = 0
            while (count < bytes.size) {
                val read = input.read(bytes, count, bytes.size - count)
                if (read < 0) break
                if (read == 0) {
                    val next = input.read()
                    if (next < 0) break
                    bytes[count++] = next.toByte()
                } else count += read
            }
            count
        }
        if (size > MAX_BYTES) tooLarge(file)
        val text = try {
            Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes, 0, size)).toString()
        } catch (_: CharacterCodingException) {
            throw UnsupportedEditorFileException("${file.name} is not a UTF-8 text file")
        }
        if (text.any { it.isISOControl() && it != '\n' && it != '\r' && it != '\t' && it != '\u000C' }) {
            throw UnsupportedEditorFileException("${file.name} contains binary data and cannot be opened in the editor")
        }
        return text
    }

    fun encode(file: File, content: String): ByteArray {
        if (content.length > MAX_BYTES) tooLarge(file)
        val bytes = content.toByteArray(Charsets.UTF_8)
        if (bytes.size > MAX_BYTES) tooLarge(file)
        return bytes
    }

    private fun tooLarge(file: File): Nothing = throw UnsupportedEditorFileException(
        "${file.name} is too large for the editor (maximum 1 MiB)"
    )
}
