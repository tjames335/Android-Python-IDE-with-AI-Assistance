package com.example.ai

import com.example.data.NewWorkspaceFile
import com.example.data.WorkspaceFileCreator
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

class AiFileCreationTest {
    @get:Rule val temp = TemporaryFolder()

    private fun reply(vararg files: NewWorkspaceFile): String {
        val array = JSONArray()
        files.forEach { array.put(JSONObject().put("path", it.relativePath).put("content", it.content)) }
        return "I can create these files:\n```pypocket-files\n${JSONObject().put("files", array)}\n```"
    }

    @Test fun assistantReplyCreatesNestedPopulatedAndTrulyEmptyFilesWithoutEditingTheActiveFile() {
        val root = temp.newFolder("workspace")
        val active = File(root, "main.py").apply { writeText("print('existing')\n") }
        val content = "def greet():\n    return 'မြန်မာ 🌍'\n\n"
        val segments = AiChatViewModel.parseChatSegments(reply(
            NewWorkspaceFile("my project/utils/helpers.py", content),
            NewWorkspaceFile("my project/utils/__init__.py"),
            NewWorkspaceFile("my project/Dockerfile")
        ))
        val proposal = segments.filterIsInstance<ChatSegment.FileCreation>().single()
        assertTrue(segments.none { it is ChatSegment.CodeBlock })
        assertEquals(3, WorkspaceFileCreator.create(root, proposal.files).size)
        assertEquals(content, File(root, "my project/utils/helpers.py").readText())
        assertEquals(0L, File(root, "my project/utils/__init__.py").length())
        assertTrue(File(root, "my project/Dockerfile").isFile)
        assertFalse(File(root, "my project/Dockerfile.py").exists())
        assertEquals("print('existing')\n", active.readText())
    }

    @Test fun omittedContentCreatesAnEmptyFileAndWindowsSeparatorsAreNormalized() {
        val files = AiFileCreationPlan.parse("""{"files":[{"path":"tests\\empty.py"}]}""")
        assertEquals(NewWorkspaceFile("tests/empty.py", ""), files.single())
        val root = temp.newFolder("workspace")
        WorkspaceFileCreator.create(root, files)
        assertTrue(File(root, "tests/empty.py").isFile)
        assertEquals(0L, File(root, "tests/empty.py").length())
    }

    @Test fun existingFilesRejectTheWholePlanBeforeAnyFileIsWritten() {
        val root = temp.newFolder("workspace")
        File(root, "existing.py").writeText("keep me")
        assertThrows(IllegalArgumentException::class.java) {
            WorkspaceFileCreator.create(root, listOf(NewWorkspaceFile("new.py", "new"), NewWorkspaceFile("existing.py", "replace")))
        }
        assertEquals("keep me", File(root, "existing.py").readText())
        assertFalse(File(root, "new.py").exists())
    }

    @Test fun unsafePathsAndDuplicatePathsAreRejected() {
        for (path in listOf("../outside.py", "folder/../../outside.py", "/absolute.py", "C:\\outside.py", "folder/", ".", "folder//empty.py")) {
            assertThrows(IllegalArgumentException::class.java) { AiChatViewModel.parseChatSegments(reply(NewWorkspaceFile(path))) }
        }
        assertThrows(IllegalArgumentException::class.java) {
            AiChatViewModel.parseChatSegments(reply(NewWorkspaceFile("a/b.py"), NewWorkspaceFile("a\\b.py")))
        }
    }

    @Test fun aFileCannotAlsoBeAParentFolderAndExistingParentsCannotBeFiles() {
        val root = temp.newFolder("workspace")
        assertThrows(IllegalArgumentException::class.java) {
            WorkspaceFileCreator.create(root, listOf(NewWorkspaceFile("parent"), NewWorkspaceFile("parent/child.py")))
        }
        assertFalse(File(root, "parent").exists())
        File(root, "parent").writeText("unchanged")
        assertThrows(IllegalArgumentException::class.java) {
            WorkspaceFileCreator.create(root, listOf(NewWorkspaceFile("safe.py"), NewWorkspaceFile("parent/child.py")))
        }
        assertFalse(File(root, "safe.py").exists())
    }

