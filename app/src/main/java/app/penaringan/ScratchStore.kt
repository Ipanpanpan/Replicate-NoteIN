package app.penaringan

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import androidx.ink.brush.Brush
import androidx.ink.brush.StockBrushes
import androidx.ink.storage.decode
import androidx.ink.storage.encode
import androidx.ink.strokes.Stroke
import androidx.ink.strokes.StrokeInputBatch
import java.io.ByteArrayOutputStream
import java.util.concurrent.Executors

internal data class InkMark(
    val id: Long, val stroke: Stroke, val pressure: Boolean, val offsetX: Float = 0f, val offsetY: Float = 0f,
)
internal data class PageKey(val documentId: Long = 0L, val index: Int = 0)
internal data class DocumentRef(
    val id: Long, val title: String, val fileName: String?, val pageCount: Int,
    val folderId: Long? = null, val lastPage: Int = 0,
) {
    companion object {
        val scratch = DocumentRef(0, "Catatan", null, 1)
    }
}

/** One page of an imported document: a page of its PDF, or a blank page added in the app. */
internal data class LayoutPage(val sourceIndex: Int?, val blankSize: PageSize = PageSize())

internal data class NoteFolder(val id: Long, val title: String)
internal data class NotebookLibrary(val documents: List<DocumentRef>, val folders: List<NoteFolder>)

/** A stored stroke as its table columns, with its samples still encoded. Backups copy these as they are. */
internal class RawMark(
    val page: Int, val id: Long, val argb: Int, val width: Float, val pressure: Boolean,
    val offsetX: Float, val offsetY: Float, val samples: ByteArray,
)

internal data class MarkEdit(val add: List<InkMark> = emptyList(), val remove: List<InkMark> = emptyList()) {
    fun reversed() = MarkEdit(remove, add)
}

internal fun penBrush(color: Int, size: Float, pressure: Boolean): Brush =
    Brush.createWithColorIntArgb(
        family = if (pressure) StockBrushes.pressurePen() else StockBrushes.marker(),
        colorIntArgb = color,
        size = size,
        epsilon = 0.2f,
    )

