package app.penaringan

import org.apache.poi.poifs.filesystem.POIFSFileSystem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

class DocumentLogicTest {
    @Test
    fun zoomedPageCanPanVerticallyInBothDirectionsWithoutExposingEmptySpace() {
        val view = PageViewport()
        view.layout(600, 900, PageSize(), 8f)
        assertFalse(view.panBy(0f, -100f))
        view.change(2f, view.centerX, view.centerY)
        val center = view.top
        assertTrue(view.panBy(0f, -100f))
        assertEquals(center - 100f, view.top, 0.001f)
        assertTrue(view.panBy(0f, 100f))
        assertEquals(center, view.top, 0.001f)
        assertTrue(view.panBy(0f, 10000f))
        assertEquals(0f, view.top, 0f)
        assertFalse(view.panBy(0f, 100f))
        assertTrue(view.panBy(0f, -10000f))
        assertEquals(900f - 842f * view.scale, view.top, 0.001f)
    }

    @Test
    fun viewportKeepsThePinchAnchorAndStopsAtPageEdges() {
        val view = PageViewport()
        view.layout(600, 900, PageSize(), 8f)
        val x = (300f - view.left) / view.scale
        val y = (450f - view.top) / view.scale
        view.change(2f, 300f, 450f, 310f, 390f)
        assertEquals(x, (310f - view.left) / view.scale, 0.001f)
        assertEquals(y, (390f - view.top) / view.scale, 0.001f)
        view.change(20f, 310f, 390f, 1e5f, -1e5f)
        assertEquals(4f, view.zoom, 0f)
        assertEquals(0f, view.left, 0f)
        assertEquals(900f - 842f * view.scale, view.top, 0.001f)
        view.change(0.01f, 310f, 390f)
        assertEquals(1f, view.zoom, 0f)
        assertEquals((600f - 595f * view.scale) / 2, view.left, 0.001f)
    }

    @get:Rule
    val temp = TemporaryFolder()

    @Test
    fun lassoSelectsContainedDotsAndLinesCrossingTheBoundary() {
        val polygon = listOf(InkPoint(0f, 0f), InkPoint(20f, 0f), InkPoint(20f, 20f), InkPoint(0f, 20f))
        val lasso = Lasso.closed(polygon)!!
        assertTrue(lasso.contains(InkPoint(10f, 10f)))
        assertTrue(lasso.contains(InkPoint(0f, 10f)))
        assertFalse(lasso.contains(InkPoint(21f, 10f)))
        assertTrue(lasso.crosses(InkPoint(-10f, 10f), InkPoint(30f, 10f)))
        assertFalse(lasso.crosses(InkPoint(-10f, 21f), InkPoint(30f, 21f)))
        assertNull(Lasso.closed(listOf(InkPoint(0f, 0f), InkPoint(10f, 10f), InkPoint(20f, 20f))))
    }

    @Test
    fun pdfHasOrderedPagesAndByteAccurateObjectOffsets() {
        val out = ByteArrayOutputStream()
        val writer = RasterPdfWriter(out, 2)
        val image = checkNotNull(javaClass.getResourceAsStream("/pdf-page.jpg")).use { it.readBytes() }
        writer.page(600, 400, 6, 4) { it.write(image) }
        writer.page(500, 700, 6, 4) { it.write(image) }
        writer.finish()
        val pdf = out.toByteArray()
        val body = pdf.toString(Charsets.ISO_8859_1)
        val xref = body.substringAfterLast("startxref\n").substringBefore('\n').toInt()
        val offsets = body.substring(xref).lines()
        assertEquals(listOf("xref", "0 11"), offsets.take(2))
        for (objectNumber in 1..10) {
            val offset = offsets[objectNumber + 2].substringBefore(' ').toInt()
            assertTrue(body.substring(offset).startsWith("$objectNumber 0 obj\n"))
        }
        assertTrue(body.indexOf("/MediaBox [0 0 600 400]") < body.indexOf("/MediaBox [0 0 500 700]"))

        // Optional output for checking this exact fixture with an independent PDF reader.
        System.getenv("PENARINGAN_TEST_PDF")?.let { java.io.File(it).writeBytes(pdf) }
    }

    @Test
    fun legacyPptUsesSlideOrderAndTextFromTheCurrentEdit() {
        val original = record(0x03ee, 15, record(0x0fa8, 0, "Second".toByteArray()))
        val newer = record(0x03ee, 15, record(0x0fa0, 0, "Pertama".toByteArray(Charsets.UTF_16LE)))
        val list = record(0x0ff0, 15, record(0x03f3, 0, ints(3)) + record(0x03f3, 0, ints(2)))
        val document = record(0x03e8, 15, list)
        val directory = record(0x1772, 0, ints(3 shl 20 or 1, original.size + newer.size, 0, original.size))
        val edit = record(0x0ff5, 0, ints(0, 0, 0, original.size + newer.size + document.size, 1, 4, 0))
        val offset = original.size + newer.size + document.size + directory.size
        val file = temp.newFile("fixture.ppt")
        POIFSFileSystem().use { cfb ->
            cfb.createDocument(ints(0, 0, 20, 0xe391c05f.toInt(), offset).inputStream(), "Current User")
            cfb.createDocument((original + newer + document + directory + edit).inputStream(), "PowerPoint Document")
            file.outputStream().use(cfb::writeFilesystem)
        }
        assertEquals(listOf("Pertama", "Second"), LegacySlides.read(file))
    }

    @Test
    fun canReadAnOptionalPublicPowerPointFixture() {
        val path = System.getenv("PENARINGAN_PUBLIC_PPT") ?: return
        val slides = LegacySlides.read(java.io.File(path))
        assertTrue(slides.isNotEmpty())
        assertNotNull(slides.firstOrNull { it.isNotBlank() })
    }

    private fun record(type: Int, tag: Int, payload: ByteArray): ByteArray =
        ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN)
            .putShort(tag.toShort()).putShort(type.toShort()).putInt(payload.size).array() + payload

    private fun ints(vararg values: Int): ByteArray =
        ByteBuffer.allocate(values.size * 4).order(ByteOrder.LITTLE_ENDIAN).apply {
            values.forEach { putInt(it) }
        }.array()
}
