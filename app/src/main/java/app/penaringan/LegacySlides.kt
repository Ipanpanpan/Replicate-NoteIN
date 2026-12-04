package app.penaringan

import org.apache.poi.poifs.filesystem.POIFSFileSystem
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Reads text and ordering from the active edit of a PowerPoint 97–2003 presentation. */
internal object LegacySlides {
    fun read(file: File): List<String> = POIFSFileSystem(file, true).use { filesystem ->
        val edit = filesystem.createDocumentInputStream("Current User").use {
            val prefix = ByteArray(20)
            it.readFully(prefix)
            val bytes = ByteBuffer.wrap(prefix).order(ByteOrder.LITTLE_ENDIAN)
            // CurrentUserAtom: reject the encrypted variant before parsing the document stream.
            if (bytes.getInt(12) != 0xE391C05F.toInt()) throw IOException("PPT terkunci atau tidak didukung.")
            bytes.getInt(16)
        }
        filesystem.createDocumentInputStream("PowerPoint Document").use {
            check(it.available() in 8..16 * 1024 * 1024)
            val bytes = ByteArray(it.available())
            it.readFully(bytes)
            Parser(bytes).slides(edit)
        }
    }

    private class Parser(private val data: ByteArray) {
        private val bytes = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
        private val offsets = HashMap<Int, Int>()
        private var textUnits = 0

        fun slides(currentEdit: Int): List<String> {
            var position = currentEdit
            val visited = HashSet<Int>()
            var documentId = -1
            while (position != 0) {
                check(visited.add(position) && visited.size <= 1024)
                val edit = record(position)
                check(edit.type == 0x0ff5 && edit.end - edit.body >= 28)
                if (documentId == -1) documentId = bytes.getInt(edit.body + 16)
                val directory = record(bytes.getInt(edit.body + 12))
                check(directory.type == 0x1772 || directory.type == 0x1771)
                readDirectory(directory)
                position = bytes.getInt(edit.body + 8)
            }

            val document = record(offsets.getValue(documentId))
            check(document.type == 0x03e8)
            val slideList = children(document).firstOrNull { it.type == 0x0ff0 && it.instance == 0 }
                ?: throw IOException("PPT tidak memiliki daftar slide yang didukung.")
            val result = ArrayList<String>()
            var slideId: Int? = null
            val outline = ArrayList<String>()
            fun flush() {
                val id = slideId ?: return
                check(result.size < DocumentFiles.MAX_PAGES)
                val slide = record(offsets.getValue(id))
                check(slide.type == 0x03ee)
                val local = ArrayList<String>()
                collectText(slide, local, 0)
                result.add((outline + local.filterNot { it in outline }).joinToString("\n").trim())
                outline.clear()
            }
            for (item in children(slideList)) {
                if (item.type == 0x03f3) {
                    flush()
                    check(item.end - item.body >= 4)
                    slideId = bytes.getInt(item.body)
                } else if (slideId != null) {
                    text(item)?.let(outline::add)
                }
            }
            flush()
            return result
        }

        private fun readDirectory(directory: Record) {
            var position = directory.body
            while (position < directory.end) {
                check(directory.end - position >= 4)
                val header = bytes.getInt(position)
                val baseId = header and 0xfffff
                val count = header ushr 20
                position += 4
                check(count > 0 && directory.end - position >= count * 4)
                repeat(count) { i ->
                    offsets.putIfAbsent(baseId + i, bytes.getInt(position))
                    position += 4
                }
            }
        }

        private fun collectText(parent: Record, texts: MutableList<String>, depth: Int) {
            check(depth < 32)
            for (child in children(parent)) {
                val text = text(child)
                if (text != null) texts.add(text)
                else if (child.container || child.type == 0xf00d) collectText(child, texts, depth + 1)
            }
        }

        private fun text(record: Record): String? {
            val encoding = when (record.type) {
                0x0fa0 -> Charsets.UTF_16LE
                0x0fa8 -> Charsets.ISO_8859_1
                else -> return null
            }
            val length = record.end - record.body
            textUnits += length
            check(textUnits <= 1_000_000)
            return String(data, record.body, length, encoding).replace('\r', '\n').replace('\u000b', '\n')
                .trim().ifEmpty { null }
        }

        private fun children(record: Record) = sequence {
            var cursor = record.body
            while (cursor < record.end) {
                val child = record(cursor, record.end)
                yield(child)
                cursor = child.end
            }
        }

        private fun record(offset: Int, limit: Int = data.size): Record {
            check(offset >= 0 && limit - offset >= 8)
            val tag = bytes.getShort(offset).toInt() and 0xffff
            val type = bytes.getShort(offset + 2).toInt() and 0xffff
            val length = bytes.getInt(offset + 4)
            val body = offset + 8
            check(length in 0..(limit - body))
            return Record(type, tag ushr 4, tag and 15 == 15, body, body + length)
        }
    }

    private data class Record(
        val type: Int, val instance: Int, val container: Boolean, val body: Int, val end: Int,
    )
}
