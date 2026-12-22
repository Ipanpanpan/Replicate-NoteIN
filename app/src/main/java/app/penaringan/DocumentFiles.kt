package app.penaringan

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import androidx.ink.rendering.android.canvas.CanvasStrokeRenderer
import java.io.File
import java.io.IOException
import java.util.Locale
import java.util.UUID
import java.util.concurrent.CancellationException
import kotlin.math.roundToInt
import kotlin.math.sqrt

internal data class PageSize(val width: Int = 595, val height: Int = 842)
internal data class PagePreview(val size: PageSize, val background: Bitmap?)
internal enum class ExportFormat(val mime: String, val extension: String) {
    PDF("application/pdf", "pdf"),
    PNG("image/png", "png"),
}

internal class PageBackgroundPainter {
    private val imagePaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val imageBounds = RectF()
    private val rule = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xffe3e9e3.toInt()
        strokeWidth = 0.65f
    }

    fun draw(canvas: Canvas, size: PageSize, image: Bitmap?) {
        if (image != null) {
            imageBounds.set(0f, 0f, size.width.toFloat(), size.height.toFloat())
            canvas.drawBitmap(image, null, imageBounds, imagePaint)
        } else {
            for (y in 48 until size.height - 33 step 23) {
                canvas.drawLine(24f, y.toFloat(), size.width - 24f, y.toFloat(), rule)
            }
        }
    }
}

internal class DocumentFiles(private val context: Context, private val store: ScratchStore) {
    private val resolver = context.contentResolver
    private val library = File(context.filesDir, "documents")

    fun import(
        uri: Uri,
        folderId: Long? = null,
        presentationAsText: Boolean = false,
        cancelled: () -> Boolean = { false },
    ): DocumentRef {
        fun checkCancellation() {
            if (cancelled()) throw CancellationException()
        }
        val pickedName = if (uri.scheme == "file") uri.lastPathSegment else
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { if (it.moveToFirst()) it.getString(0) else null }
        val format = when (pickedName?.substringAfterLast('.', "")?.lowercase(Locale.ROOT)) {
            "pdf" -> "pdf"
            "ppt" -> "ppt"
            "pptx" -> "pptx"
            "docx" -> "docx"
            else -> when (resolver.getType(uri)) {
                "application/pdf" -> "pdf"
                "application/vnd.ms-powerpoint" -> "ppt"
                "application/vnd.openxmlformats-officedocument.presentationml.presentation" -> "pptx"
                "application/vnd.openxmlformats-officedocument.wordprocessingml.document" -> "docx"
                else -> throw IOException("Format file tidak didukung.")
            }
        }
        val title = pickedName?.substringBeforeLast('.')?.trim()?.take(128)?.ifEmpty { null } ?: "Dokumen"
        check(library.isDirectory || library.mkdirs())
        val source = File.createTempFile("import-", ".tmp", context.cacheDir)
        val target = File(library, "${UUID.randomUUID()}.pdf")
        var stored = false
        try {
            val limit = if (format == "pdf") 64L else 16L
            val input = resolver.openInputStream(uri) ?: throw IOException("File tidak bisa dibuka.")
            input.use {
                source.outputStream().use { out ->
                    val buffer = ByteArray(32 * 1024)
                    var remaining = limit * 1024 * 1024
                    while (true) {
                        checkCancellation()
                        val count = it.read(buffer)
                        if (count < 0) break
                        remaining -= count
                        if (remaining < 0) throw IOException("Ukuran file melebihi $limit MB.")
                        out.write(buffer, 0, count)
                    }
                }
            }
            checkCancellation()
            when {
                format == "pdf" -> source.copyTo(target)
                (format == "ppt" || format == "pptx") && !presentationAsText ->
                    SlideConversion(context).convert(source, format, target, cancelled)
                else -> OfficeImporter.convert(source, format, target)
            }
            checkCancellation()
            val sizes = measure(target, ::checkCancellation)
            checkCancellation()
            saveSizes(target.name, sizes)
            return store.addDocument(title, target.name, sizes.size, folderId).also { stored = true }
        } finally {
            source.delete()
            if (!stored) {
                target.delete()
                sizesFile(target.name).delete()
            }
        }
    }