internal class ScratchStore(context: Context, name: String = "scratch-v1.db") :
    SQLiteOpenHelper(context.applicationContext, name, null, 5) {

    override fun onConfigure(db: SQLiteDatabase) {
        db.setForeignKeyConstraintsEnabled(true)
    }

    override fun onCreate(db: SQLiteDatabase) {
        createMarks(db)
        createLibrary(db)
        createPageLayout(db)
    }

    /**
     * The pages of each imported document, in editor order. A row without a source index is a blank
     * page added in the app, with its own size. Books have no rows: all their pages are blank.
     */
    private fun createPageLayout(db: SQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE document_pages (
                 document_id INTEGER NOT NULL REFERENCES documents(id) ON DELETE CASCADE,
                 position INTEGER NOT NULL,
                 source_index INTEGER CHECK(source_index >= 0),
                 width INTEGER NOT NULL DEFAULT 595, height INTEGER NOT NULL DEFAULT 842,
                 PRIMARY KEY(document_id, position)
               )""",
        )
    }

    private fun createMarks(db: SQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE marks (
                 document_id INTEGER NOT NULL, page_index INTEGER NOT NULL, id INTEGER NOT NULL,
                 argb INTEGER NOT NULL, width REAL NOT NULL, pressure INTEGER NOT NULL,
                 samples BLOB NOT NULL, offset_x REAL NOT NULL DEFAULT 0, offset_y REAL NOT NULL DEFAULT 0,
                 PRIMARY KEY (document_id, page_index, id)
               )""",
        )
    }

    private fun createLibrary(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE folders (id INTEGER PRIMARY KEY AUTOINCREMENT, title TEXT NOT NULL)")
        db.execSQL(
            """CREATE TABLE documents (
                 id INTEGER PRIMARY KEY AUTOINCREMENT, title TEXT NOT NULL,
                 file_name TEXT UNIQUE, page_count INTEGER NOT NULL, last_page INTEGER NOT NULL DEFAULT 0,
                 folder_id INTEGER REFERENCES folders(id)
               )""",
        )
        db.execSQL("INSERT INTO documents(id, title, page_count) VALUES (0, 'Catatan', 1)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        check(oldVersion in 1..4 && newVersion == 5)
        if (oldVersion == 1) {
            db.execSQL("ALTER TABLE marks RENAME TO marks_v1")
            createMarks(db)
            createLibrary(db)
            db.execSQL(
                """INSERT INTO marks(document_id, page_index, id, argb, width, pressure, samples)
                   SELECT 0, 0, id, argb, width, pressure, samples FROM marks_v1""",
            )
            db.execSQL("DROP TABLE marks_v1")
        } else if (oldVersion == 2) {
            db.execSQL("ALTER TABLE marks ADD COLUMN offset_x REAL NOT NULL DEFAULT 0")
            db.execSQL("ALTER TABLE marks ADD COLUMN offset_y REAL NOT NULL DEFAULT 0")
            db.execSQL("ALTER TABLE documents RENAME TO documents_v2")
            createLibrary(db)
            db.execSQL(
                """INSERT INTO documents(id, title, file_name, page_count)
                   SELECT id, title, file_name, page_count FROM documents_v2""",
            )
            db.execSQL("DROP TABLE documents_v2")
        }
        createPageLayout(db)
        // Version 4 hid deleted PDF pages instead of listing the pages that remain.
        val hidden = HashMap<Long, MutableSet<Int>>()
        if (oldVersion == 4) {
            db.rawQuery("SELECT document_id, source_index FROM hidden_source_pages", null).use { cursor ->
                while (cursor.moveToNext()) hidden.getOrPut(cursor.getLong(0)) { HashSet() }.add(cursor.getInt(1))
            }
            db.execSQL("DROP TABLE hidden_source_pages")
        }
        db.rawQuery("SELECT id, page_count FROM documents WHERE file_name IS NOT NULL", null).use { cursor ->
            while (cursor.moveToNext()) {
                val id = cursor.getLong(0)
                val count = cursor.getInt(1)
                val skip = hidden[id].orEmpty()
                val visible = (0 until count + skip.size).filterNot(skip::contains)
                check(visible.size == count)
                visible.forEachIndexed { position, source -> insertLayout(db, id, position, LayoutPage(source)) }
            }
        }
    }

    fun documents(): List<DocumentRef> = readableDatabase.rawQuery(
        "SELECT id, title, file_name, page_count, folder_id, last_page FROM documents ORDER BY title COLLATE NOCASE, id", null,
    ).use { cursor ->
        buildList {
            while (cursor.moveToNext()) {
                add(DocumentRef(
                    cursor.getLong(0), cursor.getString(1), cursor.getString(2), cursor.getInt(3),
                    if (cursor.isNull(4)) null else cursor.getLong(4), cursor.getInt(5),
                ))
            }
        }
    }

    fun library(): NotebookLibrary {
        val folders = readableDatabase.rawQuery(
            "SELECT id, title FROM folders ORDER BY title COLLATE NOCASE, id", null,
        ).use { cursor ->
            buildList { while (cursor.moveToNext()) add(NoteFolder(cursor.getLong(0), cursor.getString(1))) }
        }
        return NotebookLibrary(documents(), folders)
    }

    fun addDocument(title: String, fileName: String?, pageCount: Int, folderId: Long? = null): DocumentRef {
        var id = 0L
        transaction { db ->
            id = db.insertOrThrow("documents", null, ContentValues().apply {
                put("title", title)
                put("file_name", fileName)
                put("page_count", pageCount)
                put("folder_id", folderId)
            })
            if (fileName != null) repeat(pageCount) { insertLayout(db, id, it, LayoutPage(it)) }
        }
        return DocumentRef(id, title, fileName, pageCount, folderId)
    }

    fun addFolder(title: String): Long = writableDatabase.insertOrThrow(
        "folders", null, ContentValues().apply { put("title", title) },
    )

    fun renameFolder(id: Long, title: String) {
        check(writableDatabase.update("folders", ContentValues().apply { put("title", title) }, "id = ?", id.arg()) == 1)
    }

    fun deleteEmptyFolder(id: Long): Boolean = writableDatabase.delete(
        "folders", "id = ? AND NOT EXISTS (SELECT 1 FROM documents WHERE folder_id = ?)", id.arg() + id.toString(),
    ) == 1

    fun renameDocument(id: Long, title: String) {
        updateDocument(id, ContentValues().apply { put("title", title) })
    }

    fun moveDocument(id: Long, folderId: Long?) {
        updateDocument(id, ContentValues().apply { put("folder_id", folderId) })
    }

    fun setLastPage(id: Long, page: Int) {
        updateDocument(id, ContentValues().apply { put("last_page", page) })
    }

    /** What each editor position shows. Book pages are always blank. */
    fun pageLayout(document: DocumentRef): List<LayoutPage> {
        if (document.fileName == null) return List(document.pageCount) { LayoutPage(null) }
        return readableDatabase.rawQuery(
            "SELECT source_index, width, height FROM document_pages WHERE document_id = ? ORDER BY position",
            document.id.arg(),
        ).use { cursor ->
            buildList {
                while (cursor.moveToNext()) {
                    add(LayoutPage(
                        if (cursor.isNull(0)) null else cursor.getInt(0),
                        PageSize(cursor.getInt(1), cursor.getInt(2)),
                    ))
                }
            }
        }.also { check(it.size == document.pageCount) }
    }

    /** Adds a blank page that becomes page [index]. Later pages move down with their ink. */
    fun insertPage(document: DocumentRef, index: Int, size: PageSize = PageSize()): DocumentRef {
        require(index in 0..document.pageCount && document.pageCount < DocumentFiles.MAX_PAGES)
        val updated = document.copy(pageCount = document.pageCount + 1, lastPage = index)
        transaction { db ->
            changePageCount(db, document, updated)
            shift(db, "marks", "page_index", document.id, from = index, by = 1)
            if (document.fileName != null) {
                shift(db, "document_pages", "position", document.id, from = index, by = 1)
                insertLayout(db, document.id, index, LayoutPage(null, size))
            }
        }
        return updated
    }

    fun deletePage(document: DocumentRef, index: Int): DocumentRef {
        require(document.pageCount > 1 && index in 0 until document.pageCount)
        val updated = document.copy(pageCount = document.pageCount - 1, lastPage = minOf(index, document.pageCount - 2))
        transaction { db ->
            changePageCount(db, document, updated)
            // The page stays in the imported PDF file, but is no longer listed.
            if (document.fileName != null) {
                val removed = db.delete(
                    "document_pages", "document_id = ? AND position = ?", PageKey(document.id, index).arguments(),
                )
                check(removed == 1)
                shift(db, "document_pages", "position", document.id, from = index + 1, by = -1)
            }
            db.delete("marks", PAGE_CLAUSE, PageKey(document.id, index).arguments())
            shift(db, "marks", "page_index", document.id, from = index + 1, by = -1)
        }
        return updated
    }

    private fun changePageCount(db: SQLiteDatabase, old: DocumentRef, new: DocumentRef) {
        val count = db.update("documents", ContentValues().apply {
            put("page_count", new.pageCount)
            put("last_page", new.lastPage)
        }, "id = ? AND page_count = ?", old.id.arg() + old.pageCount.toString())
        check(count == 1)
    }

    /**
     * Moves the rows at or after [from] by [by]. They pass through negative values first, so two rows
     * never share a key while the update runs.
     */
    private fun shift(db: SQLiteDatabase, table: String, column: String, documentId: Long, from: Int, by: Int) {
        db.execSQL(
            "UPDATE $table SET $column = -($column + ?) - 1 WHERE document_id = ? AND $column >= ?",
            arrayOf<Any>(by, documentId, from),
        )
        db.execSQL("UPDATE $table SET $column = -$column - 1 WHERE document_id = ? AND $column < 0", arrayOf(documentId))
    }

    private fun insertLayout(db: SQLiteDatabase, documentId: Long, position: Int, page: LayoutPage) {
        db.insertOrThrow("document_pages", null, ContentValues().apply {
            put("document_id", documentId)
            put("position", position)
            put("source_index", page.sourceIndex)
            put("width", page.blankSize.width)
            put("height", page.blankSize.height)
        })
    }

    fun deleteDocument(id: Long) = transaction { db ->
        db.delete("marks", "document_id = ?", id.arg())
        check(db.delete("documents", "id = ?", id.arg()) == 1)
    }

    private fun updateDocument(id: Long, values: ContentValues) {
        check(writableDatabase.update("documents", values, "id = ?", id.arg()) == 1)
    }

    private fun Long.arg() = arrayOf(toString())

    fun load(key: PageKey = PageKey()): List<InkMark> = readableDatabase.rawQuery(
        "SELECT id, argb, width, pressure, samples, offset_x, offset_y FROM marks WHERE $PAGE_CLAUSE ORDER BY id",
        key.arguments(),
    ).use { cursor ->
        buildList {
            while (cursor.moveToNext()) {
                val pressure = cursor.getInt(3) != 0
                val brush = penBrush(cursor.getInt(1), cursor.getFloat(2), pressure)
                val inputs = cursor.getBlob(4).inputStream().use { StrokeInputBatch.decode(it) }
                add(InkMark(cursor.getLong(0), Stroke(brush, inputs), pressure, cursor.getFloat(5), cursor.getFloat(6)))
            }
        }
    }

    fun apply(key: PageKey, edit: MarkEdit) = transaction { db ->
        edit.remove.forEach {
            db.delete("marks", "$PAGE_CLAUSE AND id = ?", key.arguments() + it.id.toString())
        }
        edit.add.forEach { insert(db, key, it) }
    }

    fun clear(key: PageKey = PageKey()) {
        writableDatabase.delete("marks", PAGE_CLAUSE, key.arguments())
    }

    fun replace(key: PageKey, marks: List<InkMark>) = transaction { db ->
        db.delete("marks", PAGE_CLAUSE, key.arguments())
        marks.forEach { insert(db, key, it) }
    }

    private fun PageKey.arguments() = arrayOf(documentId.toString(), index.toString())

    /** Every stroke of a document, page by page, without decoding it. */
    fun forEachRawMark(documentId: Long, action: (RawMark) -> Unit) {
        readableDatabase.rawQuery(
            """SELECT page_index, id, argb, width, pressure, offset_x, offset_y, samples FROM marks
               WHERE document_id = ? ORDER BY page_index, id""",
            documentId.arg(),
        ).use { cursor ->
            while (cursor.moveToNext()) {
                action(RawMark(
                    cursor.getInt(0), cursor.getLong(1), cursor.getInt(2), cursor.getFloat(3), cursor.getInt(4) != 0,
                    cursor.getFloat(5), cursor.getFloat(6), cursor.getBlob(7),
                ))
            }
        }
    }

    /** Adds the contents of a backup in one transaction: everything [fill] adds, or nothing if it throws. */
    fun restore(fill: (Restorer) -> Unit) = transaction { db -> fill(Restorer(db)) }

    inner class Restorer internal constructor(private val db: SQLiteDatabase) {
        /** A folder with this title, the one already there if the title matches regardless of case. */
        fun folder(title: String): Long {
            db.rawQuery("SELECT id FROM folders WHERE title = ? COLLATE NOCASE ORDER BY id LIMIT 1", arrayOf(title)).use {
                if (it.moveToFirst()) return it.getLong(0)
            }
            return db.insertOrThrow("folders", null, ContentValues().apply { put("title", title) })
        }

        fun document(
            title: String, fileName: String?, pageCount: Int, lastPage: Int, folderId: Long?, layout: List<LayoutPage>,
        ): Long {
            require(fileName == null || layout.size == pageCount)
            val id = db.insertOrThrow("documents", null, ContentValues().apply {
                put("title", title)
                put("file_name", fileName)
                put("page_count", pageCount)
                put("last_page", lastPage)
                put("folder_id", folderId)
            })
            if (fileName != null) layout.forEachIndexed { position, page -> insertLayout(db, id, position, page) }
            return id
        }

        fun mark(documentId: Long, mark: RawMark) {
            db.insertOrThrow("marks", null, ContentValues().apply {
                put("document_id", documentId)
                put("page_index", mark.page)
                put("id", mark.id)
                put("argb", mark.argb)
                put("width", mark.width)
                put("pressure", if (mark.pressure) 1 else 0)
                put("samples", mark.samples)
                put("offset_x", mark.offsetX)
                put("offset_y", mark.offsetY)
            })
        }
    }

    private fun insert(db: SQLiteDatabase, key: PageKey, mark: InkMark) {
        val samples = ByteArrayOutputStream().apply { mark.stroke.inputs.encode(this) }
        db.insertOrThrow("marks", null, ContentValues().apply {
            put("document_id", key.documentId)
            put("page_index", key.index)
            put("id", mark.id)
            put("argb", mark.stroke.brush.colorIntArgb)
            put("width", mark.stroke.brush.size)
            put("pressure", if (mark.pressure) 1 else 0)
            put("samples", samples.toByteArray())
            put("offset_x", mark.offsetX)
            put("offset_y", mark.offsetY)
        })
    }

    private inline fun transaction(action: (SQLiteDatabase) -> Unit) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            action(db)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    companion object {
        private const val PAGE_CLAUSE = "document_id = ? AND page_index = ?"
        val worker = Executors.newSingleThreadExecutor()
    }
}
