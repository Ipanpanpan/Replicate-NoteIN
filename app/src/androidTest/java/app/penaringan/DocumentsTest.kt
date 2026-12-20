package app.penaringan

import android.database.sqlite.SQLiteDatabase
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.pdf.PdfDocument
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.ink.brush.InputToolType
import androidx.ink.storage.encode
import androidx.ink.strokes.MutableStrokeInputBatch
import androidx.ink.strokes.Stroke
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class DocumentsTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun deletingBookPagesKeepsTheRemainingInkWithItsPage() {
        val name = "delete-book-${UUID.randomUUID()}.db"
        try {
            ScratchStore(context, name).use { store ->
                val initial = store.addDocument("Empat halaman", null, 4)
                for (index in 0 until 4) {
                    store.apply(PageKey(initial.id, index), MarkEdit(add = listOf(mark().copy(offsetY = index * 10f))))
                }
                val middle = store.deletePage(initial, 1)
                assertEquals(1, middle.lastPage)
                assertEquals(listOf(0f, 20f, 30f), (0..2).map { store.load(PageKey(initial.id, it)).single().offsetY })
                val first = store.deletePage(middle, 0)
                assertEquals(20f, store.load(PageKey(initial.id, 0)).single().offsetY, 0f)
                val last = store.deletePage(first, 1)
                assertEquals(1, last.pageCount)
                assertEquals(0, last.lastPage)
                assertTrue(runCatching { store.deletePage(last, 0) }.isFailure)
                assertTrue(store.load(PageKey(initial.id, 1)).isEmpty())
            }
        } finally {
            context.deleteDatabase(name)
        }
    }

    @Test
    fun insertingBookPagesMovesLaterInkDown() {
        val name = "insert-book-${UUID.randomUUID()}.db"
        try {
            ScratchStore(context, name).use { store ->
                val initial = store.addDocument("Tiga halaman", null, 3)
                for (index in 0 until 3) {
                    store.apply(PageKey(initial.id, index), MarkEdit(add = listOf(mark().copy(offsetY = index * 10f))))
                }
                val middle = store.insertPage(initial, 1)
                assertEquals(4, middle.pageCount)
                assertEquals(1, middle.lastPage)
                assertTrue(store.load(PageKey(initial.id, 1)).isEmpty())
                assertEquals(listOf(10f, 20f), (2..3).map { store.load(PageKey(initial.id, it)).single().offsetY })
                val first = store.insertPage(middle, 0)
                val last = store.insertPage(first, first.pageCount)
                assertEquals(6, last.pageCount)
                assertEquals(
                    listOf(null, 0f, null, 10f, 20f, null),
                    (0 until 6).map { store.load(PageKey(initial.id, it)).singleOrNull()?.offsetY },
                )
                assertTrue(runCatching { store.insertPage(last, 8) }.isFailure)
                assertEquals(List(6) { LayoutPage(null) }, store.pageLayout(last))
            }
        } finally {
            context.deleteDatabase(name)
        }
    }

    @Test
    fun upgradeV4ListsTheRemainingPagesOfImportedDocuments() {
        val name = "layout-${UUID.randomUUID()}.db"
        val dbFile = context.getDatabasePath(name)
        dbFile.parentFile?.mkdirs()
        try {
            SQLiteDatabase.openOrCreateDatabase(dbFile, null).use { db ->
                db.execSQL(
                    """CREATE TABLE marks (document_id INTEGER NOT NULL, page_index INTEGER NOT NULL, id INTEGER NOT NULL,
                       argb INTEGER NOT NULL, width REAL NOT NULL, pressure INTEGER NOT NULL, samples BLOB NOT NULL,
                       offset_x REAL NOT NULL DEFAULT 0, offset_y REAL NOT NULL DEFAULT 0,
                       PRIMARY KEY (document_id, page_index, id))""",
                )
                db.execSQL("CREATE TABLE folders (id INTEGER PRIMARY KEY AUTOINCREMENT, title TEXT NOT NULL)")
                db.execSQL(
                    """CREATE TABLE documents (id INTEGER PRIMARY KEY AUTOINCREMENT, title TEXT NOT NULL,
                       file_name TEXT UNIQUE, page_count INTEGER NOT NULL, last_page INTEGER NOT NULL DEFAULT 0,
                       folder_id INTEGER REFERENCES folders(id))""",
                )
                db.execSQL(
                    """CREATE TABLE hidden_source_pages (
                       document_id INTEGER NOT NULL REFERENCES documents(id) ON DELETE CASCADE,
                       source_index INTEGER NOT NULL CHECK(source_index >= 0), PRIMARY KEY(document_id, source_index))""",
                )
                db.execSQL("INSERT INTO documents(id, title, page_count) VALUES (0, 'Catatan', 2)")
                db.execSQL("INSERT INTO documents(id, title, file_name, page_count) VALUES (3, 'Utuh', 'a.pdf', 2)")
                db.execSQL("INSERT INTO documents(id, title, file_name, page_count) VALUES (4, 'Dipotong', 'b.pdf', 3)")
                db.execSQL("INSERT INTO hidden_source_pages VALUES (4, 0), (4, 3)")
                db.version = 4
            }
            ScratchStore(context, name).use { store ->
                val docs = store.documents().associateBy { it.id }
                assertEquals(List(2) { LayoutPage(null) }, store.pageLayout(docs.getValue(0)))
                assertEquals(listOf(0, 1), store.pageLayout(docs.getValue(3)).map { it.sourceIndex })
                assertEquals(listOf(1, 2, 4), store.pageLayout(docs.getValue(4)).map { it.sourceIndex })
                store.deleteDocument(4)
                val added = store.addDocument("Baru", "c.pdf", 2)
                assertEquals(listOf(0, 1), store.pageLayout(added).map { it.sourceIndex })
            }
        } finally {
            context.deleteDatabase(name)
        }
    }

    @Test
    fun upgradeV2KeepsDocumentIdsAndSupportsFoldersAndSeparateBookPages() {
        val name = "library-${UUID.randomUUID()}.db"
        val dbFile = context.getDatabasePath(name)
        dbFile.parentFile?.mkdirs()
        val ink = mark()
        val samples = ByteArrayOutputStream().also { ink.stroke.inputs.encode(it) }.toByteArray()
        try {
            SQLiteDatabase.openOrCreateDatabase(dbFile, null).use { db ->
                db.execSQL(
                    """CREATE TABLE marks (document_id INTEGER NOT NULL, page_index INTEGER NOT NULL, id INTEGER NOT NULL,
                       argb INTEGER NOT NULL, width REAL NOT NULL, pressure INTEGER NOT NULL, samples BLOB NOT NULL,
                       PRIMARY KEY (document_id, page_index, id))""",
                )
                db.execSQL(
                    """CREATE TABLE documents (id INTEGER PRIMARY KEY AUTOINCREMENT, title TEXT NOT NULL,
                       file_name TEXT NOT NULL UNIQUE, page_count INTEGER NOT NULL)""",
                )
                db.execSQL("INSERT INTO documents(id, title, file_name, page_count) VALUES (7, 'Materi', 'original.pdf', 2)")
                db.execSQL("INSERT INTO marks VALUES (7, 1, 1, ?, 12, 0, ?)", arrayOf(Color.BLACK, samples))
                db.execSQL("INSERT INTO marks VALUES (0, 0, 1, ?, 12, 0, ?)", arrayOf(Color.BLACK, samples))
                db.version = 2
            }
            val id: Long
            val destination: Long
            ScratchStore(context, name).use { store ->
                val old = store.documents().single { it.id == 7L }
                assertEquals("original.pdf", old.fileName)
                assertEquals(2, old.pageCount)
                assertEquals(0f, store.load(PageKey(old.id, 1)).single().offsetX, 0f)
                assertEquals(1L, store.load().single().id)
                val folder = store.addFolder("Semester 1")
                destination = store.addFolder("Arsip")
                val book = store.addDocument("Matematika", null, 1, folder)
                id = book.id
                assertTrue(id > old.id)
                assertTrue(!store.deleteEmptyFolder(folder))
                val grown = store.insertPage(book, book.pageCount)
                assertEquals(2, grown.pageCount)
                val key = PageKey(grown.id, 1)
                val moved = ink.copy(offsetX = 24f, offsetY = 56f)
                store.apply(key, MarkEdit(add = listOf(ink)))
                val edit = MarkEdit(add = listOf(moved), remove = listOf(ink))
                store.apply(key, edit)
                val selection = Lasso.closed(
                    listOf(InkPoint(140f, 140f), InkPoint(210f, 140f), InkPoint(210f, 180f), InkPoint(140f, 180f)),
                )!!
                assertEquals(1, selection.hitMarks(store.load(key)).size)
                store.apply(key, edit.reversed())
                assertTrue(selection.hitMarks(store.load(key)).isEmpty())
                store.apply(key, edit)
                store.setLastPage(book.id, 1)
                store.renameDocument(book.id, "Aljabar")
                store.moveDocument(book.id, destination)
                assertTrue(store.deleteEmptyFolder(folder))
                assertTrue(store.load(PageKey(grown.id, 0)).isEmpty())
            }
            ScratchStore(context, name).use { store ->
                val reopened = store.library().documents.single { it.id == id }
                assertEquals("Aljabar", reopened.title)
                assertEquals(destination, reopened.folderId)
                assertEquals(1, reopened.lastPage)
                assertEquals(56f, store.load(PageKey(id, 1)).single().offsetY, 0f)
            }
        } finally {
            context.deleteDatabase(name)
        }
    }

    @Test
    fun oldInkSurvivesMigrationAndLassoDeleteIsReversible() {
        val name = "migration-${UUID.randomUUID()}.db"
        val dbFile = context.getDatabasePath(name)
        dbFile.parentFile?.mkdirs()
        val ink = mark()
        val encoded = ByteArrayOutputStream().also { ink.stroke.inputs.encode(it) }.toByteArray()
        try {
            SQLiteDatabase.openOrCreateDatabase(dbFile, null).use { db ->
                db.execSQL(
                    "CREATE TABLE marks (id INTEGER PRIMARY KEY, argb INTEGER NOT NULL, width REAL NOT NULL," +
                        " pressure INTEGER NOT NULL, samples BLOB NOT NULL)",
                )
                db.execSQL("INSERT INTO marks VALUES (?, ?, ?, ?, ?)", arrayOf(1, Color.BLACK, 12f, 0, encoded))
                db.version = 1
            }
            ScratchStore(context, name).use { store ->
                val saved = store.load()
                assertEquals(1L, saved.single().id)
                val lasso = Lasso.closed(
                    listOf(InkPoint(50f, 75f), InkPoint(350f, 75f), InkPoint(350f, 130f), InkPoint(50f, 130f)),
                )!!
                val change = MarkEdit(remove = lasso.hitMarks(saved))
                assertEquals(1, change.remove.size)
                store.apply(PageKey(), change)
                assertTrue(store.load().isEmpty())
                store.apply(PageKey(), change.reversed())
                assertEquals(1L, store.load().single().id)
            }
        } finally {
            context.deleteDatabase(name)
        }
    }

    @Test
    fun importsMultipagePdfAndOfficeThenExportsInkToPngAndPdf() {
        val name = "documents-${UUID.randomUUID()}.db"
        val folder = context.cacheDir.resolve(name).apply { mkdir() }
        val copies = ArrayList<DocumentRef>()
        try {
            ScratchStore(context, name).use { store ->
                val documents = DocumentFiles(context, store)
                val source = File(folder, "source.pdf")
                val input = PdfDocument()
                try {
                    listOf(PageSize(400, 300), PageSize(420, 310), PageSize(300, 500)).forEachIndexed { i, size ->
                        val page = input.startPage(PdfDocument.PageInfo.Builder(size.width, size.height, i + 1).create())
                        page.canvas.drawColor(0xffc7eedc.toInt())
                        input.finishPage(page)
                    }
                    source.outputStream().use(input::writeTo)
                } finally {
                    input.close()
                }
                val original = documents.import(Uri.fromFile(source)).also(copies::add)
                assertEquals(3, original.pageCount)
                store.apply(PageKey(original.id, 0), MarkEdit(add = listOf(mark().copy(offsetY = 50f))))
                store.apply(PageKey(original.id, 1), MarkEdit(add = listOf(mark().copy(offsetX = 90f))))
                store.apply(PageKey(original.id, 2), MarkEdit(add = listOf(mark().copy(offsetX = 35f))))
                val document = store.deletePage(original, 1)
                assertEquals(2, document.pageCount)
                assertEquals(listOf(0, 2), store.pageLayout(document).map { it.sourceIndex })
                val sizes = listOf(PageSize(400, 300), PageSize(300, 500))
                assertEquals(sizes, documents.pageSizes(document))
                // Documents imported by older versions have no stored sizes, and a damaged file must not matter.
                val sizesFile = context.filesDir.resolve("documents/${document.fileName}.sizes")
                assertTrue(sizesFile.delete())
                assertEquals(sizes, documents.pageSizes(document))
                assertTrue(sizesFile.exists())
                sizesFile.writeText("400x3")
                assertEquals(sizes, documents.pageSizes(document))
                val preview = documents.preview(document, 1)
                assertEquals(PageSize(300, 500), preview.size)
                preview.background?.recycle()
                assertEquals(35f, store.load(PageKey(document.id, 1)).single().offsetX, 0f)
                PdfRenderer(ParcelFileDescriptor.open(source, ParcelFileDescriptor.MODE_READ_ONLY)).use {
                    assertEquals(3, it.pageCount)
                }

                val png = File(folder, "export.png")
                documents.export(document, 0, ExportFormat.PNG, Uri.fromFile(png))
                val bitmap = checkNotNull(BitmapFactory.decodeFile(png.path))
                try {
                    assertTrue(Color.green(bitmap.getPixel(5, 5)) > 200)
                    assertTrue(Color.green(bitmap.getPixel(bitmap.width / 2, bitmap.height / 2)) < 100)
                    assertTrue(Color.green(bitmap.getPixel(bitmap.width / 2, bitmap.height / 3)) > 200)
                } finally {
                    bitmap.recycle()
                }
                val output = File(folder, "export.pdf")
                documents.export(document, 1, ExportFormat.PDF, Uri.fromFile(output))
                PdfRenderer(ParcelFileDescriptor.open(output, ParcelFileDescriptor.MODE_READ_ONLY)).use { pdf ->
                    assertEquals(2, pdf.pageCount)
                    pdf.openPage(1).use { assertEquals(500, it.height) }
                }

                // A blank page between the two keeps the size it was given, and later ink moves with its page.
                val grown = store.insertPage(document, 1, PageSize(400, 300))
                assertEquals(3, grown.pageCount)
                assertEquals(1, grown.lastPage)
                assertEquals(listOf(0, null, 2), store.pageLayout(grown).map { it.sourceIndex })
                assertEquals(listOf(PageSize(400, 300), PageSize(400, 300), PageSize(300, 500)), documents.pageSizes(grown))
                assertEquals(null, documents.preview(grown, 1).background)
                assertTrue(store.load(PageKey(grown.id, 1)).isEmpty())
                assertEquals(35f, store.load(PageKey(grown.id, 2)).single().offsetX, 0f)
                store.apply(PageKey(grown.id, 1), MarkEdit(add = listOf(mark().copy(offsetY = 70f))))
                documents.export(grown, 1, ExportFormat.PDF, Uri.fromFile(output))
                PdfRenderer(ParcelFileDescriptor.open(output, ParcelFileDescriptor.MODE_READ_ONLY)).use { pdf ->
                    assertEquals(3, pdf.pageCount)
                    pdf.openPage(1).use { assertEquals(300, it.height) }
                    pdf.openPage(2).use { assertEquals(500, it.height) }
                }
                // Removing the original pages leaves only the added one, without opening the PDF.
                val onlyBlank = store.deletePage(store.deletePage(grown, 2), 0)
                assertEquals(listOf<Int?>(null), store.pageLayout(onlyBlank).map { it.sourceIndex })
                assertEquals(listOf(PageSize(400, 300)), documents.pageSizes(onlyBlank))
                assertEquals(70f, store.load(PageKey(onlyBlank.id, 0)).single().offsetY, 0f)

                val docx = File(folder, "word.docx")
                zip(docx, "word/document.xml" to """
                    <w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
                      <w:body><w:p><w:r><w:t>Catatan &amp; materi Word</w:t></w:r></w:p></w:body>
                    </w:document>
                """.trimIndent())
                assertEquals(1, documents.import(Uri.fromFile(docx)).also(copies::add).pageCount)

                val pptx = File(folder, "slides.pptx")
                zip(
                    pptx,
                    "ppt/presentation.xml" to """
                        <p:presentation xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main"
                            xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
                          <p:sldIdLst><p:sldId r:id="second"/><p:sldId r:id="first"/></p:sldIdLst>
                        </p:presentation>
                    """.trimIndent(),
                    "ppt/_rels/presentation.xml.rels" to """
                        <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
                          <Relationship Id="first" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/slide" Target="slides/slide1.xml"/>
                          <Relationship Id="second" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/slide" Target="slides/slide2.xml"/>
                        </Relationships>
                    """.trimIndent(),
                    "ppt/slides/slide1.xml" to slide("Pertama"),
                    "ppt/slides/slide2.xml" to slide("Kedua"),
                )
                assertEquals(2, documents.import(Uri.fromFile(pptx), presentationAsText = true).also(copies::add).pageCount)
            }
        } finally {
            context.deleteDatabase(name)
            copies.forEach { document ->
                document.fileName?.let {
                    context.filesDir.resolve("documents").resolve(it).delete()
                    context.filesDir.resolve("documents").resolve("$it.sizes").delete()
                }
            }
            folder.listFiles()?.forEach { it.delete() }
            folder.delete()
        }
    }

    private fun mark(): InkMark {
        val points = MutableStrokeInputBatch()
            .add(InputToolType.STYLUS, 100f, 100f, 0)
            .add(InputToolType.STYLUS, 300f, 100f, 90)
        return InkMark(1, Stroke(penBrush(Color.BLACK, 12f, false), points), false)
    }

    private fun slide(text: String) = """
        <a:p xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main">
          <a:r><a:t>$text</a:t></a:r>
        </a:p>
    """.trimIndent()

    private fun zip(file: File, vararg parts: Pair<String, String>) {
        ZipOutputStream(file.outputStream()).use { out ->
            parts.forEach { (name, body) ->
                out.putNextEntry(ZipEntry(name))
                out.write(body.toByteArray())
                out.closeEntry()
            }
        }
    }
}
