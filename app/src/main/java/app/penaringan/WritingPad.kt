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
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.widget.FrameLayout
import android.widget.OverScroller
import androidx.ink.authoring.InProgressStrokeId
import androidx.ink.authoring.InProgressStrokesFinishedListener
import androidx.ink.authoring.InProgressStrokesView
import androidx.ink.brush.Brush
import androidx.ink.rendering.android.canvas.CanvasStrokeRenderer
import androidx.ink.strokes.Stroke
import kotlin.math.hypot

internal enum class InkTool(val label: String) {
    PEN("Pena"), LINE("Garis"), ERASE("Penghapus"), DELETE("Lasso Hapus"), MOVE("Lasso Pilih"),
}

/** A vertical stack of pages. Ink and backgrounds are held only for the pages near the viewport. */
internal class WritingPad(context: Context) : FrameLayout(context) {
    private class Page {
        var loaded = false
        var background: Bitmap? = null
        val marks = ArrayList<InkMark>()
        val chunks = ArrayList<InkChunk>()

        fun resetChunks() {
            chunks.forEach { it.node.discardDisplayList() }
            chunks.clear()
        }

        fun unload() {
            resetChunks()
            marks.clear()
            background = null
            loaded = false
        }
    }

    private data class PageEdit(val page: Int, val edit: MarkEdit)

    private var pages = arrayListOf(Page())
    private val paper = FinishedInk(context)
    private val wetInk = InProgressStrokesView(context)
    private val guide = LassoGuide(context)
    private val screenToPage = Matrix()
    private val viewport = PageViewport()
    private val margin = 7 * resources.displayMetrics.density
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()
    private val minFling = ViewConfiguration.get(context).scaledMinimumFlingVelocity.toFloat()
    private val maxFling = ViewConfiguration.get(context).scaledMaximumFlingVelocity.toFloat()

    /** Strokes the renderer is still finishing, with the page each one belongs to. */
    private val completed = LinkedHashMap<InProgressStrokeId, Int>()
    private var pen: ActivePen? = null
    private var line: ActiveLine? = null
    private var lassoPointer: Int? = null

    /** The pen while it erases, with the strokes it has taken off its page so far. */
    private class ActiveEraser(val pointerId: Int, val page: Int, var last: InkPoint) {
        val removed = ArrayList<InkMark>()
    }
    private var eraser: ActiveEraser? = null

    /** The page under the current line or lasso gesture. */
    private var activePage = 0
    private var selected = emptyList<InkMark>()
    private var selectionPage = 0
    private var selectionBounds = RectF()
    private var moveStart: InkPoint? = null
    private var moveBy = InkPoint(0f, 0f)
    private var unmoved: List<InkMark>? = null

    /** True while the pen drags the corner handle instead of the selection itself. */
    private var resizing = false
    private var scaleBy = 1f

    /** Copied ink. It outlives the open document, so it can be pasted into another one. */
    private class Clipboard(val marks: List<InkMark>, val bounds: RectF)
    private var clipboard: Clipboard? = null
    private var pinch: Pinch? = null
    private var fingerDrag: FingerDrag? = null
    private var velocity: VelocityTracker? = null
    private val fling = Fling()
    private var penInTouchStream = false
    private var twoFingerTap: TwoFingerTap? = null
    private var lastPenTime = 0L
    private val lassoPoints = ArrayList<InkPoint>()
    private val mappedPoint = FloatArray(2)
    private val history = ArrayDeque<PageEdit>()
    private var historyBytes = 0L
    private var undoWhenLoaded: Int? = null
    private var nextId = 1L
    private var penColor = 0xff202322.toInt()
    private var penSize = 2.1f

    /** How far the eraser reaches around the pen tip, in dp on screen, at any zoom. */
    var eraserRadiusDp = 8f

    var ready = false
    var tool = InkTool.PEN
        set(value) {
            if (field != value) {
                cancelPen()
                clearSelection()
            }
            field = value
        }
    var onEdit: (Int, MarkEdit) -> Unit = { _, _ -> }
    var onLasso: (Int, Lasso) -> Unit = { _, _ -> }
    var onViewportChanged: () -> Unit = {}
    var onTwoFingerTap: () -> Unit = {}
    var onSelectionChanged: () -> Unit = {}
    val canPaste get() = clipboard != null
    val pageCount get() = pages.size
    val currentPage get() = viewport.current
    val hasMarks get() = pages[currentPage].marks.isNotEmpty()
    val canUndo get() = history.isNotEmpty()
    val hasSelection get() = selected.isNotEmpty()
    val zoom get() = viewport.zoom
    val canZoomOut get() = viewport.canZoomOut
    val canZoomIn get() = viewport.canZoomIn
    val hasPendingInk get() =
        pen != null || completed.isNotEmpty() || line != null || lassoPointer != null || eraser != null

