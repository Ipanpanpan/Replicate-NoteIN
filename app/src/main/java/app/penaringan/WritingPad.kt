package app.penaringan

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RenderNode
import android.graphics.RectF
import android.os.Build
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.widget.FrameLayout
import androidx.ink.authoring.InProgressStrokeId
import androidx.ink.authoring.InProgressStrokesFinishedListener
import androidx.ink.authoring.InProgressStrokesView
import androidx.ink.rendering.android.canvas.CanvasStrokeRenderer
import androidx.ink.strokes.Stroke
import kotlin.math.hypot

internal enum class InkTool(val label: String) {
    PEN("Pena"), DELETE("Lasso Hapus"), MOVE("Lasso Pindah"),
}

internal class WritingPad(context: Context) : FrameLayout(context) {
    private val marks = ArrayList<InkMark>()
    private val paper = FinishedInk(context)
    private val wetInk = InProgressStrokesView(context)
    private val guide = LassoGuide(context)
    private val screenToPage = Matrix()
    private val pageToScreen = Matrix()
    private val viewport = PageViewport()
    private val visiblePage = RectF()
    private val margin = 7 * resources.displayMetrics.density
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()
    private val completed = LinkedHashMap<InProgressStrokeId, Boolean>()
    private var pen: ActivePen? = null
    private var lassoPointer: Int? = null
    private var selected = emptyList<InkMark>()
    private var selectionBounds = RectF()
    private var moveStart: InkPoint? = null
    private var moveBy = InkPoint(0f, 0f)
    private var unmoved: List<InkMark>? = null
    private var pinch: Pinch? = null
    private var fingerDrag: FingerDrag? = null
    private var penInTouchStream = false
    private val lassoPoints = ArrayList<InkPoint>()
    private val mappedPoint = FloatArray(2)
    private val history = ArrayDeque<MarkEdit>()
    private var historyBytes = 0L
    private var nextId = 1L
    private var brush = penBrush(0xff202322.toInt(), 2.1f, true)
    private var fixedBrush = penBrush(0xff202322.toInt(), 2.1f, false)
    private var pressureOn = true

    var ready = false
    var tool = InkTool.PEN
        set(value) {
            if (field != value) {
                cancelPen()
                select(emptyList())
            }
            field = value
        }
    var onEdit: (MarkEdit) -> Unit = {}
    var onLasso: (Lasso) -> Unit = {}
    var onViewportChanged: () -> Unit = {}
    var pageSize = PageSize()
        private set
    private var backgroundPage: Bitmap? = null
    val hasMarks get() = marks.isNotEmpty()
    val canUndo get() = history.isNotEmpty()
    val hasSelection get() = selected.isNotEmpty()
    val zoom get() = viewport.zoom
    val hasPendingInk get() = pen != null || completed.isNotEmpty() || lassoPointer != null

