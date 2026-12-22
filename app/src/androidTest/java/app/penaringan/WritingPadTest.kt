package app.penaringan

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.PixelCopy
import android.view.View
import android.view.ViewGroup
import android.widget.ListView
import android.widget.TextView
import androidx.test.platform.app.InstrumentationRegistry
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WritingPadTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext

    @Suppress("DEPRECATION")
    @Test
    fun fullScreenKeepsZoomAndBackRestoresTheEditorHeader() {
        val activity = launch()
        try {
            val pad = waitForPad(activity)
            instrumentation.runOnMainSync {
                val root = activity.window.decorView
                val header = checkNotNull(findText(root, "PenaRingan"))
                assertTrue(header.isShown)
                pad.changeZoom(2f)
                assertTrue(checkNotNull(findText(root, "Layar penuh")).performClick())
                assertTrue(!header.isShown)
                assertTrue(checkNotNull(findText(root, "Keluar")).isShown)
                assertTrue(checkNotNull(findDescription(root, "Warna pena")).isShown)
                assertEquals(2f, pad.zoom, 0.01f)
            }
            instrumentation.waitForIdleSync()
            instrumentation.runOnMainSync {
                assertEquals(2f, pad.zoom, 0.01f)
                activity.onBackPressed()
                assertTrue(checkNotNull(findText(activity.window.decorView, "PenaRingan")).isShown)
                assertTrue(pad.isShown)
                assertEquals(2f, pad.zoom, 0.01f)
            }
        } finally {
            instrumentation.runOnMainSync { activity.finish() }
        }
    }

    @Test
    fun onlyCompleteStylusStrokesSurviveAReopen() {
        ScratchStore(context).use { it.clear() }
        val first = launch()
        try {
            val pad = waitForPad(first)
            instrumentation.runOnMainSync {
                val stylus = MotionEvent.TOOL_TYPE_STYLUS
                val finger = MotionEvent.TOOL_TYPE_FINGER
                val down = SystemClock.uptimeMillis() - 30
                send(pad, down, 0, MotionEvent.ACTION_DOWN, arrayOf(Pointer(5, finger, 0.2f)))
                send(pad, down, 12, MotionEvent.ACTION_UP, arrayOf(Pointer(5, finger, 0.25f)))
                send(pad, down, 0, MotionEvent.ACTION_DOWN, arrayOf(Pointer(8, stylus, 0.25f)))
                send(pad, down, 12, MotionEvent.ACTION_CANCEL, arrayOf(Pointer(8, stylus, 0.3f)))

                val palm = Pointer(1, finger, 0.40f)
                val pen = Pointer(9, stylus, 0.20f, 0.25f)
                val pointerDown = MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT)
                send(pad, down, 0, MotionEvent.ACTION_DOWN, arrayOf(palm))
                send(pad, down, 6, pointerDown, arrayOf(palm, pen))
                send(pad, down, 9, MotionEvent.ACTION_POINTER_UP, arrayOf(palm, pen), MotionEvent.FLAG_CANCELED)
                send(pad, down, 15, MotionEvent.ACTION_MOVE, arrayOf(pen.copy(x = 0.65f, pressure = 0.8f)))
                send(pad, down, 22, MotionEvent.ACTION_UP, arrayOf(pen.copy(x = 0.8f, pressure = 0.9f)))
            }
            val marks = waitForSavedMark()
            assertEquals(1, marks.size)
            assertTrue(marks.single().stroke.inputs.size >= 3)
            assertTrue(marks.single().stroke.inputs.hasPressure())
            assertInkVisible(first, pad)

            SystemClock.sleep(350)
            instrumentation.runOnMainSync {
                val finger = MotionEvent.TOOL_TYPE_FINGER
                val left = Pointer(1, finger, 0.3f, y = 0.5f)
                val right = Pointer(2, finger, 0.7f, y = 0.5f)
                val down = SystemClock.uptimeMillis() - 50
                send(pad, down, 0, MotionEvent.ACTION_DOWN, arrayOf(left))
                send(pad, down, 8, MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
                    arrayOf(left, right))
                send(pad, down, 16, MotionEvent.ACTION_MOVE, arrayOf(left.copy(x = 0.25f), right.copy(x = 0.75f)))
                send(pad, down, 24, MotionEvent.ACTION_POINTER_UP or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
                    arrayOf(left, right))
                send(pad, down, 32, MotionEvent.ACTION_UP, arrayOf(left))
                assertEquals(1.25f, pad.zoom, 0.01f)
                pad.changeZoom(2f)
            }
            assertInkVisible(first, pad, 0.375f)
            dragFinger(pad, 0.6f, 0.48f)
            instrumentation.runOnMainSync { assertEquals(2.5f, pad.zoom, 0.01f) }
            assertInkVisible(first, pad, 0.255f)
            dragFinger(pad, 0.48f, 0.6f)
            instrumentation.runOnMainSync {
                val finger = Pointer(6, MotionEvent.TOOL_TYPE_FINGER, 0.5f, y = 0.6f)
                val pen = Pointer(7, MotionEvent.TOOL_TYPE_STYLUS, 0.4f, y = 0.5f)
                val down = SystemClock.uptimeMillis() - 60
                val indexOne = 1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT
                send(pad, down, 0, MotionEvent.ACTION_DOWN, arrayOf(finger))
                send(pad, down, 10, MotionEvent.ACTION_POINTER_DOWN or indexOne, arrayOf(finger, pen))
                send(pad, down, 20, MotionEvent.ACTION_MOVE, arrayOf(finger.copy(y = 0.7f), pen))
                send(pad, down, 30, MotionEvent.ACTION_POINTER_UP or indexOne, arrayOf(finger, pen),
                    MotionEvent.FLAG_CANCELED)
                val remainingFinger = finger.copy(y = 0.8f)
                send(pad, down, 40, MotionEvent.ACTION_MOVE, arrayOf(remainingFinger))
                send(pad, down, 50, MotionEvent.ACTION_UP, arrayOf(remainingFinger))
                assertEquals(1, pad.snapshot().size)
            }
            assertInkVisible(first, pad, 0.375f)
            instrumentation.runOnMainSync {
                pad.fitPage()
                assertTrue(pad.zoom <= 1f)
                pad.changeZoom(1f / pad.zoom)
                pad.goTo(0)
                assertEquals(1f, pad.zoom, 0.001f)
                pad.tool = InkTool.MOVE
                val point = Pointer(3, MotionEvent.TOOL_TYPE_STYLUS, 0.13f, y = 0.40f)
                gesture(pad, point, point.copy(x = 0.87f), point.copy(x = 0.87f, y = 0.50f),
                    point.copy(y = 0.50f), point)
            }
            waitForSelection(pad)
            instrumentation.runOnMainSync {
                val from = Pointer(4, MotionEvent.TOOL_TYPE_STYLUS, 0.48f, y = 0.45f)
                val down = SystemClock.uptimeMillis() - 50
                send(pad, down, 0, MotionEvent.ACTION_DOWN, arrayOf(from))
                send(pad, down, 10, MotionEvent.ACTION_MOVE, arrayOf(from.copy(y = 0.50f)))
                send(pad, down, 20, MotionEvent.ACTION_CANCEL, arrayOf(from.copy(y = 0.50f)))
                assertEquals(0f, pad.snapshot().single().offsetY, 0f)
                gesture(pad, from, from.copy(y = 0.52f), from.copy(y = 0.56f))
                assertEquals(0f, pad.snapshot().single().offsetX, 0.01f)
                assertTrue(pad.snapshot().single().offsetY > 20f)
            }
            assertInkVisible(first, pad, 0.56f)
            waitForSavedMark { it.singleOrNull()?.offsetY?.let { offset -> offset > 20f } == true }
        } finally {
            instrumentation.runOnMainSync { first.finish() }
        }

        val second = launch()
        try {
            val restored = waitForPad(second)
            instrumentation.runOnMainSync {
                assertEquals(1, restored.snapshot().size)
                assertTrue(restored.snapshot().single().stroke.inputs.hasPressure())
                assertTrue(restored.snapshot().single().offsetY > 20f)
                assertEquals(1f, restored.zoom, 0f)
            }
            assertInkVisible(second, restored, 0.56f)
        } finally {
            instrumentation.runOnMainSync { second.finish() }
        }
    }

    @Test
    fun pagesScrollContinuouslyAndKeepTheirOwnInk() {
        val document = ScratchStore(context).use { it.addDocument("Gulir", null, 12) }
        val activity = launch()
        try {
            val pad = waitForPad(activity, document.title)
            instrumentation.runOnMainSync {
                assertEquals(12, pad.pageCount)
                assertEquals(0, pad.currentPage)
            }
            repeat(2) { dragFinger(pad, 0.9f, 0.1f) }
            instrumentation.runOnMainSync { assertEquals(1, pad.currentPage) }
            waitUntil("page 2 did not load") { pad.missingPage() == null }
            val pen = Pointer(9, MotionEvent.TOOL_TYPE_STYLUS, 0.3f)
            instrumentation.runOnMainSync { gesture(pad, pen, pen.copy(x = 0.5f), pen.copy(x = 0.7f)) }
            waitForSavedMark(PageKey(document.id, 1))
            assertInkVisible(activity, pad)

            // A quick swipe keeps gliding, and pages far away are dropped and loaded again.
            SystemClock.sleep(350)
            instrumentation.runOnMainSync {
                val finger = Pointer(6, MotionEvent.TOOL_TYPE_FINGER, 0.5f, y = 0.8f)
                val down = SystemClock.uptimeMillis() - 60
                send(pad, down, 0, MotionEvent.ACTION_DOWN, arrayOf(finger))
                for (step in 1..5) {
                    send(pad, down, step * 10L, MotionEvent.ACTION_MOVE, arrayOf(finger.copy(y = 0.8f - step * 0.12f)))
                }
                send(pad, down, 55, MotionEvent.ACTION_UP, arrayOf(finger.copy(y = 0.2f)))
            }
            waitUntil("the swipe did not glide") { pad.currentPage >= 3 }
            instrumentation.runOnMainSync { pad.goTo(11) }
            waitUntil("the last page did not load") { pad.currentPage == 11 && pad.missingPage() == null }
            waitUntil("page 2 was not released") { pad.snapshot(1).isEmpty() }
            instrumentation.runOnMainSync {
                assertTrue(pad.canUndo)
                pad.undo()
                assertEquals(1, pad.currentPage)
            }
            waitForSavedMark(PageKey(document.id, 1)) { it.isEmpty() }
            instrumentation.runOnMainSync { assertTrue(!pad.canUndo) }
        } finally {
            instrumentation.runOnMainSync { activity.finish() }
            ScratchStore(context).use { it.deleteDocument(document.id) }
        }
    }

    @Test
    fun lineToolSavesOneStraightStrokeThatTheLassoCanSelect() {
        val document = ScratchStore(context).use { it.addDocument("Garis", null, 1) }
        val activity = launch()
        try {
            val pad = waitForPad(activity, document.title)
            instrumentation.runOnMainSync {
                pad.tool = InkTool.LINE
                val pen = Pointer(9, MotionEvent.TOOL_TYPE_STYLUS, 0.2f, y = 0.3f)
                // A tap and a cancelled line leave nothing behind.
                gesture(pad, pen, pen, pen)
                val down = SystemClock.uptimeMillis() - 30
                send(pad, down, 0, MotionEvent.ACTION_DOWN, arrayOf(pen))
                send(pad, down, 10, MotionEvent.ACTION_MOVE, arrayOf(pen.copy(x = 0.6f)))
                send(pad, down, 20, MotionEvent.ACTION_CANCEL, arrayOf(pen.copy(x = 0.6f)))
                assertTrue(pad.snapshot().isEmpty())
                // The path wanders, but only its ends matter.
                gesture(pad, pen, pen.copy(x = 0.5f, y = 0.6f), pen.copy(x = 0.7f, y = 0.45f))
                assertEquals(1, pad.snapshot().size)
            }
            val saved = waitForSavedMark(PageKey(document.id, 0)).single()
            val box = checkNotNull(saved.stroke.shape.computeBoundingBox())
            instrumentation.runOnMainSync {
                val perUnit = pad.width * 0.5f / (box.xMax - box.xMin)
                assertEquals(pad.height * 0.15f, (box.yMax - box.yMin) * perUnit, 25f)
            }
            assertInkVisible(activity, pad, 0.375f)
            instrumentation.runOnMainSync {
                pad.tool = InkTool.MOVE
                val corner = Pointer(3, MotionEvent.TOOL_TYPE_STYLUS, 0.4f, y = 0.3f)
                gesture(pad, corner, corner.copy(x = 0.5f), corner.copy(x = 0.5f, y = 0.5f), corner.copy(y = 0.5f), corner)
            }
            waitForSelection(pad)
        } finally {
            instrumentation.runOnMainSync { activity.finish() }
            ScratchStore(context).use { it.deleteDocument(document.id) }
        }
    }

    @Test
    fun documentsInFoldersLeaveTheTopLevelButStaySearchable() {
        val (folder, document) = ScratchStore(context).use { store ->
            val folder = store.addFolder("Semester uji")
            folder to store.addDocument("Kalkulus uji", null, 1)
        }
        try {
            instrumentation.runOnMainSync {
                val panel = LibraryPanel(context)
                fun shown(): List<String> {
                    val list = checkNotNull(findView(panel, ListView::class.java))
                    return (0 until list.adapter.count).map { index ->
                        val row = list.adapter.getView(index, null, list)
                        checkNotNull(findView(row, TextView::class.java)).text.toString()
                    }
                }
                ScratchStore(context).use { store ->
                    panel.display(store.library(), null)
                    assertTrue("Kalkulus uji" in shown())
                    store.moveDocument(document.id, folder)
                    panel.display(store.library(), null)
                    assertTrue("Kalkulus uji" !in shown())
                    assertTrue("Semester uji" in shown())
                    panel.display(store.library(), folder)
                    assertEquals(listOf("Kalkulus uji"), shown())
                    panel.display(store.library(), null)
                    checkNotNull(findView(panel, android.widget.EditText::class.java)).setText("kalkulus")
                    assertEquals(listOf("Kalkulus uji"), shown())
                }
            }
        } finally {
            ScratchStore(context).use { store ->
                store.deleteDocument(document.id)
                store.deleteEmptyFolder(folder)
            }
        }
    }

    private fun waitUntil(failure: String, condition: () -> Boolean) {
        val deadline = SystemClock.uptimeMillis() + 10_000
        while (SystemClock.uptimeMillis() < deadline) {
            var met = false
            instrumentation.runOnMainSync { met = condition() }
            if (met) return
            SystemClock.sleep(25)
        }
        error(failure)
    }

    private fun assertInkVisible(activity: MainActivity, pad: WritingPad, fractionY: Float = 0.45f) {
        val region = Rect()
        instrumentation.runOnMainSync {
            val offset = IntArray(2)
            pad.getLocationInWindow(offset)
            val x = offset[0] + (pad.width * 0.45f).toInt()
            val y = offset[1] + (pad.height * fractionY).toInt()
            region.set(x - 8, y - 8, x + 8, y + 8)
        }
        val image = Bitmap.createBitmap(region.width(), region.height(), Bitmap.Config.ARGB_8888)
        try {
            var visible = false
            repeat(8) {
                val copied = CountDownLatch(1)
                var result = PixelCopy.ERROR_UNKNOWN
                PixelCopy.request(activity.window, region, image, {
                    result = it
                    copied.countDown()
                }, Handler(Looper.getMainLooper()))
                assertTrue(copied.await(3, TimeUnit.SECONDS))
                if (result == PixelCopy.SUCCESS) {
                    visible = (0 until image.height).any { y ->
                        (0 until image.width).any { x -> Color.red(image.getPixel(x, y)) < 160 }
                    }
                }
                if (visible) return
                SystemClock.sleep(100)
            }
            error("Finished ink was not rendered within the writing area")
        } finally {
            image.recycle()
        }
    }

    private fun launch() = instrumentation.startActivitySync(
        Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
    ) as MainActivity

    private fun waitForPad(activity: MainActivity, title: String = "Catatan"): WritingPad {
        val deadline = SystemClock.uptimeMillis() + 10_000
        var opened = false
        while (SystemClock.uptimeMillis() < deadline) {
            var pad: WritingPad? = null
            instrumentation.runOnMainSync {
                if (!opened) {
                    val list = findView(activity.window.decorView, ListView::class.java)
                    for (index in 0 until (list?.childCount ?: 0)) {
                        val row = checkNotNull(list).getChildAt(index)
                        if (!opened && findText(row, title) != null) {
                            opened = list.performItemClick(row, index, list.adapter.getItemId(index))
                        }
                    }
                }
                pad = findPad(activity.window.decorView)?.takeIf { it.ready && it.width > 0 }
            }
            pad?.let { return it }
            SystemClock.sleep(25)
        }
        error("Writing area did not load")
    }

    @Test
    fun twoFingerTapUndoesButAPinchDoesNot() {
        val document = ScratchStore(context).use { it.addDocument("Ketuk dua jari", null, 1) }
        val activity = launch()
        try {
            val pad = waitForPad(activity, document.title)
            instrumentation.runOnMainSync {
                pad.tool = InkTool.LINE
                val pen = Pointer(9, MotionEvent.TOOL_TYPE_STYLUS, 0.2f, y = 0.3f)
                gesture(pad, pen, pen.copy(x = 0.7f))
                assertEquals(1, pad.snapshot().size)
            }
            waitForSavedMark(PageKey(document.id, 0))
            // Outside the window in which touches after the pen count as a palm.
            SystemClock.sleep(400)
            val first = Pointer(1, MotionEvent.TOOL_TYPE_FINGER, 0.4f, y = 0.5f)
            val second = Pointer(2, MotionEvent.TOOL_TYPE_FINGER, 0.6f, y = 0.5f)
            fun twoFingers(spread: Float) {
                val down = SystemClock.uptimeMillis()
                val apart = second.copy(x = second.x + spread)
                send(pad, down, 0, MotionEvent.ACTION_DOWN, arrayOf(first))
                send(pad, down, 30, MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), arrayOf(first, second))
                send(pad, down, 60, MotionEvent.ACTION_MOVE, arrayOf(first, apart))
                send(pad, down, 120, MotionEvent.ACTION_POINTER_UP or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), arrayOf(first, apart))
                send(pad, down, 150, MotionEvent.ACTION_UP, arrayOf(first))
            }
            instrumentation.runOnMainSync {
                twoFingers(spread = 0.2f)
                assertEquals(1, pad.snapshot().size)
                twoFingers(spread = 0f)
                assertTrue(pad.snapshot().isEmpty())
                assertTrue(!pad.canUndo)
            }
            waitForSavedMark(PageKey(document.id, 0)) { it.isEmpty() }
        } finally {
            instrumentation.runOnMainSync { activity.finish() }
            ScratchStore(context).use { it.deleteDocument(document.id) }
        }
    }

    @Test
    fun lassoCopiesPastesAndResizesWithItsCornerHandle() {
        val document = ScratchStore(context).use { it.addDocument("Salin dan ubah ukuran", null, 1) }
        val activity = launch()
        try {
            val pad = waitForPad(activity, document.title)
            instrumentation.runOnMainSync {
                pad.tool = InkTool.LINE
                val pen = Pointer(9, MotionEvent.TOOL_TYPE_STYLUS, 0.2f, y = 0.3f)
                gesture(pad, pen, pen.copy(x = 0.5f))
                pad.tool = InkTool.MOVE
                val corner = Pointer(3, MotionEvent.TOOL_TYPE_STYLUS, 0.15f, y = 0.2f)
                gesture(pad, corner, corner.copy(x = 0.55f), corner.copy(x = 0.55f, y = 0.4f), corner.copy(y = 0.4f), corner)
            }
            waitForSelection(pad)
            val key = PageKey(document.id, 0)
            var original = 0f
            instrumentation.runOnMainSync {
                assertEquals(1, pad.copySelection())
                assertTrue(pad.paste())
                assertEquals(2, pad.snapshot().size)
                val pasted = checkNotNull(pad.selectionOnScreen())
                original = pasted.width()
                // Drag the handle just outside the bottom right corner half a box width further out.
                val gap = 6f * pad.resources.displayMetrics.density
                val handle = Pointer(4, MotionEvent.TOOL_TYPE_STYLUS, (pasted.right + gap) / pad.width,
                    y = (pasted.bottom + gap) / pad.height)
                val out = handle.copy(x = handle.x + pasted.width() * 0.5f / pad.width)
                gesture(pad, handle, out, out)
                val resized = checkNotNull(pad.selectionOnScreen())
                assertEquals(1.5f, resized.width() / original, 0.1f)
                assertEquals(pasted.left, resized.left, 3f)
                assertEquals(pasted.top, resized.top, 3f)
            }
            // Both strokes are stored, one of them half as wide again, with a thicker brush.
            val saved = waitForSavedMark(key) { marks ->
                marks.size == 2 && marks.map { it.stroke.brush.size }.distinct().size == 2
            }
            val (small, large) = saved.sortedBy { it.stroke.brush.size }
            assertEquals(1.5f, large.stroke.brush.size / small.stroke.brush.size, 0.1f)
            instrumentation.runOnMainSync {
                pad.undo()
                assertEquals(1, pad.snapshot().map { it.stroke.brush.size }.distinct().size)
                pad.undo()
                assertEquals(1, pad.snapshot().size)
                assertTrue(pad.canPaste)
            }
            waitForSavedMark(key) { it.size == 1 }
        } finally {
            instrumentation.runOnMainSync { activity.finish() }
            ScratchStore(context).use { it.deleteDocument(document.id) }
        }
    }

    /** Three level lines, at a quarter, 35 and 45 percent of the height, made with the line tool. */
    private fun drawThreeLines(pad: WritingPad) {
        val tool = pad.tool
        pad.tool = InkTool.LINE
        for (y in listOf(0.25f, 0.35f, 0.45f)) {
            val pen = Pointer(9, MotionEvent.TOOL_TYPE_STYLUS, 0.2f, y = y)
            gesture(pad, pen, pen.copy(x = 0.7f))
        }
        pad.tool = tool
    }

    /** The height, as a fraction of the pad, of each stroke on the page in view. */
    private fun lineHeights(pad: WritingPad): List<Float> {
        val matrix = android.graphics.Matrix()
        return pad.snapshot().map { mark ->
            val box = checkNotNull(mark.stroke.shape.computeBoundingBox())
            val point = floatArrayOf(0f, (box.yMin + box.yMax) / 2 + mark.offsetY)
            pageToPad(pad, matrix)
            matrix.mapPoints(point)
            point[1] / pad.height
        }.sorted()
    }

    /** Page points to pad pixels for page 0, which fills the width at 100 percent. */
    private fun pageToPad(pad: WritingPad, matrix: android.graphics.Matrix) {
        val size = pad.pageSize(0)
        val margin = 7 * pad.resources.displayMetrics.density
        val scale = (pad.width - 2 * margin) / size.width
        matrix.setScale(scale, scale)
        matrix.postTranslate(margin, margin)
    }

    @Test
    fun eraserRemovesWholeStrokesItTouchesAsOneUndoStep() {
        val document = ScratchStore(context).use { it.addDocument("Penghapus", null, 1) }
        val activity = launch()
        try {
            val pad = waitForPad(activity, document.title)
            instrumentation.runOnMainSync {
                drawThreeLines(pad)
                assertEquals(3, pad.snapshot().size)
                pad.tool = InkTool.ERASE
                // Straight down through the lower two lines. Each goes as soon as the pen crosses it.
                val pen = Pointer(9, MotionEvent.TOOL_TYPE_STYLUS, 0.4f, y = 0.3f)
                val down = SystemClock.uptimeMillis() - 40
                send(pad, down, 0, MotionEvent.ACTION_DOWN, arrayOf(pen))
                assertEquals(3, pad.snapshot().size)
                send(pad, down, 10, MotionEvent.ACTION_MOVE, arrayOf(pen.copy(y = 0.4f)))
                assertEquals(2, pad.snapshot().size)
                assertTrue(pad.hasPendingInk)
                send(pad, down, 20, MotionEvent.ACTION_MOVE, arrayOf(pen.copy(y = 0.5f)))
                send(pad, down, 30, MotionEvent.ACTION_UP, arrayOf(pen.copy(y = 0.5f)))
                assertEquals(1, pad.snapshot().size)
                assertEquals(0.25f, lineHeights(pad).single(), 0.02f)
                assertTrue(!pad.hasPendingInk)
            }
            val key = PageKey(document.id, 0)
            waitForSavedMark(key) { it.size == 1 }
            instrumentation.runOnMainSync {
                // One gesture, one undo step: both lines come back together.
                pad.undo()
                assertEquals(3, pad.snapshot().size)
            }
            waitForSavedMark(key) { it.size == 3 }
        } finally {
            instrumentation.runOnMainSync { activity.finish() }
            ScratchStore(context).use { it.deleteDocument(document.id) }
        }
    }

    @Test
    fun cancelledEraseBringsTheInkBack() {
        val document = ScratchStore(context).use { it.addDocument("Penghapus batal", null, 1) }
        val activity = launch()
        try {
            val pad = waitForPad(activity, document.title)
            instrumentation.runOnMainSync {
                drawThreeLines(pad)
                pad.tool = InkTool.ERASE
                val pen = Pointer(9, MotionEvent.TOOL_TYPE_STYLUS, 0.4f, y = 0.2f)
                // The system cancels the gesture, as it does for a palm.
                var down = SystemClock.uptimeMillis() - 40
                send(pad, down, 0, MotionEvent.ACTION_DOWN, arrayOf(pen))
                send(pad, down, 10, MotionEvent.ACTION_MOVE, arrayOf(pen.copy(y = 0.5f)))
                assertTrue(pad.snapshot().isEmpty())
                send(pad, down, 20, MotionEvent.ACTION_CANCEL, arrayOf(pen.copy(y = 0.5f)))
                assertEquals(3, pad.snapshot().size)
                // A lift flagged as cancelled counts the same.
                down = SystemClock.uptimeMillis() - 40
                send(pad, down, 0, MotionEvent.ACTION_DOWN, arrayOf(pen))
                send(pad, down, 10, MotionEvent.ACTION_MOVE, arrayOf(pen.copy(y = 0.5f)))
                send(pad, down, 20, MotionEvent.ACTION_UP, arrayOf(pen.copy(y = 0.5f)), MotionEvent.FLAG_CANCELED)
                assertEquals(3, pad.snapshot().size)
                assertTrue(!pad.hasPendingInk)
                // Nothing was recorded: undo takes away the last line drawn, not an erase.
                pad.undo()
                val heights = lineHeights(pad)
                assertEquals(2, heights.size)
                assertEquals(0.25f, heights[0], 0.02f)
                assertEquals(0.35f, heights[1], 0.02f)
            }
            waitForSavedMark(PageKey(document.id, 0)) { it.size == 2 }
        } finally {
            instrumentation.runOnMainSync { activity.finish() }
            ScratchStore(context).use { it.deleteDocument(document.id) }
        }
    }

    @Test
    fun penButtonAndEraserTipEraseWithoutChangingTheTool() {
        val document = ScratchStore(context).use { it.addDocument("Tombol pena", null, 1) }
        val activity = launch()
        try {
            val pad = waitForPad(activity, document.title)
            instrumentation.runOnMainSync {
                drawThreeLines(pad)
                pad.tool = InkTool.PEN
                // The side button held while the pen crosses the top line.
                val held = Pointer(9, MotionEvent.TOOL_TYPE_STYLUS, 0.4f, y = 0.2f)
                val down = SystemClock.uptimeMillis() - 40
                val button = MotionEvent.BUTTON_STYLUS_PRIMARY
                send(pad, down, 0, MotionEvent.ACTION_DOWN, arrayOf(held), buttons = button)
                send(pad, down, 10, MotionEvent.ACTION_MOVE, arrayOf(held.copy(y = 0.3f)), buttons = button)
                send(pad, down, 20, MotionEvent.ACTION_UP, arrayOf(held.copy(y = 0.3f)), buttons = button)
                assertEquals(2, pad.snapshot().size)
                // The eraser end of a pen crosses the middle line.
                val tip = Pointer(10, MotionEvent.TOOL_TYPE_ERASER, 0.5f, y = 0.32f)
                gesture(pad, tip, tip.copy(y = 0.4f))
                assertEquals(1, pad.snapshot().size)
                assertEquals(0.45f, lineHeights(pad).single(), 0.02f)
                assertEquals(InkTool.PEN, pad.tool)
                assertTrue(!pad.hasPendingInk)
            }
            waitForSavedMark(PageKey(document.id, 0)) { it.size == 1 }
        } finally {
            instrumentation.runOnMainSync { activity.finish() }
            ScratchStore(context).use { it.deleteDocument(document.id) }
        }
    }

    private fun waitForSavedMark(
        key: PageKey = PageKey(), matches: (List<InkMark>) -> Boolean = { it.isNotEmpty() },
    ): List<InkMark> {
        val deadline = SystemClock.uptimeMillis() + 10_000
        ScratchStore(context).use { store ->
            while (SystemClock.uptimeMillis() < deadline) {
                val marks = store.load(key)
                if (matches(marks)) return marks
                SystemClock.sleep(25)
            }
        }
        error("No completed stroke was persisted")
    }

    private fun waitForSelection(pad: WritingPad) {
        val deadline = SystemClock.uptimeMillis() + 10_000
        while (SystemClock.uptimeMillis() < deadline) {
            var selected = false
            instrumentation.runOnMainSync { selected = pad.hasSelection && pad.ready }
            if (selected) return
            SystemClock.sleep(25)
        }
        error("Lasso did not select the existing mark")
    }

    /** Drags one finger and holds it still before lifting, so the pages do not keep gliding. */
    private fun dragFinger(pad: WritingPad, fromY: Float, toY: Float) {
        // Outside the short window in which touches after a pen stroke count as a palm.
        SystemClock.sleep(350)
        instrumentation.runOnMainSync {
            val finger = Pointer(6, MotionEvent.TOOL_TYPE_FINGER, 0.5f, y = fromY)
            val down = SystemClock.uptimeMillis()
            send(pad, down, 0, MotionEvent.ACTION_DOWN, arrayOf(finger))
            for (step in 1..10) {
                val y = fromY + (toY - fromY) * step / 10
                send(pad, down, step * 10L, MotionEvent.ACTION_MOVE, arrayOf(finger.copy(y = y)))
            }
            send(pad, down, 400, MotionEvent.ACTION_MOVE, arrayOf(finger.copy(y = toY)))
            send(pad, down, 500, MotionEvent.ACTION_UP, arrayOf(finger.copy(y = toY)))
        }
    }

    private fun gesture(pad: WritingPad, vararg points: Pointer) {
        val down = SystemClock.uptimeMillis() - 100
        points.forEachIndexed { index, point ->
            val action = when (index) {
                0 -> MotionEvent.ACTION_DOWN
                points.lastIndex -> MotionEvent.ACTION_UP
                else -> MotionEvent.ACTION_MOVE
            }
            send(pad, down, index * 10L, action, arrayOf(point))
        }
    }

    private fun findPad(view: View): WritingPad? = findView(view, WritingPad::class.java)

    private fun findDescription(view: View, description: String): View? {
        if (view.contentDescription?.toString() == description) return view
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) findDescription(view.getChildAt(i), description)?.let { return it }
        }
        return null
    }

    private fun findText(view: View, text: String): TextView? {
        if (view is TextView && view.text.toString() == text) return view
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) findText(view.getChildAt(i), text)?.let { return it }
        }
        return null
    }

    private fun <T : View> findView(view: View, kind: Class<T>): T? {
        if (kind.isInstance(view)) return kind.cast(view)
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) findView(view.getChildAt(i), kind)?.let { return it }
        }
        return null
    }

    private data class Pointer(val id: Int, val tool: Int, val x: Float, val pressure: Float = 0.5f, val y: Float = 0.45f)

    private fun send(
        pad: WritingPad, down: Long, elapsed: Long, action: Int, pointers: Array<Pointer>, flags: Int = 0,
        buttons: Int = 0,
    ) {
        val properties = Array(pointers.size) { i ->
            MotionEvent.PointerProperties().apply {
                id = pointers[i].id
                toolType = pointers[i].tool
            }
        }
        val coords = Array(pointers.size) { i ->
            MotionEvent.PointerCoords().apply {
                x = pad.width * pointers[i].x
                y = pad.height * pointers[i].y
                pressure = pointers[i].pressure
                size = 0.1f
            }
        }
        val event = MotionEvent.obtain(
            down, down + elapsed, action, pointers.size, properties, coords, 0, buttons, 1f, 1f,
            0, 0, InputDevice.SOURCE_STYLUS, flags,
        )
        try {
            pad.dispatchTouchEvent(event)
        } finally {
            event.recycle()
        }
    }
}
