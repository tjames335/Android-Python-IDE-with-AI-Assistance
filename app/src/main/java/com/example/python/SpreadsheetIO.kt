package com.example.python

import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import javax.xml.parsers.DocumentBuilderFactory
import org.w3c.dom.Element

// A data-only XLSX subset. Never extract members, fetch links, or execute formulas.
private const val MAIN = "http://schemas.openxmlformats.org/spreadsheetml/2006/main"
private const val REL = "http://schemas.openxmlformats.org/officeDocument/2006/relationships"
private const val PKG = "http://schemas.openxmlformats.org/package/2006/relationships"
private const val DECL = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
private fun excelError(message: String): Nothing = throw PyRuntimeError("ValueError", message)
private fun xml(text: String) = text.replace("&","&amp;").replace("<","&lt;").replace(">","&gt;")
    .replace("\"","&quot;").replace("\r","&#13;")
private fun letters(column: Int): String {
    var n = column+1
    var s = ""
    while (n > 0) {
        n--
        s = ('A' + n%26) + s
        n /= 26
    }
    return s
}

private fun writeWorkbook(file: File, df: PyDataFrame, kw: Map<String, PyValue>) {
    val sheet = kw["sheet_name"]?.toPyString() ?: "Sheet1"
    if (sheet.isEmpty() || sheet.length > 31 || sheet.any { it in "[]:*?/\\" || it.isISOControl() })
        excelError("Invalid worksheet name")
    val index = kw["index"]?.isTruthy() ?: true
    val header = kw["header"]?.isTruthy() ?: true
    val width = df.columns.size + if (index) 1 else 0
    if (width > 16384 || df.rowCount > (if (header) 1048575 else 1048576)) excelError("Worksheet too large")
    file.parentFile?.mkdirs()
    val temp = File.createTempFile("xlsx", ".tmp", file.parentFile)
    try {
        ZipOutputStream(temp.outputStream().buffered()).use { zip ->
            fun start(path: String) {
                zip.putNextEntry(ZipEntry(path))
                zip.write(DECL.toByteArray())
            }
            fun part(name: String, body: String) {
                start(name)
                zip.write(body.toByteArray())
                zip.closeEntry()
            }
            part("[Content_Types].xml", """<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
                <Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
                <Default Extension="xml" ContentType="application/xml"/>
                <Override PartName="/xl/workbook.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"/>
                <Override PartName="/xl/worksheets/sheet1.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/>
                </Types>""")
            part("_rels/.rels", """<Relationships xmlns="$PKG"><Relationship Id="rId1" Type="$REL/officeDocument" Target="xl/workbook.xml"/></Relationships>""")
            part("xl/workbook.xml", """<workbook xmlns="$MAIN" xmlns:r="$REL"><sheets><sheet name="${xml(sheet)}" sheetId="1" r:id="rId1"/></sheets></workbook>""")
            part("xl/_rels/workbook.xml.rels", """<Relationships xmlns="$PKG"><Relationship Id="rId1" Type="$REL/worksheet" Target="worksheets/sheet1.xml"/></Relationships>""")
            start("xl/worksheets/sheet1.xml")
            val writer = zip.bufferedWriter()
            writer.write("""<worksheet xmlns="$MAIN"><sheetData>""")
            for (i in (if (header) -1 else 0) until df.rowCount) {
                val row = i + if (header) 2 else 1
                writer.write("""<row r="$row">""")
                for (j in 0 until width) {
                    val c = j - if (index) 1 else 0
                    val value = when {
                        c < 0 && i < 0 -> kw["index_label"] ?: PyStr("")
                        c < 0 -> df.index[i]
                        i < 0 -> PyStr(df.columns[c])
                        else -> df.data.getValue(df.columns[c])[i]
                    }
                    val ref = letters(j)+row
                    writer.write(when {
                        value is PyNone || value is PyFloat && value.value.isNaN() -> """<c r="$ref"/>"""
                        value is PyBool -> """<c r="$ref" t="b"><v>${if (value.value) 1 else 0}</v></c>"""
                        value is PyInt || value is PyFloat && value.value.isFinite() ->
                            """<c r="$ref"><v>${value.toPyString()}</v></c>"""
                        else -> {
                            val s = value.toPyString()
                            if (s.length > 32767 || s.any { it.code < 32 && it !in "\r\n\t" }) excelError("Invalid cell text")
                            """<c r="$ref" t="inlineStr"><is><t xml:space="preserve">${xml(s)}</t></is></c>"""
                        }
                    })
                }
                writer.write("</row>")
            }
            writer.write("</sheetData></worksheet>")
            writer.flush()
            zip.closeEntry()
        }
        if (!temp.renameTo(file)) throw PyRuntimeError("OSError", "Could not replace workbook")
    } finally {
        temp.delete()
    }
}

private fun Element.nodes(tag: String): List<Element> {
    val list = getElementsByTagNameNS("*", tag)
    return List(list.length) { list.item(it) as Element }
}

