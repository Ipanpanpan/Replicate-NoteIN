package app.penaringan

import android.content.Context
import android.database.SQLException
import android.database.sqlite.SQLiteFullException
import android.net.Uri
import android.os.storage.StorageManager
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import androidx.ink.storage.decode
import androidx.ink.strokes.StrokeInputBatch
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.File
import java.io.FileNotFoundException
import java.io.FilterInputStream
import java.io.FilterOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.DigestInputStream
import java.security.DigestOutputStream
import java.security.MessageDigest
import java.util.concurrent.CancellationException
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipException
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/** A problem with a backup, in words for the person making or restoring it. */
internal class BackupException(message: String) : IOException(message)

/** A file inside a backup, with the size and SHA-256 it must have. */
internal class BackupEntry(val name: String, val size: Long, val sha256: String)

internal class BackupDocument(
    val title: String,
    val folderKey: Long?,
    val pageCount: Int,
    val lastPage: Int,
    val ink: BackupEntry,
    val pdf: BackupEntry?,
    val pages: List<LayoutPage>,
)

/** A backup copied into the app and checked, waiting for the person to confirm the restore. */
internal class BackupSummary(
    val file: File,
    val created: Long,
    val folders: Map<Long, String>,
    val documents: List<BackupDocument>,
) {
    val books get() = documents.count { it.pdf == null }
    val imported get() = documents.count { it.pdf != null }
}

/**
 * Saves the whole library to one `.penaringan` file and adds one back. The file is a ZIP archive:
 * - `ink/<n>.bin`: the strokes of document n, as stored, with their samples still encoded.
 * - `files/<n>.pdf`: the PDF of document n when it was imported.
 * - `manifest.json`: folders and documents, with the size and SHA-256 of every other entry. It is
 *   written last, once those are known.
 */