    init {
        contentDescription = "Halaman catatan. Gunakan pena untuk menulis."
        addView(paper, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        addView(wetInk, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        addView(guide, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        guide.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        wetInk.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        wetInk.addFinishedStrokesListener(object : InProgressStrokesFinishedListener {
            override fun onStrokesFinished(strokes: Map<InProgressStrokeId, Stroke>) {
                val added = buildList {
                    // Preserve input order even when the renderer delivers a batch.
                    val iterator = completed.iterator()
                    while (iterator.hasNext()) {
                        val (id, usesPressure) = iterator.next()
                        val stroke = strokes[id] ?: continue
                        add(InkMark(nextId++, stroke, usesPressure))
                        iterator.remove()
                    }
                }
                if (added.isNotEmpty()) {
                    marks.addAll(added)
                    paper.invalidate()
                    added.forEach { remember(MarkEdit(add = listOf(it))) }
                    onEdit(MarkEdit(add = added))
                }
                wetInk.removeFinishedStrokes(strokes.keys)
            }
        })
        post { if (isAttachedToWindow) wetInk.eagerInit() }
    }

    fun setPen(color: Int, size: Float, pressure: Boolean) {
        brush = penBrush(color, size, true)
        fixedBrush = penBrush(color, size, false)
        pressureOn = pressure
    }

    fun restore(saved: List<InkMark>, size: PageSize = PageSize(), image: Bitmap? = null) {
        cancelPen()
        select(emptyList())
        marks.clear()
        marks.addAll(saved)
        history.clear()
        historyBytes = 0
        nextId = (marks.lastOrNull()?.id ?: 0L) + 1
        backgroundPage = image
        pageSize = size
        viewport.reset()
        viewport.layout(width, height, size, margin)
        updateTransform()
        requestLayout()
        paper.resetChunks()
        paper.invalidate()
    }

    fun snapshot(): List<InkMark> = marks.toList()

    fun undo() {
        if (hasPendingInk || history.isEmpty()) return
        select(emptyList())
        val edit = history.removeLast()
        historyBytes -= edit.estimatedBytes()
        applyEdit(edit.reversed())
    }

    fun clear() {
        if (hasPendingInk || marks.isEmpty()) return
        delete(marks.toList())
    }

    fun delete(removed: List<InkMark>) {
        if (removed.isEmpty()) return
        select(emptyList())
        val edit = MarkEdit(remove = removed)
        remember(edit)
        applyEdit(edit)
    }

    fun select(items: List<InkMark>) {
        selected = items
        selectionBounds = inkBounds(items)
        guide.invalidate()
    }

    fun changeZoom(multiplier: Float) {
        if (!ready || hasPendingInk) return
        endNavigation()
        viewport.change(multiplier, viewport.centerX, viewport.centerY)
        paper.resetChunks()
        updateTransform()
        onViewportChanged()
    }

    fun fitPage() {
        if (!ready || hasPendingInk) return
        endNavigation()
        viewport.reset()
        paper.resetChunks()
        updateTransform()
        onViewportChanged()
    }

    private fun applyEdit(edit: MarkEdit) {
        if (edit.remove.isNotEmpty()) {
            val ids = edit.remove.mapTo(HashSet()) { it.id }
            marks.removeAll { it.id in ids }
        }
        if (edit.add.isNotEmpty()) {
            marks.addAll(edit.add)
            marks.sortBy { it.id }
        }
        paper.resetChunks()
        paper.invalidate()
        onEdit(edit)
    }

    private fun remember(edit: MarkEdit) {
        history.addLast(edit)
        historyBytes += edit.estimatedBytes()
        while (history.size > 100 || historyBytes > 16 * 1024 * 1024) {
            historyBytes -= history.removeFirst().estimatedBytes()
        }
    }

    private fun MarkEdit.estimatedBytes(): Long =
        add.sumOf { 160L + 24L * it.stroke.inputs.size } + remove.sumOf { 160L + 24L * it.stroke.inputs.size }

    fun cancelPen() {
        pen?.let { wetInk.cancelStroke(it.strokeId) }
        pen = null
        resetLasso()
        endNavigation()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        cancelPen()
        viewport.layout(w, h, pageSize, margin)
        updateTransform()
    }

    private fun updateTransform() {
        if (width <= 0 || height <= 0) return
        pageToScreen.setScale(viewport.scale, viewport.scale)
        pageToScreen.postTranslate(viewport.left, viewport.top)
        pageToScreen.invert(screenToPage)
        visiblePage.set(
            viewport.left, viewport.top, viewport.left + pageSize.width * viewport.scale,
            viewport.top + pageSize.height * viewport.scale,
        )
        paper.invalidate()
        guide.invalidate()
    }

    override fun onInterceptTouchEvent(event: MotionEvent): Boolean = true

    // The canvas reads pointer paths and has no separate click action.
    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!ready || width == 0 || height == 0) return true
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            penInTouchStream = false
            endNavigation()
        }
        if ((event.actionMasked == MotionEvent.ACTION_DOWN || event.actionMasked == MotionEvent.ACTION_POINTER_DOWN) &&
            event.getToolType(event.actionIndex) == MotionEvent.TOOL_TYPE_STYLUS
        ) {
            penInTouchStream = true
            endNavigation()
        }
        if (!penInTouchStream && !hasPendingInk) trackNavigation(event)
        if (tool != InkTool.PEN) return trackLasso(event)
        val index = event.actionIndex
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                // A palm can be the first pointer. Always check the new pointer's tool type.
                if (pen == null && event.getToolType(index) == MotionEvent.TOOL_TYPE_STYLUS &&
                    visiblePage.contains(event.getX(index), event.getY(index))
                ) {
                    val pointerId = event.getPointerId(index)
                    val axis = event.device?.getMotionRange(MotionEvent.AXIS_PRESSURE, event.source)
                    val usesPressure = pressureOn && (axis != null || event.getPressure(index) > 0f)
                    requestUnbufferedDispatch(event)
                    val strokeId = wetInk.startStroke(
                        event, pointerId, if (usesPressure) brush else fixedBrush, screenToPage,
                    )
                    pen = ActivePen(pointerId, strokeId, usesPressure)
                }
            }
            MotionEvent.ACTION_MOVE -> pen?.let {
                if (event.findPointerIndex(it.pointerId) >= 0) {
                    wetInk.addToStroke(event, it.pointerId, it.strokeId)
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> pen?.let {
                if (event.getPointerId(index) == it.pointerId) {
                    pen = null
                    if (event.wasCanceled()) {
                        wetInk.cancelStroke(it.strokeId, event)
                    } else {
                        completed[it.strokeId] = it.pressure
                        wetInk.finishStroke(event, it.pointerId, it.strokeId)
                    }
                }
            }
            MotionEvent.ACTION_CANCEL -> cancelPen()
        }
        return true
    }