    init {
        contentDescription = "Halaman catatan. Gunakan pena untuk menulis."
        addView(paper, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        addView(wetInk, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        addView(guide, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        guide.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        wetInk.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        wetInk.addFinishedStrokesListener(object : InProgressStrokesFinishedListener {
            override fun onStrokesFinished(strokes: Map<InProgressStrokeId, Stroke>) {
                val added = LinkedHashMap<Int, ArrayList<InkMark>>()
                // Preserve input order even when the renderer delivers a batch.
                val iterator = completed.iterator()
                while (iterator.hasNext()) {
                    val (id, page) = iterator.next()
                    val stroke = strokes[id] ?: continue
                    added.getOrPut(page) { ArrayList() }.add(InkMark(nextId++, stroke, false))
                    iterator.remove()
                }
                added.forEach(::addMarks)
                wetInk.removeFinishedStrokes(strokes.keys)
            }
        })
        post { if (isAttachedToWindow) wetInk.eagerInit() }
    }

    fun setPen(color: Int, size: Float) {
        penColor = color
        penSize = size
    }

    private fun brushFor(page: Int): Brush {
        val size = viewport.size(page)
        return penBrush(penColor, penSize * maxOf(size.width, size.height) / 842f, false)
    }

    /** Shows a document at the given page. Page contents arrive later through [install]. */
    fun open(sizes: List<PageSize>, page: Int) {
        cancelPen()
        clearSelection()
        history.clear()
        historyBytes = 0
        undoWhenLoaded = null
        nextId = 1
        pages.forEach { it.unload() }
        pages = sizes.mapTo(ArrayList()) { Page() }
        viewport.setPages(sizes, page)
        viewportChanged()
    }

    fun install(page: Int, saved: List<InkMark>, background: Bitmap?) {
        val target = pages.getOrNull(page)?.takeUnless { it.loaded } ?: return
        target.marks.addAll(saved)
        target.background = background
        target.loaded = true
        nextId = maxOf(nextId, (saved.lastOrNull()?.id ?: 0L) + 1)
        paper.invalidate()
        if (undoWhenLoaded == page) undo()
    }

    fun pageSize(page: Int) = viewport.size(page)

    /** Adds an empty page as page [index] and scrolls to it. Zoom and undo history stay with their pages. */
    fun insertPage(index: Int, size: PageSize) {
        cancelPen()
        clearSelection()
        val sizes = pages.indices.mapTo(ArrayList<PageSize>(), viewport::size).apply { add(index, size) }
        pages.add(index, Page().apply { loaded = true })
        moveHistory { page -> if (page >= index) page + 1 else page }
        viewport.setPages(sizes, index, keepZoom = true)
        viewportChanged()
    }

    /** Removes page [index] with its undo history and shows the page that takes its place. */
    fun removePage(index: Int) {
        cancelPen()
        clearSelection()
        val sizes = pages.indices.filter { it != index }.map(viewport::size)
        pages.removeAt(index).unload()
        moveHistory { page -> if (page > index) page - 1 else page.takeIf { it < index } }
        viewport.setPages(sizes, minOf(index, sizes.lastIndex), keepZoom = true)
        viewportChanged()
    }

    /** Renumbers undo steps after pages move. Steps mapped to null are dropped. */
    private fun moveHistory(move: (Int) -> Int?) {
        val kept = history.mapNotNull { step -> move(step.page)?.let { step.copy(page = it) } }
        history.clear()
        history.addAll(kept)
        historyBytes = kept.sumOf { it.edit.estimatedBytes() }
        undoWhenLoaded = undoWhenLoaded?.let(move)
    }

    /** The next page worth loading, starting with what is on screen. */
    fun missingPage(): Int? {
        if (width == 0 || height == 0) return null
        val visible = viewport.visiblePages()
        return visible.firstOrNull { !pages[it].loaded }
            ?: listOf(visible.last + 1, visible.first - 1).firstOrNull { pages.getOrNull(it)?.loaded == false }
    }

    /** Frees pages far from the screen. Call only when their ink is stored. */
    fun releaseDistantPages() {
        if (hasPendingInk || width == 0 || height == 0) return
        val visible = viewport.visiblePages()
        val keep = visible.first - KEEP_PAGES..visible.last + KEEP_PAGES
        pages.forEachIndexed { index, page ->
            if (page.loaded && index !in keep && !(hasSelection && index == selectionPage)) page.unload()
        }
    }

    fun goTo(page: Int) {
        if (hasPendingInk) return
        endNavigation()
        viewport.goTo(page)
        viewportChanged()
    }

    fun snapshot(page: Int = currentPage): List<InkMark> = pages[page].marks.toList()

    fun undo() {
        undoWhenLoaded = null
        if (hasPendingInk) return
        val (page, edit) = history.lastOrNull() ?: return
        clearSelection()
        if (page !in viewport.visiblePages()) goTo(page)
        if (!pages[page].loaded) {
            undoWhenLoaded = page
            return
        }
        history.removeLast()
        historyBytes -= edit.estimatedBytes()
        focusPage(page)
        applyEdit(page, edit.reversed())
    }

    fun clear(page: Int) {
        if (!hasPendingInk) delete(page, snapshot(page))
    }

    fun delete(page: Int, removed: List<InkMark>) {
        if (removed.isEmpty()) return
        clearSelection()
        val edit = MarkEdit(remove = removed)
        remember(page, edit)
        applyEdit(page, edit)
    }

    fun select(page: Int, items: List<InkMark>) {
        val changed = selected.isNotEmpty() || items.isNotEmpty()
        selectionPage = page
        selected = items
        selectionBounds = inkBounds(items)
        guide.invalidate()
        if (changed) onSelectionChanged()
    }

    private fun clearSelection() = select(0, emptyList())

    /** Keeps the selected ink for [paste]. Returns how many strokes were copied. */
    fun copySelection(): Int {
        if (!hasSelection) return 0
        clipboard = Clipboard(selected.toList(), RectF(selectionBounds))
        onSelectionChanged()
        return selected.size
    }

    fun deleteSelection() {
        if (hasSelection && !hasPendingInk) delete(selectionPage, selected)
    }

    /**
     * Adds a copy of the clipboard to the page in view, centred on the screen and kept on the page.
     * The copy becomes the selection, ready to be moved or resized. Undo removes it.
     */
    fun paste(): Boolean {
        val clip = clipboard ?: return false
        val page = currentPage
        if (hasPendingInk || width == 0 || !pages[page].loaded) return false
        val size = viewport.size(page)
        val toScreen = Matrix()
        pageToScreen(page, toScreen)
        val toPage = Matrix()
        toScreen.invert(toPage)
        val center = floatArrayOf(width / 2f, height / 2f)
        toPage.mapPoints(center)
        val bounds = clip.bounds
        var dx = center[0].coerceIn(0f, size.width.toFloat()) - bounds.centerX()
        var dy = center[1].coerceIn(0f, size.height.toFloat()) - bounds.centerY()
        // Pasting where the original still sits would hide the copy behind it.
        if (kotlin.math.abs(dx) < PASTE_STEP / 2 && kotlin.math.abs(dy) < PASTE_STEP / 2) {
            dx += PASTE_STEP
            dy += PASTE_STEP
        }
        dx = dx.coerceIn(-bounds.left, maxOf(-bounds.left, size.width - bounds.right))
        dy = dy.coerceIn(-bounds.top, maxOf(-bounds.top, size.height - bounds.bottom))
        val copies = clip.marks.map { it.copy(id = nextId++, offsetX = it.offsetX + dx, offsetY = it.offsetY + dy) }
        val edit = MarkEdit(add = copies)
        remember(page, edit)
        applyEdit(page, edit)
        select(page, copies)
        return true
    }

    /** Where the selection box is drawn, in view pixels. */
    fun selectionOnScreen(): RectF? {
        if (!hasSelection) return null
        val matrix = Matrix()
        pageToScreen(selectionPage, matrix)
        return RectF(selectionBounds).also(matrix::mapRect)
    }

    fun changeZoom(multiplier: Float) {
        if (!ready || hasPendingInk) return
        endNavigation()
        viewport.step(multiplier)
        resetChunks()
        viewportChanged()
    }

    fun fitPage() {
        if (!ready || hasPendingInk) return
        endNavigation()
        viewport.fitPage()
        resetChunks()
        viewportChanged()
    }

    private fun focusPage(page: Int) {
        if (page == currentPage) return
        viewport.focus(page)
        onViewportChanged()
    }

    private fun resetChunks() = pages.forEach { it.resetChunks() }

    private fun addMarks(page: Int, added: List<InkMark>) {
        pages[page].marks.addAll(added)
        paper.invalidate()
        added.forEach { remember(page, MarkEdit(add = listOf(it))) }
        onEdit(page, MarkEdit(add = added))
    }

    private fun applyEdit(page: Int, edit: MarkEdit) {
        val marks = pages[page].marks
        if (edit.remove.isNotEmpty()) {
            val ids = edit.remove.mapTo(HashSet()) { it.id }
            marks.removeAll { it.id in ids }
        }
        if (edit.add.isNotEmpty()) {
            marks.addAll(edit.add)
            marks.sortBy { it.id }
        }
        pages[page].resetChunks()
        paper.invalidate()
        onEdit(page, edit)
    }

    private fun remember(page: Int, edit: MarkEdit) {
        undoWhenLoaded = null
        history.addLast(PageEdit(page, edit))
        historyBytes += edit.estimatedBytes()
        while (history.size > 100 || historyBytes > 16 * 1024 * 1024) {
            historyBytes -= history.removeFirst().edit.estimatedBytes()
        }
    }

    private fun MarkEdit.estimatedBytes(): Long =
        add.sumOf { 160L + 24L * it.stroke.inputs.size } + remove.sumOf { 160L + 24L * it.stroke.inputs.size }

    fun cancelPen() {
        pen?.let { wetInk.cancelStroke(it.strokeId) }
        pen = null
        resetLine()
        resetLasso()
        cancelEraser()
        endNavigation()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        cancelPen()
        viewport.layout(w, h, margin)
        resetChunks()
        redraw()
        // Listeners update labels, which must wait until this layout pass is over.
        post { onViewportChanged() }
    }

    private fun redraw() {
        paper.invalidate()
        guide.invalidate()
    }

    private fun viewportChanged() {
        redraw()
        onViewportChanged()
    }

    private fun pageToScreen(page: Int, target: Matrix) {
        val scale = viewport.scale(page)
        target.setScale(scale, scale)
        target.postTranslate(viewport.left, viewport.top(page))
    }

    /** Directs page coordinates to the loaded page under a view point, if there is one. */
    private fun activatePage(x: Float, y: Float): Boolean {
        val page = viewport.hitPage(x, y)?.takeIf { pages[it].loaded } ?: return false
        activePage = page
        val matrix = Matrix()
        pageToScreen(page, matrix)
        matrix.invert(screenToPage)
        focusPage(page)
        return true
    }

    override fun onInterceptTouchEvent(event: MotionEvent): Boolean = true

    // The canvas reads pointer paths and has no separate click action.
    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!ready || width == 0 || height == 0) return true
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            // The palm often lands again just after the pen lifts. That touch must not scroll the pages.
            penInTouchStream = event.eventTime - lastPenTime < PALM_GUARD_MS
            endNavigation()
        }
        if ((event.actionMasked == MotionEvent.ACTION_DOWN || event.actionMasked == MotionEvent.ACTION_POINTER_DOWN) &&
            event.isPen(event.actionIndex)
        ) {
            penInTouchStream = true
            endNavigation()
        }
        if ((0 until event.pointerCount).any { event.isPen(it) }) {
            lastPenTime = event.eventTime
        }
        if (!penInTouchStream && !hasPendingInk) trackNavigation(event)
        trackTwoFingerTap(event)
        // The eraser end of a pen, or the pen with its side button held, erases whatever the tool is.
        if (eraser != null || startsErasing(event)) return trackEraser(event)
        return when (tool) {
            InkTool.PEN -> trackPen(event)
            InkTool.LINE -> trackLine(event)
            InkTool.ERASE -> trackEraser(event)
            InkTool.DELETE, InkTool.MOVE -> trackLasso(event)
        }
    }