    /** The stored copy of an imported document, by its file name in the library. */
    fun storedFile(name: String) = File(library, name)

    /** A new, unused place in the library for an imported document's PDF. */
    fun newStoredFile(): File {
        check(library.isDirectory || library.mkdirs())
        return File(library, "${UUID.randomUUID()}.pdf")
    }

    /** Checks a PDF placed with [newStoredFile] and returns its page count. Its page sizes are kept for later. */
    fun adopt(file: File, cancelled: () -> Boolean = { false }): Int {
        val sizes = measure(file) { if (cancelled()) throw CancellationException() }
        saveSizes(file.name, sizes)
        return sizes.size
    }

    /** Removes a PDF from the library that no document lists. */
    fun discard(file: File) {
        file.delete()
        sizesFile(file.name).delete()
    }

    /** Sizes of the pages shown in the editor, in order. */
    fun pageSizes(document: DocumentRef): List<PageSize> {
        val name = document.fileName ?: return List(document.pageCount) { PageSize() }
        val layout = store.pageLayout(document)
        val needed = layout.maxOf { it.sourceIndex ?: -1 }
        val sizes = if (needed < 0) emptyList() else savedSizes(name)?.takeIf { needed < it.size }
            ?: measure(File(library, name)).also { saveSizes(name, it) }
        return layout.map { page -> page.sourceIndex?.let(sizes::get) ?: page.blankSize }
    }

    private fun measure(file: File, beforePage: () -> Unit = {}): List<PageSize> = open(file).use { renderer ->
        if (renderer.pageCount !in 1..MAX_PAGES) throw IOException("Dokumen harus berisi 1–$MAX_PAGES halaman.")
        List(renderer.pageCount) { index ->
            beforePage()
            renderer.openPage(index).use { it.size() }
        }
    }

    // Measuring opens every page, which is slow for long files. Keep the result next to the PDF.
    private fun sizesFile(name: String) = File(library, "$name.sizes")

    private fun savedSizes(name: String): List<PageSize>? = runCatching {
        sizesFile(name).readLines().map { line ->
            val (width, height) = line.split('x').map(String::toInt)
            PageSize(width, height).also { check(width > 0 && height > 0) }
        }
    }.getOrNull()

    /** Losing this file only costs time, so a failure here never blocks opening a document. */
    private fun saveSizes(name: String, sizes: List<PageSize>) {
        runCatching {
            val partial = File(library, "$name.sizes.tmp")
            partial.writeText(sizes.joinToString("\n") { "${it.width}x${it.height}" })
            if (!partial.renameTo(sizesFile(name))) partial.delete()
        }
    }

