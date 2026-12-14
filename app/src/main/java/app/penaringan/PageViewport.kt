package app.penaringan

/**
 * Pages stacked from top to bottom, all drawn at the same width.
 *
 * Content units are view pixels at 100% zoom. Offsets use doubles because a 300-page document at
 * 400% is millions of pixels tall, where a float can no longer place ink to the pixel.
 */
internal class PageViewport {
    private var viewWidth = 0f
    private var viewHeight = 0f
    private var margin = 0f
    private var pages = listOf(PageSize())
    private var tops = DoubleArray(1)
    private var contentWidth = 1.0
    private var contentHeight = 1.0
    private var originX = 0.0
    private var originY = 0.0
    private var minZoom = 1f
    var zoom = 1f
        private set

    /** The page that page-level actions apply to. */
    var current = 0
        private set
    val pageCount get() = pages.size
    val centerX get() = viewWidth / 2
    val centerY get() = viewHeight / 2
    val left get() = originX.toFloat()
    val canZoomOut get() = zoom > minZoom
    val canZoomIn get() = zoom < MAX_ZOOM

    fun size(page: Int) = pages[page]
    fun scale(page: Int) = (contentWidth / pages[page].width * zoom).toFloat()
    fun top(page: Int) = (originY + tops[page] * zoom).toFloat()
    fun bottom(page: Int) = (originY + (tops[page] + height(page)) * zoom).toFloat()

    fun setPages(sizes: List<PageSize>, page: Int, keepZoom: Boolean = false) {
        require(sizes.isNotEmpty())
        pages = sizes.toList()
        if (!keepZoom) zoom = 1f
        current = page.coerceIn(sizes.indices)
        measure()
        goTo(current)
    }

    fun layout(width: Int, height: Int, margin: Float) {
        val firstLayout = viewWidth <= 0f || viewHeight <= 0f
        // Keep the line at the top edge in place, so rotation and full screen do not lose the reading position.
        val page = pageAt(-originY / zoom)
        val offset = (-originY / zoom - tops[page]) / height(page)
        val middle = (centerX - originX) / (contentWidth * zoom)
        viewWidth = width.toFloat()
        viewHeight = height.toFloat()
        this.margin = margin
        measure()
        if (firstLayout) {
            goTo(current)
            return
        }
        zoom = zoom.coerceIn(minZoom, MAX_ZOOM)
        position(centerX - middle * contentWidth * zoom, -(tops[page] + offset * height(page)) * zoom)
    }

    fun goTo(page: Int) {
        current = page.coerceIn(pages.indices)
        position(originX, margin - tops[current] * zoom)
    }

    /** Shows the whole current page. */
    fun fitPage() {
        val available = (viewHeight - margin * 2).coerceAtLeast(1f)
        zoom = (available / height(current)).toFloat().coerceIn(minZoom, 1f)
        position(originX, centerY - (tops[current] + height(current) / 2) * zoom)
    }

    fun change(multiplier: Float, oldX: Float, oldY: Float, newX: Float = oldX, newY: Float = oldY) {
        val x = (oldX - originX) / zoom
        val y = (oldY - originY) / zoom
        zoom = (zoom * multiplier).coerceIn(minZoom, MAX_ZOOM)
        position(newX - x * zoom, newY - y * zoom)
        trackCurrent()
    }

    /** Button steps stop at 100% so that repeated taps always find the full-width view again. */
    fun step(multiplier: Float) {
        val target = zoom * multiplier
        val crossesFullWidth = (zoom < 1f && target > 1f) || (zoom > 1f && target < 1f)
        change(if (crossesFullWidth) 1f / zoom else multiplier, centerX, centerY)
    }

    fun panBy(dx: Float, dy: Float): Boolean {
        val beforeX = originX
        val beforeY = originY
        position(beforeX + dx, beforeY + dy)
        if (originX == beforeX && originY == beforeY) return false
        if (originY != beforeY) trackCurrent()
        return true
    }

    /** Marks a page as current without scrolling, for example when the pen starts writing on it. */
    fun focus(page: Int) {
        current = page.coerceIn(pages.indices)
    }

    fun visiblePages(): IntRange {
        val first = pageAt(-originY / zoom)
        val last = pageAt((viewHeight - originY) / zoom)
        // The top edge can sit in the gap that follows a page.
        return (if (bottom(first) <= 0f && first < last) first + 1 else first)..last
    }

    /** The page under a view point, or null in the desk area around and between pages. */
    fun hitPage(x: Float, y: Float): Int? {
        if (x < originX || x > originX + contentWidth * zoom) return null
        val page = pageAt((y - originY) / zoom)
        return page.takeIf { y >= top(it) && y <= bottom(it) }
    }

    private fun height(page: Int) = pages[page].height * (contentWidth / pages[page].width)

    /** The last page starting at or above a content offset. */
    private fun pageAt(y: Double): Int {
        val found = tops.binarySearch(y)
        return (if (found >= 0) found else -found - 2).coerceIn(pages.indices)
    }

    private fun measure() {
        contentWidth = (viewWidth - margin * 2).coerceAtLeast(1f).toDouble()
        val gap = margin * 2.0
        tops = DoubleArray(pages.size)
        for (i in 1 until pages.size) tops[i] = tops[i - 1] + height(i - 1) + gap
        contentHeight = tops.last() + height(pages.lastIndex)
        val tallest = pages.indices.maxOf(::height)
        minZoom = ((viewHeight - margin * 2) / tallest).toFloat().coerceIn(MIN_ZOOM, 1f)
    }

    private fun trackCurrent() {
        val atStart = originY >= margin - EDGE_TOLERANCE
        val atEnd = originY + contentHeight * zoom <= viewHeight - margin + EDGE_TOLERANCE
        current = when {
            atStart && atEnd -> current
            atStart -> 0
            atEnd -> pages.lastIndex
            else -> pageAt((centerY - originY) / zoom)
        }
    }

    private fun position(x: Double, y: Double) {
        fun clamp(origin: Double, surface: Float, content: Double): Double {
            val end = surface - margin - content
            return if (end >= margin) (surface - content) / 2 else origin.coerceIn(end, margin.toDouble())
        }
        originX = clamp(x, viewWidth, contentWidth * zoom)
        originY = clamp(y, viewHeight, contentHeight * zoom)
    }

    companion object {
        const val MAX_ZOOM = 4f
        private const val MIN_ZOOM = 0.25f
        private const val EDGE_TOLERANCE = 0.5
    }
}
