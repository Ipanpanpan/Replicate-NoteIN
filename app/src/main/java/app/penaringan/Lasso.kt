package app.penaringan

import androidx.ink.strokes.StrokeInput
import kotlin.math.abs

internal data class InkPoint(val x: Float, val y: Float)

internal class Lasso(private val polygon: List<InkPoint>) {
    private val minX = polygon.minOf { it.x }
    private val maxX = polygon.maxOf { it.x }
    private val minY = polygon.minOf { it.y }
    private val maxY = polygon.maxOf { it.y }

    fun hitMarks(marks: List<InkMark>): List<InkMark> {
        val input = StrokeInput()
        return marks.filter { mark ->
            val bounds = mark.stroke.shape.computeBoundingBox()
            if (bounds != null && (bounds.xMax + mark.offsetX < minX || bounds.xMin + mark.offsetX > maxX ||
                    bounds.yMax + mark.offsetY < minY || bounds.yMin + mark.offsetY > maxY)
            ) {
                return@filter false
            }
            val samples = mark.stroke.inputs
            var last: InkPoint? = null
            for (i in 0 until samples.size) {
                samples.populate(i, input)
                val point = InkPoint(input.x + mark.offsetX, input.y + mark.offsetY)
                if (contains(point) || last?.let { crosses(it, point) } == true) return@filter true
                last = point
            }
            false
        }
    }

    fun contains(point: InkPoint): Boolean {
        if (point.x !in minX..maxX || point.y !in minY..maxY) return false
        var inside = false
        for (i in polygon.indices) {
            val a = polygon[i]
            val b = polygon[(i + 1) % polygon.size]
            if (onSegment(a, b, point)) return true
            if ((a.y > point.y) != (b.y > point.y) &&
                point.x < (b.x - a.x) * (point.y - a.y) / (b.y - a.y) + a.x
            ) inside = !inside
        }
        return inside
    }

    fun crosses(a: InkPoint, b: InkPoint): Boolean {
        if (maxOf(a.x, b.x) < minX || minOf(a.x, b.x) > maxX ||
            maxOf(a.y, b.y) < minY || minOf(a.y, b.y) > maxY
        ) return false
        return polygon.indices.any { i -> intersects(a, b, polygon[i], polygon[(i + 1) % polygon.size]) }
    }

    private fun intersects(a: InkPoint, b: InkPoint, c: InkPoint, d: InkPoint): Boolean {
        val u = turn(a, b, c)
        val v = turn(a, b, d)
        val w = turn(c, d, a)
        val z = turn(c, d, b)
        if (u * v < 0 && w * z < 0) return true
        return onSegment(a, b, c) || onSegment(a, b, d) || onSegment(c, d, a) || onSegment(c, d, b)
    }

    private fun turn(a: InkPoint, b: InkPoint, c: InkPoint) =
        (b.x - a.x) * (c.y - a.y) - (b.y - a.y) * (c.x - a.x)

    private fun onSegment(a: InkPoint, b: InkPoint, p: InkPoint) =
        abs(turn(a, b, p)) < 0.001f &&
            p.x >= minOf(a.x, b.x) && p.x <= maxOf(a.x, b.x) &&
            p.y >= minOf(a.y, b.y) && p.y <= maxOf(a.y, b.y)

    companion object {
        fun closed(points: List<InkPoint>): Lasso? {
            if (points.size < 3) return null
            val lasso = Lasso(points)
            if (lasso.maxX - lasso.minX < 4f || lasso.maxY - lasso.minY < 4f) return null
            val origin = points.first()
            val end = points.maxBy { (it.x - origin.x) * (it.x - origin.x) + (it.y - origin.y) * (it.y - origin.y) }
            if (points.none { abs(lasso.turn(origin, end, it)) >= 8f }) return null
            return lasso
        }
    }
}
