package app.penaringan

import kotlin.math.min

/** View pixels over a fixed document coordinate space. */
internal class PageViewport {
    private var viewWidth = 0f
    private var viewHeight = 0f
    private var page = PageSize()
    private var fit = 1f
    var zoom = 1f
        private set
    var left = 0f
        private set
    var top = 0f
        private set
    val scale get() = fit * zoom
    val centerX get() = viewWidth / 2
    val centerY get() = viewHeight / 2

    fun layout(width: Int, height: Int, size: PageSize, margin: Float) {
        val x = (centerX - left) / scale
        val y = (centerY - top) / scale
        val changedPage = page != size
        page = size
        viewWidth = width.toFloat()
        viewHeight = height.toFloat()
        fit = min((width - margin * 2).coerceAtLeast(1f) / page.width,
            (height - margin * 2).coerceAtLeast(1f) / page.height)
        if (changedPage || zoom == 1f) reset()
        else position(centerX - x * scale, centerY - y * scale)
    }

    fun reset() {
        zoom = 1f
        position(centerX - page.width * scale / 2, centerY - page.height * scale / 2)
    }

    fun change(multiplier: Float, oldX: Float, oldY: Float, newX: Float = oldX, newY: Float = oldY) {
        val x = (oldX - left) / scale
        val y = (oldY - top) / scale
        zoom = (zoom * multiplier).coerceIn(1f, 4f)
        if (zoom == 1f) reset()
        else position(newX - x * scale, newY - y * scale)
    }

    fun panBy(dx: Float, dy: Float): Boolean {
        if (zoom == 1f) return false
        val beforeX = left
        val beforeY = top
        position(beforeX + dx, beforeY + dy)
        return left != beforeX || top != beforeY
    }

    private fun position(x: Float, y: Float) {
        fun clamp(origin: Float, surface: Float, content: Float) =
            if (content <= surface) (surface - content) / 2 else origin.coerceIn(surface - content, 0f)
        left = clamp(x, viewWidth, page.width * scale)
        top = clamp(y, viewHeight, page.height * scale)
    }
}