    /** Renders a page for a view of the given pixel width, within a fixed memory budget per page. */
    fun preview(document: DocumentRef, index: Int, viewWidth: Int = 1600): PagePreview {
        val name = document.fileName ?: return PagePreview(PageSize(), null)
        val layout = store.pageLayout(document)[index]
        val source = layout.sourceIndex ?: return PagePreview(layout.blankSize, null)
        return open(File(library, name)).use { renderer ->
            renderer.openPage(source).use { page ->
                val size = page.size()
                val scale = minOf(
                    viewWidth.coerceAtLeast(1).toDouble() / size.width,
                    sqrt(MAX_PREVIEW_PIXELS / (size.width.toDouble() * size.height)),
                )
                val longest = (maxOf(size.width, size.height) * scale).roundToInt().coerceAtLeast(1)
                PagePreview(size, makeBitmap(size, longest) { bitmap ->
                    page.renderTo(bitmap, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                })
            }
        }
    }

    fun delete(document: DocumentRef) {
        store.deleteDocument(document.id)
        document.fileName?.let {
            File(library, it).delete()
            sizesFile(it).delete()
        }
    }

    fun export(
        document: DocumentRef,
        activePage: Int,
        format: ExportFormat,
        uri: Uri,
        cancelled: () -> Boolean = { false },
        progress: (Int, Int) -> Unit = { _, _ -> },
    ) {
        val temp = File.createTempFile("export-", ".${format.extension}", context.cacheDir)
        fun checkCancellation() {
            if (cancelled()) throw CancellationException()
        }
        try {
            checkCancellation()
            val pdf = document.fileName?.let { open(File(library, it)) }
            val layout = store.pageLayout(document)
            pdf.use { source ->
                val painter = ExportPainter()
                temp.outputStream().buffered().use { out ->
                    if (format == ExportFormat.PNG) {
                        drawPage(document, activePage, source, layout[activePage], painter, maxPixels = 2400) { _, image ->
                            check(image.compress(Bitmap.CompressFormat.PNG, 100, out))
                        }
                    } else {
                        val writer = RasterPdfWriter(out, document.pageCount)
                        for (index in 0 until document.pageCount) {
                            checkCancellation()
                            progress(index + 1, document.pageCount)
                            drawPage(document, index, source, layout[index], painter, maxPixels = 1800) { size, image ->
                                writer.page(size.width, size.height, image.width, image.height) { jpeg ->
                                    check(image.compress(Bitmap.CompressFormat.JPEG, 95, jpeg))
                                }
                            }
                        }
                        writer.finish()
                    }
                }
            }
            checkCancellation()
            val output = resolver.openOutputStream(uri, "wt") ?: throw IOException("Tujuan tidak bisa ditulis.")
            output.use { out ->
                temp.inputStream().use { input ->
                    val buffer = ByteArray(32 * 1024)
                    while (true) {
                        checkCancellation()
                        val count = input.read(buffer)
                        if (count == -1) break
                        out.write(buffer, 0, count)
                    }
                }
            }
        } catch (failure: Exception) {
            runCatching { DocumentsContract.deleteDocument(resolver, uri) }
            throw failure
        } finally {
            temp.delete()
        }
    }

    private inline fun drawPage(
        document: DocumentRef,
        index: Int,
        source: PdfRenderer?,
        layout: LayoutPage,
        painter: ExportPainter,
        maxPixels: Int,
        useBitmap: (PageSize, Bitmap) -> Unit,
    ) {
        // Blank pages, in books or added to an imported document, are drawn as lined paper.
        layout.sourceIndex?.let { source?.openPage(it) }.use { page ->
            val size = page?.size() ?: layout.blankSize
            val marks = store.load(PageKey(document.id, index))
            val bitmap = makeBitmap(size, maxPixels) {
                page?.renderTo(it, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                painter.draw(it, size, page == null, marks)
            }
            try {
                useBitmap(size, bitmap)
            } finally {
                bitmap.recycle()
            }
        }
    }

    private fun open(file: File): PdfRenderer {
        val descriptor = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
        try {
            return PdfRenderer(descriptor)
        } catch (failure: Exception) {
            descriptor.close()
            throw failure
        }
    }

    private fun PdfRenderer.Page.size(): PageSize {
        if (width !in 8..14400 || height !in 8..14400) throw IOException("Ukuran halaman tidak didukung.")
        return PageSize(width, height)
    }

    private fun PdfRenderer.Page.renderTo(bitmap: Bitmap, mode: Int) {
        val matrix = Matrix().apply {
            setScale(bitmap.width.toFloat() / width, bitmap.height.toFloat() / height)
        }
        render(bitmap, null, matrix, mode)
    }

    private inline fun makeBitmap(size: PageSize, longest: Int, render: (Bitmap) -> Unit): Bitmap {
        val scale = longest.toFloat() / maxOf(size.width, size.height)
        val w = (size.width * scale).roundToInt().coerceAtLeast(1)
        val h = (size.height * scale).roundToInt().coerceAtLeast(1)
        val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(Color.WHITE)
        try {
            render(bitmap)
            return bitmap
        } catch (failure: Throwable) {
            bitmap.recycle()
            throw failure
        }
    }

    private class ExportPainter {
        private val strokes = CanvasStrokeRenderer.create()
        private val paper = PageBackgroundPainter()

        fun draw(bitmap: Bitmap, size: PageSize, lined: Boolean, marks: List<InkMark>) {
            val canvas = Canvas(bitmap)
            val transform = Matrix().apply {
                setScale(bitmap.width.toFloat() / size.width, bitmap.height.toFloat() / size.height)
            }
            canvas.concat(transform)
            if (lined) paper.draw(canvas, size, null)
            marks.forEach { strokes.drawMark(canvas, it, transform) }
        }
    }

    companion object {
        const val MAX_PAGES = 300
        private const val MAX_PREVIEW_PIXELS = 4_000_000.0
    }
}