    private data class Pinch(val first: Int, val second: Int, val x: Float, val y: Float, val span: Float)

    private data class FingerDrag(val id: Int, var x: Float, var y: Float, var started: Boolean = false)

    private fun trackNavigation(event: MotionEvent) {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> startFingerDrag(event)
            MotionEvent.ACTION_POINTER_DOWN -> if (pinch == null) {
                fingerDrag = null
                val fingers = (0 until event.pointerCount).filter { event.getToolType(it) == MotionEvent.TOOL_TYPE_FINGER }
                if (fingers.size == 2) pinch = pinchSample(event, fingers[0], fingers[1])
            }
            MotionEvent.ACTION_MOVE -> {
                val old = pinch
                if (old == null) dragWithFinger(event)
                else movePinch(event, old)
            }
            MotionEvent.ACTION_POINTER_UP -> {
                val lifted = event.getPointerId(event.actionIndex)
                if (lifted == pinch?.first || lifted == pinch?.second) endPinch()
                if (pinch == null) startFingerDrag(event, event.actionIndex)
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> endNavigation()
        }
    }

    private fun startFingerDrag(event: MotionEvent, skip: Int = -1) {
        fingerDrag = null
        val remaining = event.pointerCount - if (skip < 0) 0 else 1
        if (viewport.zoom <= 1f || remaining != 1) return
        val index = if (skip == 0) 1 else 0
        if (event.getToolType(index) == MotionEvent.TOOL_TYPE_FINGER) {
            fingerDrag = FingerDrag(event.getPointerId(index), event.getX(index), event.getY(index))
        }
    }

    private fun dragWithFinger(event: MotionEvent) {
        val drag = fingerDrag ?: run {
            // A stroke may still be committing when the first touch arrives.
            startFingerDrag(event)
            return
        }
        val index = event.findPointerIndex(drag.id)
        if (event.pointerCount != 1 || index < 0) {
            fingerDrag = null
            return
        }
        val x = event.getX(index)
        val y = event.getY(index)
        if (!drag.started && hypot(x - drag.x, y - drag.y) <= touchSlop) return
        drag.started = true
        if (viewport.panBy(x - drag.x, y - drag.y)) updateTransform()
        drag.x = x
        drag.y = y
    }

    private fun movePinch(event: MotionEvent, old: Pinch) {
        val first = event.findPointerIndex(old.first)
        val second = event.findPointerIndex(old.second)
        if (first < 0 || second < 0) {
            endPinch()
            return
        }
        val new = pinchSample(event, first, second)
        viewport.change(new.span / old.span, old.x, old.y, new.x, new.y)
        pinch = new
        updateTransform()
        onViewportChanged()
    }

    private fun pinchSample(event: MotionEvent, a: Int, b: Int): Pinch {
        val ax = event.getX(a)
        val ay = event.getY(a)
        val bx = event.getX(b)
        val by = event.getY(b)
        return Pinch(event.getPointerId(a), event.getPointerId(b), (ax + bx) / 2, (ay + by) / 2,
            hypot(ax - bx, ay - by).coerceAtLeast(8f))
    }

