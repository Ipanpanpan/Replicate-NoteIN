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
    private fun viewport(vararg sizes: PageSize, width: Int = 600, height: Int = 900) = PageViewport().apply {
        layout(width, height, 10f)
        setPages(sizes.toList(), 0)
    }

    @Test
    fun pagesStackDownwardsAtTheSameWidthAndScrollBothWays() {
        // 580 pixels wide: the first page is 1160 tall, the second 290, the third 1160.
        val view = viewport(PageSize(500, 1000), PageSize(1000, 500), PageSize(500, 1000))
        assertEquals(1f, view.zoom, 0f)
        assertEquals(10f, view.top(0), 0.01f)
        assertEquals(1170f, view.bottom(0), 0.01f)
        assertEquals(1190f, view.top(1), 0.01f)
        assertEquals(1480f, view.bottom(1), 0.01f)
        assertEquals(0..0, view.visiblePages())
        assertFalse(view.panBy(0f, 50f))
        assertTrue(view.panBy(0f, -800f))
        assertEquals(0..2, view.visiblePages())
        assertEquals(1, view.current)
        assertEquals(1, view.hitPage(300f, 500f))
        assertNull(view.hitPage(300f, 380f))
        assertNull(view.hitPage(5f, 500f))
        assertTrue(view.panBy(0f, 800f))
        assertEquals(10f, view.top(0), 0.01f)
        assertTrue(view.panBy(0f, -1e6f))
        assertEquals(890f, view.bottom(2), 0.01f)
        assertEquals(2, view.current)
        assertFalse(view.panBy(0f, -1f))
    }

    @Test
    fun everyPageCanBeReachedEvenWhenSeveralFitOnScreen() {
        val view = viewport(*Array(5) { PageSize(1600, 900) })
        for (page in 0..4) {
            view.goTo(page)
            assertEquals(page, view.current)
            assertTrue(page in view.visiblePages())
        }
        for (page in 4 downTo 0) {
            view.goTo(page)
            assertEquals(page, view.current)
            assertTrue(page in view.visiblePages())
        }
    }

    @Test
    fun zoomKeepsThePinchAnchorAndStopsAtPageEdges() {
        val view = viewport(PageSize(), PageSize())
        view.panBy(0f, -300f)
        val x = (300f - view.left) / view.scale(0)
        val y = (450f - view.top(0)) / view.scale(0)
        view.change(2f, 300f, 450f, 310f, 390f)
        assertEquals(x, (310f - view.left) / view.scale(0), 0.001f)
        assertEquals(y, (390f - view.top(0)) / view.scale(0), 0.001f)
        view.change(20f, 310f, 390f, 1e5f, 1e6f)
        assertEquals(4f, view.zoom, 0f)
        assertFalse(view.canZoomIn)
        assertEquals(10f, view.left, 0.001f)
        assertEquals(10f, view.top(0), 0.001f)
        view.change(0.001f, 310f, 390f)
        assertFalse(view.canZoomOut)
        assertTrue(view.bottom(0) - view.top(0) <= 880.01f)
        repeat(20) { if (view.zoom < 1f) view.step(1.25f) }
        assertEquals(1f, view.zoom, 0.0001f)
    }

    @Test
    fun fitPageShowsTheWholeCurrentPageAndRotationKeepsThePlace() {
        val view = viewport(*Array(300) { PageSize() }, width = 2000, height = 1000)
        view.goTo(299)
        view.goTo(150)
        view.fitPage()
        assertEquals(150, view.current)
        assertTrue(view.top(150) >= 9.9f && view.bottom(150) <= 990.1f)
        view.change(1f / view.zoom, view.centerX, view.centerY)
        view.goTo(150)
        val before = -view.top(150) / view.scale(150)
        view.layout(1000, 2000, 10f)
        assertEquals(before, -view.top(150) / view.scale(150), 30f)
        assertTrue(150 in view.visiblePages())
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
    fun eraserMeasuresTheGapBetweenItsPathAndAStrokeSegment() {
        fun p(x: Float, y: Float) = InkPoint(x, y)
        // Crossing paths touch.
        assertEquals(0f, segmentDistance(p(0f, 0f), p(10f, 10f), p(0f, 10f), p(10f, 0f)), 0.0001f)
        // Parallel, 3 apart.
        assertEquals(3f, segmentDistance(p(0f, 0f), p(10f, 0f), p(2f, 3f), p(8f, 3f)), 0.0001f)
        // In line, end to end with a gap of 4.
        assertEquals(4f, segmentDistance(p(0f, 0f), p(10f, 0f), p(14f, 0f), p(20f, 0f)), 0.0001f)
        // Collinear and overlapping.
        assertEquals(0f, segmentDistance(p(0f, 0f), p(10f, 0f), p(5f, 0f), p(20f, 0f)), 0.0001f)
        // A dot (a segment from a point to itself) beside the middle of the path.
        assertEquals(5f, segmentDistance(p(0f, 0f), p(10f, 0f), p(5f, 5f), p(5f, 5f)), 0.0001f)
        // A pen that has not moved yet is a point too: from it to a dot 3, 4 away is 5.
        assertEquals(5f, segmentDistance(p(1f, 1f), p(1f, 1f), p(4f, 5f), p(4f, 5f)), 0.0001f)
        // Past the end of a segment, the distance is to that end.
        assertEquals(5f, pointDistance(p(13f, 4f), p(0f, 0f), p(10f, 0f)), 0.0001f)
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