private fun readWorkbook(file: File, kw: Map<String, PyValue>): PyDataFrame = ZipFile(file).use { zip ->
    var remaining = 8 * 1024 * 1024
    fun part(path: String): Element {
        val entry = zip.getEntry(path) ?: excelError("Missing XLSX part $path")
        if (entry.size !in 0L..remaining.toLong()) excelError("Workbook exceeds XML size limit")
        remaining -= entry.size.toInt()
        checkAllocation(entry.size, 20)
        val bytes = ByteArray(entry.size.toInt())
        zip.getInputStream(entry).use { stream ->
            java.io.DataInputStream(stream).readFully(bytes)
            if (stream.read() != -1) excelError("Invalid XLSX entry size")
        }
        val text = bytes.toString(Charsets.UTF_8)
        if ('\u0000' in text || text.contains("<!DOCTYPE", true) || text.contains("<!ENTITY", true))
            excelError("Unsupported XML declaration")
        val parser = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }.newDocumentBuilder()
        parser.setEntityResolver { _, _ -> excelError("External entities are disabled") }
        return parser.parse(org.xml.sax.InputSource(text.reader())).documentElement
    }
    val sheets = part("xl/workbook.xml").nodes("sheet")
    val sheet = when (val name = kw["sheet_name"]) {
        null -> sheets.firstOrNull()
        is PyInt -> sheets.getOrNull(name.toInt())
        is PyStr -> sheets.find { it.getAttribute("name") == name.value }
        else -> null
    } ?: excelError("Unknown worksheet")
    val id = sheet.getAttributeNS(REL,"id")
    val target = part("xl/_rels/workbook.xml.rels").nodes("Relationship")
        .firstOrNull { it.getAttribute("Id") == id && it.getAttribute("TargetMode") != "External" }
        ?.getAttribute("Target") ?: excelError("Missing worksheet")
    val strings = if (zip.getEntry("xl/sharedStrings.xml") == null) emptyList() else
        part("xl/sharedStrings.xml").nodes("si").map { it.nodes("t").joinToString("") { t -> t.textContent } }
    val rows = part(if (target.startsWith('/')) target.drop(1) else "xl/$target").nodes("row")
    val cells = linkedMapOf<Int,Map<Int,PyValue>>()
    var width = 0
    var height = 0
    for (row in rows) {
        val i = row.getAttribute("r").toIntOrNull() ?: height+1
        if (i !in 1..1048576) excelError("Invalid row")
        height = maxOf(i,height)
        val values = mutableMapOf<Int,PyValue>()
        var col = 0
        for (cell in row.nodes("c")) {
            val ref = cell.getAttribute("r").takeWhile { it in 'A'..'Z' }
            if (ref.length > 3) excelError("Invalid column")
            col = if (ref.isEmpty()) col+1 else ref.fold(0) { n, c -> n*26+(c-'A')+1 }
            if (col !in 1..16384) excelError("Invalid column")
            width = maxOf(width,col)
            val v = cell.nodes("v").firstOrNull()?.textContent.orEmpty()
            values[col-1] = when (cell.getAttribute("t")) {
                "inlineStr" -> PyStr(cell.nodes("t").joinToString("") { it.textContent })
                "s" -> PyStr(strings.getOrNull(v.toInt()) ?: excelError("Invalid string index"))
                "b" -> PyBool.of(v == "1" || v == "true")
                "str","d" -> PyStr(v)
                "e" -> PyNone
                else -> v.toLongOrNull()?.let { PyInt(it) } ?: v.toDoubleOrNull()?.let { PyFloat(it) } ?: PyNone
            }
        }
        cells[i-1] = values
    }
    checkAllocation(maxOf(1,width).toLong()*height, 32)
    val first = if (kw["header"] is PyNone || height == 0) 0 else 1
    val indexCol = (kw["index_col"] as? PyInt)?.toInt()
    if (indexCol != null && indexCol !in 0 until width) excelError("Invalid index_col")
    val data = linkedMapOf<String,MutableList<PyValue>>()
    for (j in 0 until width) if (j != indexCol) {
        val raw = if (first == 0) j.toString() else cells[0]?.get(j)?.takeUnless { it is PyNone }?.toPyString()
        val base = raw?.takeIf { it.isNotEmpty() } ?: "Unnamed: $j"
        var name = base
        var suffix = 1
        while (name in data) name = "$base.${suffix++}"
        data[name] = MutableList(height-first) { cells[it+first]?.get(j) ?: PyNone }
    }
    val labels = List(height-first) { if (indexCol == null) PyInt(it) else cells[it+first]?.get(indexCol) ?: PyNone }
    PyDataFrame(data.keys.toMutableList(),data,labels)
}

internal fun workbookFunction(interp: PyInterpreter, df: PyDataFrame? = null): PyBuiltinFunction {
    val name = if (df == null) "read_excel" else "to_excel"
    return PyBuiltinFunction(name) { args, kw, _ ->
        val path = args.firstOrNull() ?: kw[if (df == null) "io" else "excel_writer"]
        if (path !is PyStr || !path.value.endsWith(".xlsx",true)) excelError("Expected an .xlsx workspace path")
        val file = PyStdLib.resolveWorkspaceFile(interp.workspaceDir,path.value)
        val options = if (args.size == 2) kw + ("sheet_name" to args[1]) else kw
        val valid = if (df == null) setOf("io","sheet_name","header","index_col") else setOf("excel_writer","sheet_name","header","index","index_label")
        if (args.size > 2 || options.keys.any { it !in valid }) excelError("Unsupported workbook options")
        if (df == null && options["header"]?.let { it !is PyNone && it.toPyString() != "0" } == true)
            excelError("Only header=0 and header=None are supported")
        try {
            if (df == null) {
                if (!file.isFile) throw PyRuntimeError("FileNotFoundError",path.value)
                readWorkbook(file, options)
            } else {
                writeWorkbook(file, df, options)
                PyNone
            }
        } catch (e: PyRuntimeError) { throw e }
        catch (e: Exception) { throw PyRuntimeError("ValueError", "$name failed: ${e.message}") }
    }
}
