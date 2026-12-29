package com.example

import com.example.data.WorkspacePaths
import com.example.python.PyRuntimeError
import com.example.python.PyStdLib
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class WorkspacePathsTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun nestedPathsAndRootRemainAvailable() {
        val root = temp.newFolder("workspace").canonicalFile
        assertEquals(File(root, "folder/main.py"), WorkspacePaths.resolve(root, "folder/main.py"))
        assertEquals(root, WorkspacePaths.resolve(root, "."))
        assertEquals(File(root, "main.py"), WorkspacePaths.resolve(root, "folder/../main.py"))
    }

    @Test fun traversalAndSiblingPrefixAreRejectedByEditorAndInterpreter() {
        val root = temp.newFolder("workspace")
        for (path in listOf("../secret", "../workspace_backup/secret", "..\\workspace_backup\\secret")) {
            assertThrows(IllegalArgumentException::class.java) { WorkspacePaths.resolve(root, path) }
            assertThrows(PyRuntimeError::class.java) { PyStdLib.resolveWorkspaceFile(root, path) }
        }
    }
}