    private fun MotionEvent.isPen(index: Int) = getToolType(index).let {
        it == MotionEvent.TOOL_TYPE_STYLUS || it == MotionEvent.TOOL_TYPE_ERASER
    }

    /** A pen landing as an eraser while no other pen gesture is under way. */
    private fun startsErasing(event: MotionEvent): Boolean {
        val action = event.actionMasked
        if (action != MotionEvent.ACTION_DOWN && action != MotionEvent.ACTION_POINTER_DOWN) return false
        if (pen != null || line != null || lassoPointer != null) return false
        val index = event.actionIndex
        return event.getToolType(index) == MotionEvent.TOOL_TYPE_ERASER ||
            (event.getToolType(index) == MotionEvent.TOOL_TYPE_STYLUS &&
                event.buttonState and MotionEvent.BUTTON_STYLUS_PRIMARY != 0)
    }

    /**
     * Removes every whole stroke the pen tip passes over. Strokes disappear as they are touched, and
     * the gesture becomes one undo step when the pen lifts. A cancelled gesture puts them back.
     */
    private fun trackEraser(event: MotionEvent): Boolean {
        val index = event.actionIndex
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                if (eraser == null && completed.isEmpty() && event.isPen(index) &&
                    activatePage(event.getX(index), event.getY(index))
                ) {
                    clearSelection()
                    requestUnbufferedDispatch(event)
                    val point = pagePoint(event.getX(index), event.getY(index))
                    eraser = ActiveEraser(event.getPointerId(index), activePage, point)
                    eraseTo(point)
                }
            }
            MotionEvent.ACTION_MOVE -> eraser?.let {
                val pointer = event.findPointerIndex(it.pointerId)
                if (pointer >= 0) {
                    for (h in 0 until event.historySize) {
                        eraseTo(pagePoint(event.getHistoricalX(pointer, h), event.getHistoricalY(pointer, h)))
                    }
                    eraseTo(pagePoint(event.getX(pointer), event.getY(pointer)))
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> eraser?.let {
                if (event.getPointerId(index) == it.pointerId) {
                    if (event.wasCanceled()) cancelEraser()
                    else {
                        eraseTo(pagePoint(event.getX(index), event.getY(index)))
                        finishEraser()
                    }
                }
            }
            MotionEvent.ACTION_CANCEL -> cancelEraser()
        }
        return true
    }

