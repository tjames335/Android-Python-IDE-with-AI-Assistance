package com.example.ai

import com.example.data.*
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.CancellationException

class AiWorkspaceChangesTest {
    @get:Rule val temp = TemporaryFolder()
    private fun file(root: File, path: String, content: String): File = File(root, path).apply { parentFile?.mkdirs(); writeText(content) }
    private fun fence(kind: String, json: String) = "```$kind\n$json\n```"

    @Test fun folderCreationUnderAFileInAMoveIsRejectedBeforeEditsAreWritten() {
        val root = temp.newFolder("workspace")
        val main = file(root, "main.py", "original")
        file(root, "source/child.txt", "content")
        val plan = WorkspaceChangeSet(
            edits = listOf(WorkspaceTextEdit("main.py", "changed", WorkspaceChanges.sha256("original"))),
            moves = listOf(WorkspaceMove("source", "destination")),
            folders = listOf("destination/child.txt/nested")
        )
        assertThrows(IllegalArgumentException::class.java) { WorkspaceChanges.apply(root, plan) }
        assertEquals("original", main.readText())
        assertTrue(File(root, "source/child.txt").isFile)
        assertFalse(File(root, "destination").exists())
    }

    @Test fun creatingAnExistingFolderInsideAMoveIsRejectedBeforeEdits() {
        val root = temp.newFolder("workspace")
        val main = file(root, "main.py", "original")
        File(root, "source/existing").mkdirs()
        assertThrows(IllegalArgumentException::class.java) {
            WorkspaceChanges.apply(root, WorkspaceChangeSet(
                edits = listOf(WorkspaceTextEdit("main.py", "changed", WorkspaceChanges.sha256("original"))),
                moves = listOf(WorkspaceMove("source", "destination")), folders = listOf("destination/existing")
            ))
        }
        assertEquals("original", main.readText())
        assertTrue(File(root, "source/existing").isDirectory)
    }

    @Test fun readThenEditUnopenedFilesWithoutChangingTheSelectedFile() {
        val root = temp.newFolder("workspace")
        file(root, "selected.py", "keep this\n")
        file(root, "utils/helpers.py", "def add(a, b):\n    return a - b\n")
        file(root, "config/settings.json", "{\"debug\":true}\n")
        val read = AiChatViewModel.parseChatSegments(fence("pypocket-read", """{"paths":["utils/helpers.py","config/settings.json"]}"""))
            .filterIsInstance<ChatSegment.WorkspaceRead>().single()
        val snapshots = WorkspaceChanges.read(root, read.paths).files
        val array = JSONArray()
        snapshots.forEach { snapshot -> array.put(JSONObject().put("path", snapshot.path)
            .put("content", if (snapshot.path.endsWith(".py")) "def add(a, b):\n    return a + b\n" else "{\"debug\":false}\n")
            .put("expectedSha256", snapshot.sha256)) }
        val proposal = AiChatViewModel.parseChatSegments(fence("pypocket-edit", JSONObject().put("edits", array).toString()))
            .filterIsInstance<ChatSegment.WorkspaceEdit>().single()
        assertEquals(2, WorkspaceChanges.apply(root, proposal.changes).edited.size)
        assertEquals("keep this\n", File(root, "selected.py").readText())
        assertTrue(File(root, "utils/helpers.py").readText().contains("a + b"))
        assertEquals("{\"debug\":false}\n", File(root, "config/settings.json").readText())
    }

    @Test fun directoryInspectionListsFilesAndFoldersAcrossTheWorkspace() {
        val root = temp.newFolder("workspace")
        file(root, ".pypocket_init", "1")
        file(root, "lib/helpers.py", "x = 1")
        file(root, "README.md", "read me")
        val listing = WorkspaceChanges.read(root, listOf(".", "lib"))
        assertTrue(listing.entries.containsAll(listOf("lib/", "lib/helpers.py", "README.md")))
        assertFalse(listing.entries.contains(".pypocket_init"))
        assertTrue(listing.files.isEmpty())
    }

    @Test fun folderRenameAndImportEditsPreserveNestedAndBinaryFiles() {
        val root = temp.newFolder("workspace")
        val main = file(root, "main.py", "from old_utils.helper import answer\n")
        file(root, "old_utils/helper.py", "answer = 41\n")
        val bytes = byteArrayOf(0, -1, 127, 4)
        file(root, "old_utils/assets/icon.bin", "").writeBytes(bytes)
        val helper = WorkspaceChanges.read(root, listOf("old_utils/helper.py")).files.single()
        val result = WorkspaceChanges.apply(root, WorkspaceChangeSet(
            edits = listOf(WorkspaceTextEdit("main.py", "from utils.helper import answer\n", WorkspaceChanges.sha256(main.readText())),
                WorkspaceTextEdit(helper.path, "answer = 42\n", helper.sha256)),
            moves = listOf(WorkspaceMove("old_utils", "utils")), folders = listOf("utils/tests")
        ))
        assertEquals(1, result.moved.size)
        assertFalse(File(root, "old_utils").exists())
        assertEquals("answer = 42\n", File(root, "utils/helper.py").readText())
        assertArrayEquals(bytes, File(root, "utils/assets/icon.bin").readBytes())
        assertTrue(File(root, "utils/tests").isDirectory)
    }

