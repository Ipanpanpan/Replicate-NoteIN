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
            instrumentation.runOnMainSync {
                val finger = Pointer(6, MotionEvent.TOOL_TYPE_FINGER, 0.5f, y = 0.6f)
                gesture(pad, finger, finger.copy(y = 0.48f), finger.copy(y = 0.48f))
                assertEquals(2.5f, pad.zoom, 0.01f)
            }
            assertInkVisible(first, pad, 0.255f)
            instrumentation.runOnMainSync {
                val finger = Pointer(6, MotionEvent.TOOL_TYPE_FINGER, 0.5f, y = 0.48f)
                gesture(pad, finger, finger.copy(y = 0.6f), finger.copy(y = 0.6f))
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
                pad.changeZoom(1.25f)
                pad.tool = InkTool.MOVE
                val point = Pointer(3, MotionEvent.TOOL_TYPE_STYLUS, 0.13f, y = 0.40f)
                gesture(pad, point, point.copy(x = 0.87f), point.copy(x = 0.87f, y = 0.47f),
                    point.copy(y = 0.47f), point)
            }
            waitForSelection(pad)
            instrumentation.runOnMainSync {
                val from = Pointer(4, MotionEvent.TOOL_TYPE_STYLUS, 0.48f, y = 0.4375f)
                val down = SystemClock.uptimeMillis() - 50
                send(pad, down, 0, MotionEvent.ACTION_DOWN, arrayOf(from))
                send(pad, down, 10, MotionEvent.ACTION_MOVE, arrayOf(from.copy(y = 0.50f)))
                send(pad, down, 20, MotionEvent.ACTION_CANCEL, arrayOf(from.copy(y = 0.50f)))
                assertEquals(0f, pad.snapshot().single().offsetY, 0f)
                gesture(pad, from, from.copy(y = 0.50f), from.copy(y = 0.56f))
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
            assertInkVisible(second, restored, 0.548f)
        } finally {
            instrumentation.runOnMainSync { second.finish() }
        }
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

    private fun waitForPad(activity: MainActivity): WritingPad {
        val deadline = SystemClock.uptimeMillis() + 10_000
        var opened = false
        while (SystemClock.uptimeMillis() < deadline) {
            var pad: WritingPad? = null
            instrumentation.runOnMainSync {
                if (!opened) {
                    val list = findView(activity.window.decorView, ListView::class.java)
                    val row = list?.getChildAt(0)
                    if (row != null && list.count == 1) {
                        opened = list.performItemClick(row, 0, list.adapter.getItemId(0))
                    }
                }
                pad = findPad(activity.window.decorView)?.takeIf { it.ready && it.width > 0 }
            }
            pad?.let { return it }
            SystemClock.sleep(25)
        }
        error("Writing area did not load")
    }

    private fun waitForSavedMark(matches: (List<InkMark>) -> Boolean = { it.isNotEmpty() }): List<InkMark> {
        val deadline = SystemClock.uptimeMillis() + 10_000
        ScratchStore(context).use { store ->
            while (SystemClock.uptimeMillis() < deadline) {
                val marks = store.load()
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
            down, down + elapsed, action, pointers.size, properties, coords, 0, 0, 1f, 1f,
            0, 0, InputDevice.SOURCE_STYLUS, flags,
        )
        try {
            pad.dispatchTouchEvent(event)
        } finally {
            event.recycle()
        }
    }
}