    private fun eraserRadius(page: Int) = eraserRadiusDp * resources.displayMetrics.density / viewport.scale(page)

    private fun eraseTo(point: InkPoint) {
        val active = eraser ?: return
        val page = pages[active.page]
        val hit = touchedMarks(active.last, point, eraserRadius(active.page), page.marks)
        active.last = point
        if (hit.isNotEmpty()) {
            val ids = hit.mapTo(HashSet()) { it.id }
            page.marks.removeAll { it.id in ids }
            active.removed.addAll(hit)
            page.resetChunks()
            paper.invalidate()
        }
        guide.invalidate()
    }

    private fun finishEraser() {
        val active = eraser ?: return
        eraser = null
        guide.invalidate()
        if (active.removed.isEmpty()) return
        val edit = MarkEdit(remove = active.removed.toList())
        remember(active.page, edit)
        applyEdit(active.page, edit)
    }

    private fun cancelEraser() {
        val active = eraser ?: return
        eraser = null
        if (active.removed.isNotEmpty()) {
            val page = pages[active.page]
            page.marks.addAll(active.removed)
            page.marks.sortBy { it.id }
            page.resetChunks()
            paper.invalidate()
        }
        guide.invalidate()
    }

    private fun trackPen(event: MotionEvent): Boolean {
        val index = event.actionIndex
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                // A palm can be the first pointer. Always check the new pointer's tool type.
                if (pen == null && event.getToolType(index) == MotionEvent.TOOL_TYPE_STYLUS &&
                    activatePage(event.getX(index), event.getY(index))
                ) {
                    val pointerId = event.getPointerId(index)
                    requestUnbufferedDispatch(event)
                    val strokeId = wetInk.startStroke(event, pointerId, brushFor(activePage), screenToPage)
                    pen = ActivePen(pointerId, strokeId, activePage)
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
                        completed[it.strokeId] = it.page
                        wetInk.finishStroke(event, it.pointerId, it.strokeId)
                    }
                }
            }
            MotionEvent.ACTION_CANCEL -> cancelPen()
        }
        return true
    }

    /** Draws a straight line from where the pen lands to where it lifts. */
    private fun trackLine(event: MotionEvent): Boolean {
        val index = event.actionIndex
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                if (line == null && event.getToolType(index) == MotionEvent.TOOL_TYPE_STYLUS &&
                    activatePage(event.getX(index), event.getY(index))
                ) {
                    requestUnbufferedDispatch(event)
                    line = ActiveLine(
                        event.getPointerId(index), pagePoint(event.getX(index), event.getY(index)), brushFor(activePage),
                    )
                }
            }
            MotionEvent.ACTION_MOVE -> line?.let {
                val pointer = event.findPointerIndex(it.pointerId)
                if (pointer >= 0) stretchLine(it, pagePoint(event.getX(pointer), event.getY(pointer)))
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> line?.let {
                if (event.getPointerId(index) == it.pointerId) {
                    if (!event.wasCanceled()) stretchLine(it, pagePoint(event.getX(index), event.getY(index)))
                    val stroke = it.stroke.takeUnless { event.wasCanceled() }
                    resetLine()
                    if (stroke != null) addMarks(activePage, listOf(InkMark(nextId++, stroke, false)))
                }
            }
            MotionEvent.ACTION_CANCEL -> resetLine()
        }
        return true
    }

    private fun stretchLine(line: ActiveLine, raw: InkPoint) {
        val end = onPage(raw)
        line.stroke = if (hypot(end.x - line.start.x, end.y - line.start.y) < MIN_LINE_LENGTH) null
        else lineStroke(line.brush, line.start, end)
        paper.invalidate()
    }

    private fun resetLine() {
        if (line == null) return
        line = null
        paper.invalidate()
    }

    /** Two fingers that land together and lift without moving. */
    private class TwoFingerTap(val start: Long) {
        val origins = HashMap<Int, InkPoint>()
        var failed = false
    }

    /**
     * Reports a quick two-finger tap, the shortcut for undo. Any movement, a third touch, the pen, or a
     * touch the system cancels as a palm makes the gesture something else.
     */
    private fun trackTwoFingerTap(event: MotionEvent) {
        val tap = twoFingerTap
        fun isFinger(index: Int) = event.getToolType(index) == MotionEvent.TOOL_TYPE_FINGER
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> twoFingerTap = if (isFinger(0) && !penInTouchStream) {
                TwoFingerTap(event.eventTime).apply { origins[event.getPointerId(0)] = InkPoint(event.getX(0), event.getY(0)) }
            } else null
            MotionEvent.ACTION_POINTER_DOWN -> tap?.let {
                val index = event.actionIndex
                if (it.origins.size >= 2 || !isFinger(index) || event.eventTime - it.start > TAP_LANDING_MS) it.failed = true
                else it.origins[event.getPointerId(index)] = InkPoint(event.getX(index), event.getY(index))
            }
            MotionEvent.ACTION_MOVE -> tap?.let {
                val moved = it.origins.any { (id, origin) ->
                    val index = event.findPointerIndex(id)
                    index >= 0 && hypot(event.getX(index) - origin.x, event.getY(index) - origin.y) > touchSlop * 2
                }
                if (moved) it.failed = true
            }
            MotionEvent.ACTION_POINTER_UP -> if (event.wasCanceled()) tap?.failed = true
            MotionEvent.ACTION_UP -> {
                twoFingerTap = null
                if (tap != null && !tap.failed && tap.origins.size == 2 && !penInTouchStream && !event.wasCanceled() &&
                    event.eventTime - tap.start <= TAP_DURATION_MS
                ) onTwoFingerTap()
            }
            MotionEvent.ACTION_CANCEL -> twoFingerTap = null
        }
    }

    private data class Pinch(val first: Int, val second: Int, val x: Float, val y: Float, val span: Float)

    private data class FingerDrag(val id: Int, var x: Float, var y: Float, var started: Boolean = false)

    private fun trackNavigation(event: MotionEvent) {
        velocity?.addMovement(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> startFingerDrag(event)
            MotionEvent.ACTION_POINTER_DOWN -> if (pinch == null) {
                endDrag()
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
            MotionEvent.ACTION_UP -> {
                val tracker = velocity?.takeIf { fingerDrag?.started == true }
                tracker?.computeCurrentVelocity(1000, maxFling)
                val vx = tracker?.xVelocity ?: 0f
                val vy = tracker?.yVelocity ?: 0f
                endNavigation()
                if (hypot(vx, vy) >= minFling) fling.start(vx, vy)
            }
            MotionEvent.ACTION_CANCEL -> endNavigation()
        }
    }

    private fun startFingerDrag(event: MotionEvent, skip: Int = -1) {
        endDrag()
        val remaining = event.pointerCount - if (skip < 0) 0 else 1
        if (remaining != 1) return
        val index = if (skip == 0) 1 else 0
        if (event.getToolType(index) == MotionEvent.TOOL_TYPE_FINGER) {
            fingerDrag = FingerDrag(event.getPointerId(index), event.getX(index), event.getY(index))
            velocity = VelocityTracker.obtain()
        }
    }

    private fun endDrag() {
        fingerDrag = null
        velocity?.recycle()
        velocity = null
    }

    private fun dragWithFinger(event: MotionEvent) {
        val drag = fingerDrag ?: run {
            // A stroke may still be committing when the first touch arrives.
            startFingerDrag(event)
            return
        }
        val index = event.findPointerIndex(drag.id)
        if (event.pointerCount != 1 || index < 0) {
            endDrag()
            return
        }
        val x = event.getX(index)
        val y = event.getY(index)
        if (!drag.started && hypot(x - drag.x, y - drag.y) <= touchSlop) return
        drag.started = true
        if (viewport.panBy(x - drag.x, y - drag.y)) viewportChanged()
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
        viewportChanged()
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
        resetChunks()
        paper.invalidate()
    }

    private fun endNavigation() {
        fling.stop()
        endDrag()
        endPinch()
    }

    /** Keeps the pages moving after a quick swipe. */
    private inner class Fling : Runnable {
        private val scroller = OverScroller(context)
        private var x = 0
        private var y = 0

        fun start(vx: Float, vy: Float) {
            x = 0
            y = 0
            scroller.fling(0, 0, vx.toInt(), vy.toInt(), Int.MIN_VALUE, Int.MAX_VALUE, Int.MIN_VALUE, Int.MAX_VALUE)
            postOnAnimation(this)
        }

        fun stop() {
            scroller.forceFinished(true)
            removeCallbacks(this)
        }

        override fun run() {
            if (!scroller.computeScrollOffset()) return
            val dx = scroller.currX - x
            val dy = scroller.currY - y
            x = scroller.currX
            y = scroller.currY
            if (dx != 0 || dy != 0) {
                if (!viewport.panBy(dx.toFloat(), dy.toFloat())) {
                    stop()
                    return
                }
                viewportChanged()
            }
            postOnAnimation(this)
        }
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
                    if (!activatePage(x, y)) {
                        clearSelection()
                        return true
                    }
                    lassoPointer = event.getPointerId(index)
                    requestUnbufferedDispatch(event)
                    val point = pagePoint(x, y)
                    val density = resources.displayMetrics.density / viewport.scale(activePage)
                    val handleMargin = 10f * density
                    val onSelection = tool == InkTool.MOVE && hasSelection && activePage == selectionPage
                    // The corner handle resizes. It is checked first, because it sits on the edge of the box.
                    val onHandle = onSelection && hypot(
                        point.x - (selectionBounds.right + HANDLE_GAP_DP * density),
                        point.y - (selectionBounds.bottom + HANDLE_GAP_DP * density),
                    ) <= HANDLE_TOUCH_DP * density
                    if (onHandle || onSelection &&
                        point.x in (selectionBounds.left - handleMargin)..(selectionBounds.right + handleMargin) &&
                        point.y in (selectionBounds.top - handleMargin)..(selectionBounds.bottom + handleMargin)
                    ) {
                        resizing = onHandle
                        moveStart = point
                        val ids = selected.mapTo(HashSet()) { it.id }
                        unmoved = pages[activePage].marks.filterNot { it.id in ids }
                        pages[activePage].resetChunks()
                        paper.invalidate()
                    } else {
                        clearSelection()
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
                    val factor = scaleBy
                    val anchorX = selectionBounds.left
                    val anchorY = selectionBounds.top
                    val transformed = completedNormally && moveStart != null &&
                        (if (resizing) factor != 1f else delta.x != 0f || delta.y != 0f)
                    val wasResizing = resizing
                    resetLasso()
                    if (transformed) {
                        val newMarks = if (wasResizing) originals.map { it.scaled(anchorX, anchorY, factor) }
                        else originals.map { it.copy(offsetX = it.offsetX + delta.x, offsetY = it.offsetY + delta.y) }
                        val edit = MarkEdit(add = newMarks, remove = originals)
                        select(activePage, newMarks)
                        remember(activePage, edit)
                        applyEdit(activePage, edit)
                    } else outline?.let { onLasso(activePage, it) }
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

    private fun onPage(point: InkPoint): InkPoint {
        val size = viewport.size(activePage)
        return InkPoint(point.x.coerceIn(0f, size.width.toFloat()), point.y.coerceIn(0f, size.height.toFloat()))
    }

    private fun trackLassoPoint(point: InkPoint) {
        val start = moveStart
        if (start == null) {
            lassoPoint(point)
            return
        }
        if (resizing) {
            scaleBy = resizeFactor(point)
            paper.invalidate()
            guide.invalidate()
            return
        }
        fun clamp(proposed: Float, near: Float, far: Float, size: Int): Float {
            // Strokes drawn near an edge may already extend beyond the page with their brush width.
            val minimum = minOf(0f, -near)
            val maximum = maxOf(0f, size - far)
            return proposed.coerceIn(minimum, maximum)
        }
        val pageSize = viewport.size(activePage)
        moveBy = InkPoint(
            clamp(point.x - start.x, selectionBounds.left, selectionBounds.right, pageSize.width),
            clamp(point.y - start.y, selectionBounds.top, selectionBounds.bottom, pageSize.height),
        )
        paper.invalidate()
        guide.invalidate()
    }

    /**
     * The size the dragged corner asks for, kept in proportion. The box keeps its top left corner,
     * cannot shrink below a few points, and cannot grow past the page.
     */
    private fun resizeFactor(point: InkPoint): Float {
        val box = selectionBounds
        val w = box.width().coerceAtLeast(1f)
        val h = box.height().coerceAtLeast(1f)
        // How far along the box's diagonal the pen has gone.
        val along = ((point.x - box.left) * w + (point.y - box.top) * h) / (w * w + h * h)
        val page = viewport.size(selectionPage)
        val fits = minOf((page.width - box.left) / w, (page.height - box.top) / h)
        val smallest = maxOf(MIN_SCALE, MIN_SELECTION / maxOf(w, h))
        val largest = maxOf(1f, minOf(MAX_SCALE, fits))
        return along.coerceIn(minOf(smallest, 1f), largest)
    }

    private fun lassoPoint(raw: InkPoint) {
        val point = onPage(raw)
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
            resizing = false
            scaleBy = 1f
            pages[selectionPage].resetChunks()
            paper.invalidate()
        }
        lassoPoints.clear()
        guide.invalidate()
    }

    private inner class LassoGuide(context: Context) : View(context) {
        private val path = Path()
        private val pageToScreen = Matrix()
        private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xff287146.toInt()
            style = Paint.Style.STROKE
            strokeWidth = 1.8f
            pathEffect = DashPathEffect(floatArrayOf(5f, 3f), 0f)
        }
        private val handle = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xff2f6b52.toInt() }
        private val eraserRing = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xff526459.toInt()
            style = Paint.Style.STROKE
        }
        private val eraserFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x33ffffff }
        private val handleRing = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.STROKE
        }

        override fun onDraw(canvas: Canvas) {
            val erasing = eraser
            if (!hasSelection && lassoPoints.isEmpty() && erasing == null) return
            val page = erasing?.page ?: if (hasSelection) selectionPage else activePage
            pageToScreen(page, pageToScreen)
            canvas.save()
            canvas.concat(pageToScreen)
            // The eraser's reach, around the pen tip.
            if (erasing != null) {
                val radius = eraserRadius(page)
                eraserRing.strokeWidth = 1.5f * resources.displayMetrics.density / viewport.scale(page)
                canvas.drawCircle(erasing.last.x, erasing.last.y, radius, eraserFill)
                canvas.drawCircle(erasing.last.x, erasing.last.y, radius, eraserRing)
            }
            if (hasSelection) {
                val unit = 1f / viewport.scale(page)
                val pad = 3f * unit
                val box = selectionBounds
                val left = box.left + moveBy.x
                val top = box.top + moveBy.y
                val right = left + box.width() * scaleBy
                val bottom = top + box.height() * scaleBy
                canvas.drawRect(left - pad, top - pad, right + pad, bottom + pad, line)
                // The handle to resize, in the bottom right corner, at a fixed size on screen.
                if (tool == InkTool.MOVE) {
                    val density = resources.displayMetrics.density * unit
                    val x = right + HANDLE_GAP_DP * density
                    val y = bottom + HANDLE_GAP_DP * density
                    handleRing.strokeWidth = 2f * density
                    canvas.drawCircle(x, y, HANDLE_RADIUS_DP * density, handle)
                    canvas.drawCircle(x, y, HANDLE_RADIUS_DP * density, handleRing)
                }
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
        val page: Int,
    )

    private class ActiveLine(val pointerId: Int, val start: InkPoint, val brush: Brush) {
        var stroke: Stroke? = null
    }

    private fun MotionEvent.wasCanceled() =
        Build.VERSION.SDK_INT >= 33 && flags and MotionEvent.FLAG_CANCELED != 0

    private inner class FinishedInk(context: Context) : View(context) {
        private val renderer = CanvasStrokeRenderer.create()
        private val backgroundPainter = PageBackgroundPainter()
        private val pageToScreen = Matrix()
        private val notice = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xff526459.toInt()
            textAlign = Paint.Align.CENTER
        }

        override fun onDraw(canvas: Canvas) {
            for (page in viewport.visiblePages()) drawPage(canvas, page)
        }

        private fun drawPage(canvas: Canvas, index: Int) {
            val page = pages[index]
            val size = viewport.size(index)
            pageToScreen(index, pageToScreen)
            canvas.save()
            canvas.concat(pageToScreen)
            canvas.clipRect(0f, 0f, size.width.toFloat(), size.height.toFloat())
            canvas.drawColor(Color.WHITE)
            if (page.loaded) {
                backgroundPainter.draw(canvas, size, page.background)
                val moving = moveStart != null && index == selectionPage
                val stationary = if (moving) unmoved ?: page.marks else page.marks
                if (canvas.isHardwareAccelerated) drawChunks(canvas, size, page.chunks, stationary)
                else stationary.forEach { renderer.drawMark(canvas, it, pageToScreen) }
                if (moving) {
                    canvas.save()
                    canvas.translate(moveBy.x, moveBy.y)
                    if (resizing) {
                        canvas.translate(selectionBounds.left, selectionBounds.top)
                        canvas.scale(scaleBy, scaleBy)
                        canvas.translate(-selectionBounds.left, -selectionBounds.top)
                    }
                    selected.forEach { renderer.drawMark(canvas, it, pageToScreen) }
                    canvas.restore()
                }
                if (index == activePage) line?.stroke?.let { renderer.draw(canvas, it, pageToScreen) }
            } else {
                notice.textSize = size.width / 40f
                canvas.drawText("Memuat halaman…", size.width / 2f, size.height / 2f, notice)
            }
            canvas.restore()
        }

        private fun drawChunks(canvas: Canvas, size: PageSize, chunks: ArrayList<InkChunk>, marks: List<InkMark>) {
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
                    chunk.node.setPosition(0, 0, size.width, size.height)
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
        private const val KEEP_PAGES = 2
        private const val PALM_GUARD_MS = 300L

        /** The resize handle: its gap from the box corner, drawn radius, and touch radius, in dp. */
        private const val HANDLE_GAP_DP = 6f
        private const val HANDLE_RADIUS_DP = 9f
        private const val HANDLE_TOUCH_DP = 28f

        /** Resizing limits: the smallest box side in page points, and the scale range. */
        private const val MIN_SELECTION = 6f
        private const val MIN_SCALE = 0.1f
        private const val MAX_SCALE = 10f

        /** How far a paste lands from its original when it would otherwise cover it, in page points. */
        private const val PASTE_STEP = 24f

        /** The second finger must land this soon after the first. */
        private const val TAP_LANDING_MS = 150L

        /** Both fingers must lift this soon after the first one landed. */
        private const val TAP_DURATION_MS = 350L
        private const val MIN_LINE_LENGTH = 2f
    }
}
