package app.penaringan

import android.graphics.Color
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.util.Xml
import org.xmlpull.v1.XmlPullParser
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.util.zip.ZipFile

/** Reflows readable Office text into static pages, entirely on-device. */
internal object OfficeImporter {
    private const val MAX_TEXT = 300_000
    private const val MAX_XML = 4 * 1024 * 1024
    private const val WORD_NS = "http://schemas.openxmlformats.org/wordprocessingml/2006/main"
    private const val DRAWING_NS = "http://schemas.openxmlformats.org/drawingml/2006/main"
    private const val PRESENTATION_NS = "http://schemas.openxmlformats.org/presentationml/2006/main"
    private const val REL_NS = "http://schemas.openxmlformats.org/officeDocument/2006/relationships"
    private const val PACKAGE_REL_NS = "http://schemas.openxmlformats.org/package/2006/relationships"

    fun convert(file: File, format: String, target: File) {
        val texts = when (format) {
            "docx" -> ZipFile(file).use { listOf(paragraphs(it, "word/document.xml", WORD_NS)) }
            "pptx" -> ZipFile(file).use(::presentation)
            "ppt" -> LegacySlides.read(file)
            else -> error("Unsupported Office format")
        }
        if (texts.none { it.isNotBlank() }) throw IOException("Tidak ada teks yang dapat diimpor. Ubah dokumen menjadi PDF.")
        if (texts.sumOf { it.length } > MAX_TEXT) throw IOException("Isi teks dokumen terlalu panjang.")
        val pdf = PdfDocument()
        try {
            val word = format == "docx"
            val size = if (word) PageSize() else PageSize(960, 540)
            val paint = TextPaint(TextPaint.ANTI_ALIAS_FLAG).apply {
                color = 0xff202322.toInt()
                textSize = if (word) 13f else 22f
                typeface = Typeface.create("sans-serif", Typeface.NORMAL)
            }
            val margin = if (word) 42 else 54
            var pageNumber = 0
            texts.forEachIndexed { index, text ->
                val layoutText = text.ifBlank { "Slide ${index + 1}: tidak ada teks untuk ditampilkan." }
                val layout = StaticLayout.Builder.obtain(layoutText, 0, layoutText.length, paint, size.width - 2 * margin)
                    .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                    .setIncludePad(false)
                    .setLineSpacing(if (word) 4f else 8f, 1f)
                    .build()
                val available = size.height - 2 * margin
                var start = 0
                while (start < layout.lineCount) {
                    if (pageNumber >= DocumentFiles.MAX_PAGES) throw IOException("Dokumen terlalu banyak halaman.")
                    val top = layout.getLineTop(start)
                    var end = start + 1
                    while (end < layout.lineCount && layout.getLineBottom(end) - top <= available) end++
                    val page = pdf.startPage(PdfDocument.PageInfo.Builder(size.width, size.height, ++pageNumber).create())
                    val canvas = page.canvas
                    canvas.drawColor(Color.WHITE)
                    canvas.save()
                    canvas.clipRect(margin, margin, size.width - margin, margin + layout.getLineTop(end) - top)
                    canvas.translate(margin.toFloat(), (margin - top).toFloat())
                    layout.draw(canvas)
                    canvas.restore()
                    pdf.finishPage(page)
                    start = end
                }
            }
            target.outputStream().use(pdf::writeTo)
        } finally {
            pdf.close()
        }
    }