    private fun endPinch() {
        if (pinch == null) return
        pinch = null
        paper.resetChunks()
        paper.invalidate()
    }

    private fun endNavigation() {
        fingerDrag = null
        endPinch()
    }

    private fun trackLasso(event: MotionEvent): Boolean {
        val index = event.actionIndex
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                if (lassoPointer == null && completed.isEmpty() &&
                    event.getToolType(index) == MotionEvent.TOOL_TYPE_STYLUS
                ) {
                    val x = event.getX(index)
                    val y = event.getY(index)
                    if (!visiblePage.contains(x, y)) {
                        select(emptyList())
                        return true
                    }
                    lassoPointer = event.getPointerId(index)
                    requestUnbufferedDispatch(event)
                    val point = pagePoint(x, y)
                    val handleMargin = 10f * resources.displayMetrics.density / viewport.scale
                    if (tool == InkTool.MOVE && hasSelection &&
                        point.x in (selectionBounds.left - handleMargin)..(selectionBounds.right + handleMargin) &&
                        point.y in (selectionBounds.top - handleMargin)..(selectionBounds.bottom + handleMargin)
                    ) {
                        moveStart = point
                        val ids = selected.mapTo(HashSet()) { it.id }
                        unmoved = marks.filterNot { it.id in ids }
                        paper.resetChunks()
                        paper.invalidate()
                    } else {
                        select(emptyList())
                        lassoPoint(point)
                    }
                }
            }
            MotionEvent.ACTION_MOVE -> {
                val pointer = lassoPointer?.let(event::findPointerIndex) ?: -1
                if (pointer >= 0) trackLassoPoint(pagePoint(event.getX(pointer), event.getY(pointer)))
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> {
                if (event.getPointerId(index) == lassoPointer) {
                    val completedNormally = !event.wasCanceled()
                    if (completedNormally) trackLassoPoint(pagePoint(event.getX(index), event.getY(index)))
                    val outline = if (completedNormally && moveStart == null) Lasso.closed(lassoPoints.toList()) else null
                    val originals = selected
                    val delta = moveBy
                    val moved = completedNormally && moveStart != null && (delta.x != 0f || delta.y != 0f)
                    resetLasso()
                    if (moved) {
                        val newMarks = originals.map { it.copy(offsetX = it.offsetX + delta.x, offsetY = it.offsetY + delta.y) }
                        val edit = MarkEdit(add = newMarks, remove = originals)
                        select(newMarks)
                        remember(edit)
                        applyEdit(edit)
                    } else outline?.let(onLasso)
                }
            }
            MotionEvent.ACTION_CANCEL -> resetLasso()
        }
        return true
    }

    private fun pagePoint(x: Float, y: Float): InkPoint {
        mappedPoint[0] = x
        mappedPoint[1] = y
        screenToPage.mapPoints(mappedPoint)
        return InkPoint(mappedPoint[0], mappedPoint[1])
    }

    private fun trackLassoPoint(point: InkPoint) {
        val start = moveStart
        if (start == null) {
            lassoPoint(point)
            return
        }
        fun clamp(proposed: Float, near: Float, far: Float, size: Int): Float {
            // Strokes drawn near an edge may already extend beyond the page with their brush width.
            val minimum = minOf(0f, -near)
            val maximum = maxOf(0f, size - far)
            return proposed.coerceIn(minimum, maximum)
        }
        moveBy = InkPoint(
            clamp(point.x - start.x, selectionBounds.left, selectionBounds.right, pageSize.width),
            clamp(point.y - start.y, selectionBounds.top, selectionBounds.bottom, pageSize.height),
        )
        paper.invalidate()
        guide.invalidate()
    }

    private fun lassoPoint(raw: InkPoint) {
        val point = InkPoint(
            raw.x.coerceIn(0f, pageSize.width.toFloat()),
            raw.y.coerceIn(0f, pageSize.height.toFloat()),
        )
        val last = lassoPoints.lastOrNull()
        if (last != null && kotlin.math.abs(last.x - point.x) + kotlin.math.abs(last.y - point.y) < 2f) return
        if (lassoPoints.size >= 512) {
            val stride = lassoPoints.filterIndexed { i, _ -> i % 2 == 0 }
            lassoPoints.clear()
            lassoPoints.addAll(stride)
        }
        lassoPoints.add(point)
        guide.invalidate()
    }

    private fun resetLasso() {
        lassoPointer = null
        if (moveStart != null) {
            moveStart = null
            unmoved = null
            moveBy = InkPoint(0f, 0f)
            paper.resetChunks()
            paper.invalidate()
        }
        lassoPoints.clear()
        guide.invalidate()
    }

    private inner class LassoGuide(context: Context) : View(context) {
        private val path = Path()
        private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xff287146.toInt()
            style = Paint.Style.STROKE
            strokeWidth = 1.8f
            pathEffect = DashPathEffect(floatArrayOf(5f, 3f), 0f)
        }

        override fun onDraw(canvas: Canvas) {
            if (!hasSelection && lassoPoints.isEmpty()) return
            canvas.save()
            canvas.concat(pageToScreen)
            if (hasSelection) {
                val pad = 3f / viewport.scale
                canvas.drawRect(
                    selectionBounds.left + moveBy.x - pad, selectionBounds.top + moveBy.y - pad,
                    selectionBounds.right + moveBy.x + pad, selectionBounds.bottom + moveBy.y + pad, line,
                )
            }
            lassoPoints.firstOrNull()?.let { first ->
                path.rewind()
                path.moveTo(first.x, first.y)
                for (index in 1 until lassoPoints.size) {
                    val point = lassoPoints[index]
                    path.lineTo(point.x, point.y)
                }
                canvas.drawPath(path, line)
            }
            canvas.restore()
        }
    }

    private data class ActivePen(
        val pointerId: Int,
        val strokeId: InProgressStrokeId,
        val pressure: Boolean,
    )

    private fun MotionEvent.wasCanceled() =
        Build.VERSION.SDK_INT >= 33 && flags and MotionEvent.FLAG_CANCELED != 0

    private inner class FinishedInk(context: Context) : View(context) {
        private val renderer = CanvasStrokeRenderer.create()
        private val backgroundPainter = PageBackgroundPainter()
        private val chunks = ArrayList<InkChunk>()

        fun resetChunks() {
            chunks.forEach { it.node.discardDisplayList() }
            chunks.clear()
        }

        override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
            super.onSizeChanged(w, h, oldw, oldh)
            resetChunks()
        }

        override fun onDraw(canvas: Canvas) {
            canvas.save()
            canvas.concat(pageToScreen)
            canvas.clipRect(0f, 0f, pageSize.width.toFloat(), pageSize.height.toFloat())
            canvas.drawColor(Color.WHITE)
            backgroundPainter.draw(canvas, pageSize, backgroundPage)
            val stationary = unmoved ?: marks
            if (canvas.isHardwareAccelerated) drawChunks(canvas, stationary)
            else stationary.forEach { renderer.drawMark(canvas, it, pageToScreen) }
            if (moveStart != null) {
                canvas.save()
                canvas.translate(moveBy.x, moveBy.y)
                selected.forEach { renderer.drawMark(canvas, it, pageToScreen) }
                canvas.restore()
            }
            canvas.restore()
        }

        private fun drawChunks(canvas: Canvas, marks: List<InkMark>) {
            val needed = (marks.size + CHUNK_SIZE - 1) / CHUNK_SIZE
            while (chunks.size > needed) chunks.removeAt(chunks.lastIndex).node.discardDisplayList()
            for (index in 0 until needed) {
                val start = index * CHUNK_SIZE
                val end = minOf(start + CHUNK_SIZE, marks.size)
                val lastId = marks[end - 1].id
                val chunk = chunks.getOrNull(index) ?: InkChunk(RenderNode("Ink $index")).also {
                    chunks.add(it)
                }
                if (chunk.lastId != lastId || !chunk.node.hasDisplayList()) {
                    chunk.node.setPosition(0, 0, pageSize.width, pageSize.height)
                    val target = chunk.node.beginRecording()
                    try {
                        for (i in start until end) {
                            renderer.drawMark(target, marks[i], pageToScreen)
                        }
                    } finally {
                        chunk.node.endRecording()
                    }
                    chunk.lastId = lastId
                }
                canvas.drawRenderNode(chunk.node)
            }
        }
    }

    private data class InkChunk(val node: RenderNode, var lastId: Long = -1)

    companion object {
        private const val CHUNK_SIZE = 64
    }
}
