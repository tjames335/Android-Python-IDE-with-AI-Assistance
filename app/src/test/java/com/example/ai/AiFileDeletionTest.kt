package com.example.ai

import com.example.data.WorkspaceFileDeleter
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeNoException
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files
import java.util.concurrent.CancellationException

class AiFileDeletionTest {
    @get:Rule val temp = TemporaryFolder()
    private fun reply(vararg paths: String) = "Delete these entries:\n```pypocket-delete\n" +
        JSONObject().put("paths", JSONArray(paths.toList())).toString() + "\n```"

    @Test fun assistantProposalDeletesOnlyTheRequestedFileAndFolderContents() {
        val root = temp.newFolder("workspace")
        File(root, "main.py").writeText("keep this")
        File(root, "old.py").writeText("old")
        File(root, "scratch/nested").mkdirs()
        File(root, "scratch/nested/data.txt").writeText("data")
        File(root, "scratch/empty.py").createNewFile()
        val segments = AiChatViewModel.parseChatSegments(reply("old.py", "scratch"))
        val plan = segments.filterIsInstance<ChatSegment.FileDeletion>().single()
        assertTrue(segments.none { it is ChatSegment.CodeBlock || it is ChatSegment.FileCreation })
        assertEquals(listOf("old.py", "scratch"), WorkspaceFileDeleter.delete(root, plan.paths))
        assertFalse(File(root, "old.py").exists())
        assertFalse(File(root, "scratch").exists())
        assertEquals("keep this", File(root, "main.py").readText())
        assertTrue(root.isDirectory)
    }

    @Test fun folderSlashesAndWindowsSeparatorsAreNormalized() {
        val root = temp.newFolder("workspace")
        File(root, "my project/tests").mkdirs()
        File(root, "my project/tests/a.py").writeText("x")
        val paths = AiFileDeletionPlan.parse("""{"paths":["my project\\tests\\"]}""")
        assertEquals(listOf("my project/tests"), paths)
        WorkspaceFileDeleter.delete(root, paths)
        assertTrue(File(root, "my project").isDirectory)
        assertFalse(File(root, "my project/tests").exists())
    }

    @Test fun rootTraversalAbsolutePathsWildcardsAndMetadataAreRejected() {
        val root = temp.newFolder("workspace")
        File(root, "keep.py").writeText("keep")
        for (path in listOf("", ".", "/", "\\", "..", "../outside", "folder/../../outside", "C:\\outside", "*", "folder/*", ".pypocket_init")) {
            assertThrows(IllegalArgumentException::class.java) { AiChatViewModel.parseChatSegments(reply(path)) }
            assertThrows(IllegalArgumentException::class.java) { WorkspaceFileDeleter.delete(root, listOf(path)) }
        }
        assertEquals("keep", File(root, "keep.py").readText())
    }

    @Test fun missingTargetsRejectTheWholeBatchBeforeDeletingAnything() {
        val root = temp.newFolder("workspace")
        File(root, "keep.py").writeText("keep")
        assertThrows(IllegalArgumentException::class.java) {
            WorkspaceFileDeleter.delete(root, listOf("keep.py", "missing.py"))
        }
        assertEquals("keep", File(root, "keep.py").readText())
    }

    @Test fun parentAndChildRequestsDeleteTheFolderOnlyOnce() {
        val root = temp.newFolder("workspace")
        File(root, "folder").mkdirs()
        File(root, "folder/child.py").writeText("child")
        assertEquals(listOf("folder"), WorkspaceFileDeleter.delete(root, listOf("folder/child.py", "folder")))
        assertFalse(File(root, "folder").exists())
    }

    @Test fun duplicateAndMalformedDeletionProposalsAreRejected() {
        for (json in listOf(
            """{"paths":[]}""", """{"paths":[42]}""", """{"paths":["a.py","a.py"]}""",
            """{"paths":["a.py"],"other":true}""", """{"paths":["a.py"]} trailing"""
        )) assertThrows(Exception::class.java) { AiFileDeletionPlan.parse(json) }
    }

    @Test fun incompleteDeletionBlocksDoNotReturnExecutableActions() {
        assertThrows(IllegalArgumentException::class.java) {
            AiChatViewModel.parseChatSegments("```pypocket-delete\n{\"paths\":[\"a.py\"]}")
        }
        assertThrows(IllegalArgumentException::class.java) {
            AiChatViewModel.parseChatSegments(reply("a.py") + "\n```pypocket-delete\n{")
        }
    }

    @Test fun stoppingDeletionProposalsCannotExecuteOrParsePartialJson() {
        for (raw in listOf(reply("folder"), "```pypocket-delete\n{\"paths\":[\"unfinished")) {
            val stopped = AiChatViewModel.stoppedReplySegments(raw)
            assertTrue(stopped.all { it is ChatSegment.MarkdownText })
            assertTrue((stopped.single() as ChatSegment.MarkdownText).text.contains("stopped"))
        }
    }

    @Test fun cancellationStopsRemainingDeletionsWithoutRecreatingCompletedOnes() {
        val root = temp.newFolder("workspace")
        val first = File(root, "one.py").apply { writeText("one") }
        val second = File(root, "two.py").apply { writeText("two") }
        assertThrows(CancellationException::class.java) {
            WorkspaceFileDeleter.delete(root, listOf("one.py", "two.py")) {
                if (!first.exists()) throw CancellationException()
            }
        }
        assertFalse(first.exists())
        assertEquals("two", second.readText())
    }

    @Test fun emptyFoldersAndHiddenUserFilesCanBeDeleted() {
        val root = temp.newFolder("workspace")
        File(root, "empty").mkdirs()
        File(root, ".gitignore").writeText("temp")
        WorkspaceFileDeleter.delete(root, listOf("empty", ".gitignore"))
        assertFalse(File(root, "empty").exists())
        assertFalse(File(root, ".gitignore").exists())
    }

    @Test fun symbolicLinksCannotEscapeTheWorkspaceOrBeFollowedInsideFolders() {
        val root = temp.newFolder("workspace")
        val outside = temp.newFolder("outside")
        File(outside, "keep.txt").writeText("outside")
        val folder = File(root, "folder").apply { mkdirs() }
        try {
            Files.createSymbolicLink(File(folder, "link").toPath(), outside.toPath())
        } catch (unsupported: Exception) {
            assumeNoException("Symbolic links require OS support and privileges", unsupported)
        }
        for (path in listOf("folder", "folder/link")) {
            assertThrows(IllegalArgumentException::class.java) { WorkspaceFileDeleter.delete(root, listOf(path)) }
        }
        assertEquals("outside", File(outside, "keep.txt").readText())
        assertTrue(folder.isDirectory)
    }
}
