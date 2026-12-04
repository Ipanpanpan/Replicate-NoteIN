package app.penaringan

import java.io.OutputStream
import java.util.Locale

/** Writes one JPEG-backed page at a time. Offsets and stream lengths are tracked as bytes. */
internal class RasterPdfWriter(output: OutputStream, private val pages: Int) {
    private val offsets = LongArray(3 + pages * 4)
    private var writtenPages = 0
    private var position = 0L
    private val stream = object : OutputStream() {
        override fun write(value: Int) {
            output.write(value)
            position++
        }

        override fun write(bytes: ByteArray, offset: Int, length: Int) {
            output.write(bytes, offset, length)
            position += length
        }
    }

    init {
        require(pages > 0)
        text("%PDF-1.4\n")
        stream.write(byteArrayOf('%'.code.toByte(), -30, -29, -49, -45, '\n'.code.toByte()))
        obj(1, "<< /Type /Catalog /Pages 2 0 R >>")
        val refs = (0 until pages).joinToString(" ") { "${3 + it * 4} 0 R" }
        obj(2, "<< /Type /Pages /Count $pages /Kids [$refs] >>")
    }

    fun page(width: Int, height: Int, pixelsWide: Int, pixelsHigh: Int, encode: (OutputStream) -> Unit) {
        check(writtenPages < pages)
        val page = 3 + writtenPages * 4
        val data = page + 1
        val image = page + 2
        val length = page + 3
        obj(
            page,
            "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 $width $height] " +
                "/Resources << /XObject << /Img $image 0 R >> >> /Contents $data 0 R >>",
        )
        val contents = "q\n$width 0 0 $height 0 0 cm\n/Img Do\nQ\n"
        obj(data, "<< /Length ${contents.length} >>\nstream\n${contents}endstream")
        begin(image)
        text(
            "<< /Type /XObject /Subtype /Image /Width $pixelsWide /Height $pixelsHigh " +
                "/ColorSpace /DeviceRGB /BitsPerComponent 8 /Filter /DCTDecode /Length $length 0 R >>\nstream\n",
        )
        val start = position
        encode(stream)
        val byteCount = position - start
        text("\nendstream\nendobj\n")
        obj(length, byteCount.toString())
        writtenPages++
    }

    fun finish() {
        check(writtenPages == pages)
        val crossReference = position
        text("xref\n0 ${offsets.size}\n0000000000 65535 f \n")
        for (i in 1 until offsets.size) text(String.format(Locale.ROOT, "%010d 00000 n \n", offsets[i]))
        text("trailer\n<< /Size ${offsets.size} /Root 1 0 R >>\nstartxref\n$crossReference\n%%EOF\n")
        stream.flush()
    }

    private fun obj(number: Int, body: String) {
        begin(number)
        text("$body\nendobj\n")
    }

    private fun begin(number: Int) {
        offsets[number] = position
        text("$number 0 obj\n")
    }

    private fun text(value: String) = stream.write(value.toByteArray(Charsets.US_ASCII))
}