    private fun presentation(zip: ZipFile): List<String> {
        val links = HashMap<String, String>()
        visit(zip, "ppt/_rels/presentation.xml.rels") { xml, event ->
            if (event == XmlPullParser.START_TAG && xml.namespace == PACKAGE_REL_NS &&
                xml.name == "Relationship" && xml.getAttributeValue(null, "Type").orEmpty().endsWith("/slide") &&
                xml.getAttributeValue(null, "TargetMode") != "External"
            ) {
                val id = xml.getAttributeValue(null, "Id") ?: return@visit
                val raw = xml.getAttributeValue(null, "Target") ?: return@visit
                val path = if (raw.startsWith('/')) raw.drop(1) else "ppt/$raw"
                if (".." !in path.split('/') && path.startsWith("ppt/slides/")) links[id] = path
            }
        }
        val slidePaths = ArrayList<String>()
        visit(zip, "ppt/presentation.xml") { xml, event ->
            if (event == XmlPullParser.START_TAG && matches(xml.namespace, PRESENTATION_NS) && xml.name == "sldId") {
                check(slidePaths.size < DocumentFiles.MAX_PAGES)
                val id = xml.getAttributeValue(REL_NS, "id")
                    ?: xml.getAttributeValue("http://purl.oclc.org/ooxml/officeDocument/relationships", "id")
                slidePaths.add(links[id] ?: throw IOException("Daftar slide PowerPoint tidak lengkap."))
            }
        }
        var characters = 0
        var totalXml = 0L
        return slidePaths.map { path ->
            totalXml += zip.getEntry(path)?.size?.coerceAtLeast(0) ?: 0
            if (totalXml > 24L * 1024 * 1024) throw IOException("Isi PowerPoint melebihi batas impor.")
            paragraphs(zip, path, DRAWING_NS).also {
                characters += it.length
                if (characters > MAX_TEXT) throw IOException("Isi teks dokumen terlalu panjang.")
            }
        }
    }

    private fun paragraphs(zip: ZipFile, path: String, namespace: String): String {
        val result = StringBuilder()
        var paragraph = 0
        var textDepth = -1
        visit(zip, path) { xml, event ->
            when (event) {
                XmlPullParser.START_TAG -> if (matches(xml.namespace, namespace)) {
                    when (xml.name) {
                        "p" -> paragraph++
                        "t" -> if (paragraph > 0) textDepth = xml.depth
                        "br", "cr" -> if (paragraph > 0) result.append('\n')
                        "tab" -> if (paragraph > 0) result.append("    ")
                    }
                }
                XmlPullParser.TEXT, XmlPullParser.CDSECT, XmlPullParser.ENTITY_REF -> {
                    if (textDepth != -1) result.append(xml.text.orEmpty())
                }
                XmlPullParser.END_TAG -> if (matches(xml.namespace, namespace)) {
                    if (xml.name == "t" && xml.depth == textDepth) textDepth = -1
                    if (xml.name == "p" && paragraph > 0) {
                        paragraph--
                        result.append('\n')
                    }
                }
            }
            if (result.length > MAX_TEXT) throw IOException("Isi teks dokumen terlalu panjang.")
        }
        return result.toString().trim()
    }

    private fun matches(actual: String?, expected: String): Boolean =
        actual == expected || actual == expected
            .replace("schemas.openxmlformats.org", "purl.oclc.org/ooxml").removeSuffix("/2006/main")
            .let { "$it/main" }

    private fun visit(zip: ZipFile, path: String, handle: (XmlPullParser, Int) -> Unit) {
        val entry = zip.getEntry(path) ?: throw IOException("Berkas Office tidak lengkap.")
        val bytes = zip.getInputStream(entry).use { input ->
            val output = ByteArrayOutputStream()
            val buffer = ByteArray(8192)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                if (output.size() + count > MAX_XML) throw IOException("Bagian dokumen melebihi batas ukuran.")
                output.write(buffer, 0, count)
            }
            output.toByteArray()
        }
        val xml = Xml.newPullParser().apply {
            setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, true)
            setFeature(XmlPullParser.FEATURE_PROCESS_DOCDECL, false)
            setInput(bytes.inputStream(), null)
        }
        var event = xml.nextToken()
        while (event != XmlPullParser.END_DOCUMENT) {
            if (event == XmlPullParser.DOCDECL || xml.depth > 96) throw IOException("Struktur Office tidak didukung.")
            handle(xml, event)
            event = xml.nextToken()
        }
    }
}
