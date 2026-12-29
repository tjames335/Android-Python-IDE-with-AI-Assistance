package com.example

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import com.example.editor.PythonIndentationHelper
import com.example.python.PyInterpreter
import com.example.python.PyLexer
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PythonIndentationTest {
    @get:Rule val temp = TemporaryFolder()
    private fun format(code: String, width: Int = 4) = PythonIndentationHelper.formatIndentation(TextFieldValue(code), width).text
    private fun tokens(code: String) = PyLexer(code).tokenize().map { Triple(it.type, it.lexeme, it.isRaw) }
    private fun assertPreserved(source: String, formatted: String) {
        assertEquals("Formatting must preserve tokens, string values and INDENT/DEDENT structure", tokens(source), tokens(formatted))
        assertEquals("Formatting must be idempotent", formatted, format(formatted))
    }

    @Test fun oneSpaceLoopBodyRemainsInsideTheLoopAndRuns() = runTest {
        val source = "for i in range(3):\n print(i)\nprint('done')\n"
        val formatted = format(source)
        assertEquals("for i in range(3):\n    print(i)\nprint('done')\n", formatted)
        assertPreserved(source, formatted)
        val output = StringBuilder()
        PyInterpreter(temp.root, "loop.py", onStdout = { output.append(it) }, onInput = { "" }).executeScript(formatted)
        assertEquals("0\n1\n2\ndone\n", output.toString())
    }

    @Test fun nestedOneSpaceLevelsDoNotCollapseIntoOneBlock() {
        val source = "for i in range(2):\n for j in range(2):\n  print(i, j)\n print('outer')\nprint('outside')"
        val formatted = format(source)
        assertEquals("for i in range(2):\n    for j in range(2):\n        print(i, j)\n    print('outer')\nprint('outside')", formatted)
        assertPreserved(source, formatted)
    }

    @Test fun unevenButValidWidthsPreserveNestedAndSiblingBlocks() {
        val source = "if True:\n     if True:\n      print(1)\n     print(2)\nelse:\n  print(3)\nprint(4)"
        val formatted = format(source)
        assertEquals("if True:\n    if True:\n        print(1)\n    print(2)\nelse:\n    print(3)\nprint(4)", formatted)
        assertPreserved(source, formatted)
    }

    @Test fun elifExceptFinallyAndLoopElseKeepTheirParentLevels() {
        val fixtures = listOf(
            "if a:\n print(1)\nelif b:\n   print(2)\nelse:\n  print(3)",
            "try:\n if a:\n  print(1)\nexcept ValueError:\n print(2)\nfinally:\n print(3)",
            "while a:\n if b:\n  break\n print(1)\nelse:\n print(2)\nprint(3)",
            "class Demo:\n def run(self):\n  for i in range(2):\n   print(i)\n  return 1\nprint(2)"
        )
        fixtures.forEach { source -> assertPreserved(source, format(source)) }
    }

    @Test fun commentsAndBlankLinesNeverChangeBlockDepth() {
        val source = "for i in range(2): # : and ' are comment text\n # body comment\n\n print(i)\n# a comment may dedent independently\n print('still inside')\nprint('outside')\n   \n"
        val formatted = format(source)
        assertTrue(formatted.contains("\n    # body comment\n"))
        assertTrue(formatted.contains("\n    print('still inside')\n"))
        assertTrue(formatted.endsWith("\n\n"))
        assertPreserved(source, formatted)
    }

    @Test fun parenthesesListsAndDictionariesAreContinuationsNotNestedBlocks() {
        val source = "if True:\n values = [\n  {'text': 'not a block: #'},\n       {'text': 'also not:'},\n ]\n print(\n   values,\n )\nprint('outside')"
        val formatted = format(source)
        assertTrue(formatted.contains("\n    values = [\n"))
        assertTrue(formatted.contains("\n    print(\n"))
        assertPreserved(source, formatted)
    }

    @Test fun multilineBlockHeadersIndentTheirBodyAfterTheClosingColon() {
        val source = "for i in (\n  1,\n  2,\n): # real suite colon\n print(i)\nprint('outside')"
        val formatted = format(source)
        assertTrue(formatted.contains("): # real suite colon\n    print(i)"))
        assertPreserved(source, formatted)
    }

    @Test fun explicitBackslashContinuationDoesNotPushAnIndentationLevel() {
        val source = "if True:\n result = 1 + " + "\\\n" + "  2\n print(result)\nprint('outside')"
        val formatted = format(source)
        assertTrue(formatted.contains("\n    print(result)"))
        assertPreserved(source, formatted)
    }

    @Test fun multilineStringContentsIncludingBlankLinesAndTrailingSpacesAreUntouched() {
        val source = "def sample():\n text = \"\"\"first   \n  literal indentation  \n    \n : # not code\n \"\"\"\n return text\nprint(sample())"
        val formatted = format(source)
        assertTrue(formatted.contains("\"\"\"first   \n  literal indentation  \n    \n : # not code\n \"\"\""))
        assertPreserved(source, formatted)
    }

    @Test fun escapedNewlineInsideAStringKeepsItsLiteralWhitespace() {
        val source = "if True:\n text = 'first" + "\\\n" + "  second'\n print(text)"
        assertPreserved(source, format(source))
    }

    @Test fun ordinaryRawAndFormattedStringsDoNotSupplyFakeBlockColons() {
        val source = "if True:\n text = 'a: # [ ]'\n raw = r'\\t: # ('\n escaped = \"a \\\" quote: # [\"\n result = f'{text}: # []'\n print(text)"
        assertPreserved(source, format(source))
    }

    @Test fun tabsAndSpacesAtTheSameTabStopStayInTheSameBlock() {
        val source = "def f():\n\tprint(1)\n    if True:\n    \tprint(2)\n\tprint(3)"
        val formatted = format(source)
        assertEquals("def f():\n    print(1)\n    if True:\n        print(2)\n    print(3)", formatted)
        assertPreserved(source, formatted)
        val twoSpaces = format(source, 2)
        assertEquals("def f():\n  print(1)\n  if True:\n    print(2)\n  print(3)", twoSpaces)
        assertEquals(tokens(source), tokens(twoSpaces))
        assertEquals(twoSpaces, format(twoSpaces, 2))
    }

    @Test fun alreadyFormattedCodeAndCrLfLineEndingsRemainStable() {
        val clean = "if True:\r\n    for i in range(2):\r\n        print(i)\r\nprint('done')\r\n"
        assertEquals(clean, format(clean))
        val oneSpace = "for i in range(2):\r\n print(i)\r\n"
        assertEquals("for i in range(2):\r\n    print(i)\r\n", format(oneSpace))
    }

    @Test fun selectionsAndCursorFollowTheSameCodeAfterIndentationExpands() {
        val source = "for i in range(2):\n print(i)\n print('done')"
        val start = source.indexOf("print(i)") + 2
        val end = source.indexOf("print('done')") + 5
        val formatted = PythonIndentationHelper.formatIndentation(TextFieldValue(source, TextRange(start, end)), 4)
        assertEquals(formatted.text.indexOf("print(i)") + 2, formatted.selection.start)
        assertEquals(formatted.text.indexOf("print('done')") + 5, formatted.selection.end)
        val reversed = PythonIndentationHelper.formatIndentation(TextFieldValue(source, TextRange(end, start)), 4)
        assertEquals(TextRange(formatted.selection.end, formatted.selection.start), reversed.selection)
    }

    @Test fun ambiguousDedentsAndUnexpectedIndentationAreRejectedInsteadOfGuessed() {
        assertThrows(IllegalArgumentException::class.java) {
            format("if True:\n    if True:\n      print(1)\n   print(2)")
        }
        assertThrows(IllegalArgumentException::class.java) { format("x = 1\n print(x)") }
    }
}