    @Test fun staleReadsRejectTheWholeProposalBeforeAnyFileChanges() {
        val root = temp.newFolder("workspace")
        val first = file(root, "a.py", "old")
        val second = file(root, "b.py", "keep")
        val digest = WorkspaceChanges.sha256(first.readText())
        first.writeText("new user edit")
        assertThrows(IllegalArgumentException::class.java) { WorkspaceChanges.apply(root, WorkspaceChangeSet(
            edits = listOf(WorkspaceTextEdit("b.py", "replace", WorkspaceChanges.sha256("keep")), WorkspaceTextEdit("a.py", "AI", digest)),
            folders = listOf("new-folder")
        )) }
        assertEquals("keep", second.readText())
        assertEquals("new user edit", first.readText())
        assertFalse(File(root, "new-folder").exists())
    }

    @Test fun workspaceReadsUseUnsavedBuffersAndReturnTheirActualDigest() {
        val root = temp.newFolder("workspace")
        val source = file(root, "helper.py", "disk text")
        val read = WorkspaceChanges.read(root, listOf("helper.py"), mapOf("helper.py" to "unsaved text")).files.single()
        assertEquals("unsaved text", read.content)
        assertEquals(WorkspaceChanges.sha256("unsaved text"), read.sha256)
        val changes = WorkspaceChangeSet(edits = listOf(WorkspaceTextEdit("helper.py", "updated", read.sha256)))
        assertThrows(IllegalArgumentException::class.java) { WorkspaceChanges.apply(root, changes) }
        source.writeText(read.content) // The ViewModel saves matching dirty buffers before applying a proposal.
        WorkspaceChanges.apply(root, changes)
        assertEquals("updated", source.readText())
    }

    @Test fun destinationConflictsDoNotOverwriteOrEditAnyFiles() {
        val root = temp.newFolder("workspace")
        file(root, "a.py", "a")
        file(root, "b.py", "b")
        assertThrows(IllegalArgumentException::class.java) { WorkspaceChanges.apply(root, WorkspaceChangeSet(
            edits = listOf(WorkspaceTextEdit("a.py", "changed", WorkspaceChanges.sha256("a"))),
            moves = listOf(WorkspaceMove("a.py", "b.py"))
        )) }
        assertEquals("a", File(root, "a.py").readText())
        assertEquals("b", File(root, "b.py").readText())
    }

    @Test fun unsafeAndOverlappingMovesCannotEscapeOrDestroyTheirSource() {
        val root = temp.newFolder("workspace")
        file(root, "src/nested/a.py", "keep")
        for (move in listOf(WorkspaceMove(".", "out"), WorkspaceMove("src", "../out"), WorkspaceMove("src", "src/nested/new"))) {
            assertThrows(IllegalArgumentException::class.java) { WorkspaceChanges.apply(root, WorkspaceChangeSet(moves = listOf(move))) }
        }
        assertThrows(IllegalArgumentException::class.java) { WorkspaceChanges.apply(root, WorkspaceChangeSet(
            moves = listOf(WorkspaceMove("src", "out"), WorkspaceMove("src/nested", "other")))) }
        assertEquals("keep", File(root, "src/nested/a.py").readText())
    }

    @Test fun textEditsCanEmptyAFileAndMovesCreateMissingParentFolders() {
        val root = temp.newFolder("workspace")
        file(root, "notes.txt", "old")
        WorkspaceChanges.apply(root, WorkspaceChangeSet(
            edits = listOf(WorkspaceTextEdit("notes.txt", "", WorkspaceChanges.sha256("old"))),
            moves = listOf(WorkspaceMove("notes.txt", "docs/archive/notes.txt")), folders = listOf("empty/sub", "empty")
        ))
        assertTrue(File(root, "docs/archive/notes.txt").isFile)
        assertEquals(0L, File(root, "docs/archive/notes.txt").length())
        assertFalse(File(root, "notes.txt").exists())
        assertTrue(File(root, "empty/sub").isDirectory)
    }

    @Test fun binaryLargeAndInternalFilesAreNotReadAsSourceCode() {
        val root = temp.newFolder("workspace")
        file(root, "binary", "").writeBytes(byteArrayOf(0, -1, 2))
        file(root, "large.py", "x".repeat(65_537))
        file(root, ".pypocket_init", "1")
        for (path in listOf("binary", "large.py", ".pypocket_init", "../outside")) {
            assertThrows(Exception::class.java) { WorkspaceChanges.read(root, listOf(path)) }
        }
    }

    @Test fun malformedAndStoppedWorkspaceRequestsCannotRunActions() {
        for (json in listOf("{}", """{"edits":"invalid","folders":["new"]}""", """{"edits":[{"path":"a.py","content":"new"}]}""",
            """{"moves":[{"from":"a","to":"../outside"}]}""")) {
            assertThrows(Exception::class.java) { AiWorkspacePlan.changes(json) }
        }
        for (kind in listOf("pypocket-read", "pypocket-edit")) {
            val partial = "```$kind\n{"
            assertThrows(IllegalArgumentException::class.java) { AiChatViewModel.parseChatSegments(partial) }
            assertTrue(AiChatViewModel.stoppedReplySegments(partial).all { it is ChatSegment.MarkdownText })
        }
    }

    @Test fun cancelledBatchesReportCompletedEditsWithoutContinuing() {
        val root = temp.newFolder("workspace")
        val source = file(root, "a.py", "old")
        val failure = assertThrows(WorkspaceChangeException::class.java) { WorkspaceChanges.apply(root, WorkspaceChangeSet(
            edits = listOf(WorkspaceTextEdit("a.py", "new", WorkspaceChanges.sha256("old"))), moves = listOf(WorkspaceMove("a.py", "b.py"))
        ), checkCancelled = { if (source.readText() == "new") throw CancellationException() }) }
        assertTrue(failure.cause is CancellationException)
        assertEquals(listOf("a.py"), failure.completed.edited)
        assertEquals("new", source.readText())
        assertFalse(File(root, "b.py").exists())
    }
}