    @Test fun malformedAndIncompleteProposalsFailWithoutReturningExecutableActions() {
        assertThrows(Exception::class.java) { AiChatViewModel.parseChatSegments("```pypocket-files\nnot-json\n```") }
        assertThrows(IllegalArgumentException::class.java) { AiChatViewModel.parseChatSegments("```pypocket-files\n{\"files\":[]}") }
        assertThrows(IllegalArgumentException::class.java) {
            AiFileCreationPlan.parse("""{"files":[{"path":"a.py"}]} trailing text""")
        }
        assertThrows(IllegalArgumentException::class.java) {
            AiChatViewModel.parseChatSegments(reply(NewWorkspaceFile("a.py")) + "\n```pypocket-files\n{")
        }
    }

    @Test fun markdownBackticksAndWhitespaceInsideFileContentArePreserved() {
        val content = "# Notes\n```python\nprint('hello')\n```\n\n  "
        val proposal = AiChatViewModel.parseChatSegments(reply(NewWorkspaceFile("docs/README.md", content)))
            .filterIsInstance<ChatSegment.FileCreation>().single()
        assertEquals(content, proposal.files.single().content)
    }

    @Test fun aLateCollisionDoesNotOverwriteTheOtherFile() {
        val root = temp.newFolder("workspace")
        assertThrows(IOException::class.java) {
            WorkspaceFileCreator.create(root, listOf(NewWorkspaceFile("one.py", "one"), NewWorkspaceFile("two.py", "two"))) { file, text ->
                file.writeText(text)
                File(root, "two.py").writeText("created by another operation")
            }
        }
        assertEquals("created by another operation", File(root, "two.py").readText())
    }

    @Test fun existingPythonEditParsingAndLegacyFolderNamesArePreserved() {
        val code = "# filename: utils/helpers.py\nprint(42)"
        val segment = AiChatViewModel.parseChatSegments("```python\n$code\n``` tail").filterIsInstance<ChatSegment.CodeBlock>().single()
        assertEquals("utils/helpers.py", segment.suggestedFileName)
        assertEquals(code, segment.code)
    }

    @Test fun cancellationPreservesCompletedFilesAndRemovesTheUnwrittenClaim() {
        val root = temp.newFolder("workspace")
        var writes = 0
        assertThrows(java.util.concurrent.CancellationException::class.java) {
            WorkspaceFileCreator.create(root, listOf(NewWorkspaceFile("one.py", "one"), NewWorkspaceFile("two.py", "two"))) { file, text ->
                if (++writes == 2) throw java.util.concurrent.CancellationException()
                file.writeText(text)
            }
        }
        assertEquals("one", File(root, "one.py").readText())
        assertFalse(File(root, "two.py").exists())
    }

    @Test fun stoppingAPartialFileProposalCannotThrowOrLeaveExecutableActions() {
        val partial = "Preparing files\n```pypocket-files\n{\"files\":[{\"path\":\"utils/helper.py\",\"content\":\"unfinished"
        val stopped = AiChatViewModel.stoppedReplySegments(partial)
        assertTrue(stopped.all { it is ChatSegment.MarkdownText })
        assertTrue((stopped.single() as ChatSegment.MarkdownText).text.contains("stopped"))
        assertTrue(AiChatViewModel.stoppedReplySegments(reply(NewWorkspaceFile("empty.py"))).none { it is ChatSegment.FileCreation })
        val legacy = "```python\nprint(1)\n```"
        assertEquals(AiChatViewModel.parseChatSegments(legacy), AiChatViewModel.stoppedReplySegments(legacy))
    }
}