internal class LibraryBackup(
    private val context: Context,
    private val store: ScratchStore,
    private val files: DocumentFiles,
) {
    private val resolver = context.contentResolver

    /** Writes every folder, book, imported document, and stroke to [uri]. Call on the store's worker. */
    fun write(uri: Uri, cancelled: () -> Boolean = { false }, progress: (Int, Int) -> Unit = { _, _ -> }) {
        fun checkCancellation() {
            if (cancelled()) throw CancellationException()
        }
        try {
            val library = store.library()
            val output = openForWriting(uri)
            output.use { out ->
                ZipOutputStream(out.buffered(64 * 1024)).use { zip ->
                    // Imported PDFs are already compressed. Spending time on them gains little.
                    zip.setLevel(Deflater.BEST_SPEED)
                    val documents = JSONArray()
                    library.documents.forEachIndexed { index, document ->
                        checkCancellation()
                        progress(index + 1, library.documents.size)
                        val ink = entry(zip, "ink/$index.bin") { stream ->
                            val data = DataOutputStream(stream)
                            data.writeInt(INK_MAGIC)
                            store.forEachRawMark(document.id) { mark ->
                                data.writeByte(1)
                                data.writeInt(mark.page)
                                data.writeLong(mark.id)
                                data.writeInt(mark.argb)
                                data.writeFloat(mark.width)
                                data.writeBoolean(mark.pressure)
                                data.writeFloat(mark.offsetX)
                                data.writeFloat(mark.offsetY)
                                data.writeInt(mark.samples.size)
                                data.write(mark.samples)
                            }
                            data.writeByte(0)
                            data.flush()
                        }
                        val json = JSONObject()
                            .put("title", document.title)
                            .put("folder", document.folderId ?: JSONObject.NULL)
                            .put("pageCount", document.pageCount)
                            .put("lastPage", document.lastPage)
                            .put("ink", ink.toJson())
                        document.fileName?.let { name ->
                            val pdf = entry(zip, "files/$index.pdf") { stream ->
                                files.storedFile(name).inputStream().use { copy(it, stream, ::checkCancellation) }
                            }
                            json.put("pdf", pdf.toJson())
                            json.put("pages", JSONArray().apply {
                                store.pageLayout(document).forEach { page ->
                                    put(JSONObject()
                                        .put("source", page.sourceIndex ?: JSONObject.NULL)
                                        .put("width", page.blankSize.width)
                                        .put("height", page.blankSize.height))
                                }
                            })
                        }
                        documents.put(json)
                    }
                    checkCancellation()
                    val folders = JSONArray()
                    library.folders.forEach { folders.put(JSONObject().put("key", it.id).put("title", it.title)) }
                    val manifest = JSONObject()
                        .put("format", FORMAT)
                        .put("version", VERSION)
                        .put("app", appVersion())
                        .put("created", System.currentTimeMillis())
                        .put("folders", folders)
                        .put("documents", documents)
                    zip.putNextEntry(ZipEntry(MANIFEST))
                    zip.write(manifest.toString().toByteArray(Charsets.UTF_8))
                    zip.closeEntry()
                }
            }
        } catch (failure: Exception) {
            runCatching { DocumentsContract.deleteDocument(resolver, uri) }
            if (failure is IOException && failure.isOutOfSpace()) {
                throw BackupException("Ruang penyimpanan tidak cukup untuk membuat cadangan.")
            }
            throw failure
        }
    }

    /**
     * Copies the chosen file into the app and checks that it is a backup this version can restore.
     * The copy stays until [restore] uses it, or the caller deletes [BackupSummary.file].
     */
    fun inspect(uri: Uri, cancelled: () -> Boolean = { false }): BackupSummary {
        fun checkCancellation() {
            if (cancelled()) throw CancellationException()
        }
        // Copies from an earlier inspection that was never confirmed.
        context.cacheDir.listFiles { file -> file.name.startsWith(TEMP_PREFIX) }?.forEach { it.delete() }
        val size = runCatching {
            resolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use {
                if (it.moveToFirst() && !it.isNull(0)) it.getLong(0) else null
            }
        }.getOrNull()
        if (size != null) {
            if (size > MAX_BACKUP_BYTES) throw BackupException(TOO_LARGE)
            // The copy, and later the PDFs taken out of it.
            if (freeSpace(context.cacheDir) < 2 * size + SPACE_MARGIN) throw BackupException(NO_SPACE)
        }
        val temp = File.createTempFile(TEMP_PREFIX, ".penaringan", context.cacheDir)
        var kept = false
        try {
            val input = resolver.openInputStream(uri) ?: throw IOException("File tidak bisa dibuka.")
            input.use { source ->
                temp.outputStream().use { copy(source, it, ::checkCancellation, MAX_BACKUP_BYTES) }
            }
            checkCancellation()
            val summary = try {
                ZipFile(temp).use { zip -> readManifest(zip, temp) }
            } catch (_: ZipException) {
                throw BackupException(NOT_A_BACKUP)
            }
            val pdfBytes = summary.documents.sumOf { it.pdf?.size ?: 0L }
            if (freeSpace(context.filesDir) < pdfBytes + SPACE_MARGIN) throw BackupException(NO_SPACE)
            kept = true
            return summary
        } catch (failure: IOException) {
            if (failure.isOutOfSpace()) throw BackupException(NO_SPACE)
            throw failure
        } finally {
            if (!kept) temp.delete()
        }
    }

    /**
     * Adds the folders, books, and documents of a checked backup to the library. Nothing already there
     * changes. A folder whose title is already used is shared. Returns how many documents were added.
     * Either everything is added or nothing is. The copied backup is deleted either way.
     */
    fun restore(summary: BackupSummary, cancelled: () -> Boolean = { false }, progress: (Int, Int) -> Unit = { _, _ -> }): Int {
        fun checkCancellation() {
            if (cancelled()) throw CancellationException()
        }
        val placed = ArrayList<File>()
        var done = false
        try {
            ZipFile(summary.file).use { zip ->
                // PDFs first, outside the transaction, so a damaged one stops the restore before anything is listed.
                val pdfNames = summary.documents.map { document ->
                    document.pdf?.let { pdf ->
                        checkCancellation()
                        val target = files.newStoredFile()
                        placed.add(target)
                        target.outputStream().use { out ->
                            readVerified(zip, pdf) { copy(it, out, ::checkCancellation) }
                        }
                        val pages = files.adopt(target, cancelled)
                        if (document.pages.any { (it.sourceIndex ?: -1) >= pages }) throw BackupException(DAMAGED)
                        target.name
                    }
                }
                store.restore { restorer ->
                    val folderIds = summary.folders.mapValues { (_, title) -> restorer.folder(title) }
                    summary.documents.forEachIndexed { index, document ->
                        checkCancellation()
                        progress(index + 1, summary.documents.size)
                        val id = restorer.document(
                            document.title, pdfNames[index], document.pageCount, document.lastPage,
                            document.folderKey?.let(folderIds::getValue), document.pages,
                        )
                        readVerified(zip, document.ink) { input ->
                            readInk(input, document.pageCount) { restorer.mark(id, it) }
                        }
                    }
                }
            }
            done = true
            return summary.documents.size
        } catch (_: SQLiteFullException) {
            throw BackupException(NO_SPACE)
        } catch (_: SQLException) {
            // Two strokes with the same place, for example. The database refused them, so nothing was added.
            throw BackupException(DAMAGED)
        } catch (failure: IOException) {
            if (failure.isOutOfSpace()) throw BackupException(NO_SPACE)
            throw failure
        } finally {
            if (!done) placed.forEach(files::discard)
            summary.file.delete()
        }
    }

    private fun readManifest(zip: ZipFile, file: File): BackupSummary {
        val entry = zip.getEntry(MANIFEST) ?: throw BackupException(NOT_A_BACKUP)
        if (entry.size > MAX_MANIFEST_BYTES) throw BackupException(DAMAGED)
        val bytes = zip.getInputStream(entry).use { input ->
            val out = java.io.ByteArrayOutputStream()
            copy(input, out, {}, MAX_MANIFEST_BYTES)
            out.toByteArray()
        }
        val json = try {
            JSONObject(bytes.toString(Charsets.UTF_8))
        } catch (_: JSONException) {
            throw BackupException(NOT_A_BACKUP)
        }
        if (json.optString("format") != FORMAT) throw BackupException(NOT_A_BACKUP)
        val version = json.optInt("version", 0)
        if (version > VERSION) {
            throw BackupException("Cadangan ini dibuat oleh PenaRingan versi yang lebih baru. Perbarui aplikasi dulu.")
        }
        if (version < 1) throw BackupException(DAMAGED)
        try {
            val folderList = json.getJSONArray("folders")
            val documentList = json.getJSONArray("documents")
            if (folderList.length() > MAX_ITEMS || documentList.length() > MAX_ITEMS) throw BackupException(DAMAGED)
            val folders = LinkedHashMap<Long, String>()
            for (i in 0 until folderList.length()) {
                val folder = folderList.getJSONObject(i)
                folders[folder.getLong("key")] = cleanTitle(folder.getString("title"), "Folder")
            }
            val documents = List(documentList.length()) { i ->
                val document = documentList.getJSONObject(i)
                val pageCount = document.getInt("pageCount")
                if (pageCount !in 1..DocumentFiles.MAX_PAGES) throw BackupException(DAMAGED)
                val folder = if (document.isNull("folder")) null else document.getLong("folder")
                if (folder != null && folder !in folders) throw BackupException(DAMAGED)
                val pdf = if (document.isNull("pdf")) null else entryOf(zip, document.getJSONObject("pdf"))
                val pages = if (pdf == null) emptyList() else {
                    val list = document.getJSONArray("pages")
                    if (list.length() != pageCount) throw BackupException(DAMAGED)
                    List(pageCount) { index ->
                        val page = list.getJSONObject(index)
                        val source = if (page.isNull("source")) null else page.getInt("source")
                        val size = PageSize(page.getInt("width"), page.getInt("height"))
                        if ((source != null && source !in 0 until MAX_SOURCE_PAGES) ||
                            size.width !in 8..14400 || size.height !in 8..14400
                        ) throw BackupException(DAMAGED)
                        LayoutPage(source, size)
                    }
                }
                BackupDocument(
                    title = cleanTitle(document.getString("title"), "Dokumen"),
                    folderKey = folder,
                    pageCount = pageCount,
                    lastPage = document.optInt("lastPage", 0).coerceIn(0, pageCount - 1),
                    ink = entryOf(zip, document.getJSONObject("ink")),
                    pdf = pdf,
                    pages = pages,
                )
            }
            return BackupSummary(file, json.optLong("created", 0L), folders, documents)
        } catch (_: JSONException) {
            throw BackupException(DAMAGED)
        }
    }

    private fun entryOf(zip: ZipFile, json: JSONObject): BackupEntry {
        val entry = BackupEntry(json.getString("name"), json.getLong("size"), json.getString("sha256"))
        val stored = zip.getEntry(entry.name) ?: throw BackupException(DAMAGED)
        if (entry.size < 0 || (stored.size >= 0 && stored.size != entry.size)) throw BackupException(DAMAGED)
        return entry
    }

    /** Reads an entry, then checks that it had exactly the size and SHA-256 the manifest names. */
    private inline fun <T> readVerified(zip: ZipFile, entry: BackupEntry, read: (InputStream) -> T): T {
        val stored = zip.getEntry(entry.name) ?: throw BackupException(DAMAGED)
        val digest = MessageDigest.getInstance("SHA-256")
        val counted = CountingInputStream(DigestInputStream(zip.getInputStream(stored), digest))
        val result = counted.use { input ->
            val value = try {
                read(input)
            } catch (_: EOFException) {
                throw BackupException(DAMAGED)
            }
            val rest = ByteArray(8 * 1024)
            while (input.read(rest) >= 0) {
                if (counted.count > entry.size) throw BackupException(DAMAGED)
            }
            value
        }
        if (counted.count != entry.size || digest.digest().hex() != entry.sha256) throw BackupException(DAMAGED)
        return result
    }

    private fun readInk(input: InputStream, pageCount: Int, add: (RawMark) -> Unit) {
        val data = DataInputStream(input)
        if (data.readInt() != INK_MAGIC) throw BackupException(DAMAGED)
        while (true) {
            when (data.readByte().toInt()) {
                0 -> return
                1 -> Unit
                else -> throw BackupException(DAMAGED)
            }
            val page = data.readInt()
            val id = data.readLong()
            val argb = data.readInt()
            val width = data.readFloat()
            val pressure = data.readBoolean()
            val offsetX = data.readFloat()
            val offsetY = data.readFloat()
            val length = data.readInt()
            if (page !in 0 until pageCount || length !in 1..MAX_SAMPLE_BYTES ||
                !width.isFinite() || width <= 0f || !offsetX.isFinite() || !offsetY.isFinite()
            ) throw BackupException(DAMAGED)
            val samples = ByteArray(length).also(data::readFully)
            // A stroke that cannot be decoded would stop its page from opening.
            try {
                samples.inputStream().use { StrokeInputBatch.decode(it) }
            } catch (_: Exception) {
                throw BackupException(DAMAGED)
            }
            add(RawMark(page, id, argb, width, pressure, offsetX, offsetY, samples))
        }
    }

    private inline fun entry(zip: ZipOutputStream, name: String, write: (OutputStream) -> Unit): BackupEntry {
        zip.putNextEntry(ZipEntry(name))
        val digest = MessageDigest.getInstance("SHA-256")
        val counted = CountingOutputStream(DigestOutputStream(zip, digest))
        write(counted)
        counted.flush()
        zip.closeEntry()
        return BackupEntry(name, counted.count, digest.digest().hex())
    }

    private fun BackupEntry.toJson() = JSONObject().put("name", name).put("size", size).put("sha256", sha256)

    /** Some storage providers, cloud ones among them, cannot truncate. A new file is empty anyway. */
    private fun openForWriting(uri: Uri): OutputStream {
        val stream = try {
            resolver.openOutputStream(uri, "wt")
        } catch (_: FileNotFoundException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        } ?: resolver.openOutputStream(uri, "w")
        return stream ?: throw IOException("Tujuan tidak bisa ditulis.")
    }

    /**
     * Bytes the app may still write where [dir] is, counting cached files the system would clear. When
     * that cannot be known, the writes themselves find out, and running out is reported the same way.
     */
    private fun freeSpace(dir: File): Long = runCatching {
        val storage = context.getSystemService(StorageManager::class.java)
        storage.getAllocatableBytes(storage.getUuidForPath(dir))
    }.getOrDefault(Long.MAX_VALUE)

    private fun appVersion(): String = runCatching {
        context.packageManager.getPackageInfo(context.packageName, 0).versionName
    }.getOrNull() ?: ""

    private fun copy(input: InputStream, out: OutputStream, checkCancellation: () -> Unit, limit: Long = Long.MAX_VALUE) {
        val buffer = ByteArray(64 * 1024)
        var total = 0L
        while (true) {
            checkCancellation()
            val count = input.read(buffer)
            if (count < 0) return
            total += count
            if (total > limit) throw BackupException(if (limit == MAX_BACKUP_BYTES) TOO_LARGE else DAMAGED)
            out.write(buffer, 0, count)
        }
    }

    private class CountingOutputStream(out: OutputStream) : FilterOutputStream(out) {
        var count = 0L

        override fun write(b: Int) {
            out.write(b)
            count++
        }

        override fun write(b: ByteArray, off: Int, len: Int) {
            out.write(b, off, len)
            count += len
        }

        // The ZIP stream underneath stays open for the next entry.
        override fun close() = flush()
    }

    private class CountingInputStream(input: InputStream) : FilterInputStream(input) {
        var count = 0L

        override fun read(): Int = super.read().also { if (it >= 0) count++ }

        override fun read(b: ByteArray, off: Int, len: Int): Int = super.read(b, off, len).also { if (it > 0) count += it }

        override fun skip(n: Long): Long = throw UnsupportedOperationException()
    }

    companion object {
        private const val FORMAT = "penaringan-backup"
        private const val VERSION = 1
        private const val MANIFEST = "manifest.json"
        private const val TEMP_PREFIX = "restore-"
        private const val INK_MAGIC = 0x50524e31 // "PRN1"
        private const val MAX_ITEMS = 5000
        private const val MAX_SOURCE_PAGES = 100_000
        private const val MAX_MANIFEST_BYTES = 16L * 1024 * 1024
        private const val MAX_SAMPLE_BYTES = 16 * 1024 * 1024
        private const val MAX_BACKUP_BYTES = 4L * 1024 * 1024 * 1024
        private const val SPACE_MARGIN = 64L * 1024 * 1024

        private const val NOT_A_BACKUP = "File ini bukan cadangan PenaRingan."
        private const val DAMAGED = "File cadangan rusak atau tidak lengkap."
        private const val NO_SPACE = "Ruang penyimpanan tidak cukup untuk memulihkan cadangan ini."
        private const val TOO_LARGE = "File cadangan lebih dari 4 GB."

        private fun cleanTitle(value: String, fallback: String) = value.trim().take(128).ifEmpty { fallback }

        private fun ByteArray.hex() = joinToString("") { "%02x".format(it) }

        private fun IOException.isOutOfSpace(): Boolean {
            val text = generateSequence<Throwable>(this) { it.cause }.mapNotNull { it.message }.joinToString(" ")
            return "ENOSPC" in text || "No space left" in text
        }
    }
}
