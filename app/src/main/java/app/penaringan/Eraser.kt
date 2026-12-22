package app.penaringan

import androidx.ink.strokes.StrokeInput
import kotlin.math.hypot

/**
 * The strokes the eraser touches as the pen tip moves from [from] to [to]. A stroke counts when its
 * centre line comes within [radius] plus half its brush width of that path, so thin and thick strokes
 * are reached at their visible edge. Points are in page coordinates.
 */
internal fun touchedMarks(from: InkPoint, to: InkPoint, radius: Float, marks: List<InkMark>): List<InkMark> {
    val left = minOf(from.x, to.x) - radius
    val right = maxOf(from.x, to.x) + radius
    val top = minOf(from.y, to.y) - radius
    val bottom = maxOf(from.y, to.y) + radius
    val input = StrokeInput()
    return marks.filter { mark ->
        val box = mark.stroke.shape.computeBoundingBox()
        if (box != null && (box.xMax + mark.offsetX < left || box.xMin + mark.offsetX > right ||
                box.yMax + mark.offsetY < top || box.yMin + mark.offsetY > bottom)
        ) {
            return@filter false
        }
        val reach = radius + mark.stroke.brush.size / 2
        val samples = mark.stroke.inputs
        var last: InkPoint? = null
        for (i in 0 until samples.size) {
            samples.populate(i, input)
            val point = InkPoint(input.x + mark.offsetX, input.y + mark.offsetY)
            // A single point is a dot, and a segment from it to itself is that point.
            if (segmentDistance(from, to, last ?: point, point) <= reach) return@filter true
            last = point
        }
        false
    }
}

/** The shortest distance between segment [a]–[b] and segment [c]–[d]. Zero when they cross. */
internal fun segmentDistance(a: InkPoint, b: InkPoint, c: InkPoint, d: InkPoint): Float {
    val u = turn(a, b, c)
    val v = turn(a, b, d)
    val w = turn(c, d, a)
    val z = turn(c, d, b)
    if (u * v < 0 && w * z < 0) return 0f
    return minOf(
        minOf(pointDistance(a, c, d), pointDistance(b, c, d)),
        minOf(pointDistance(c, a, b), pointDistance(d, a, b)),
    )
}

/** The distance from [p] to the nearest point of segment [a]–[b]. */
internal fun pointDistance(p: InkPoint, a: InkPoint, b: InkPoint): Float {
    val dx = b.x - a.x
    val dy = b.y - a.y
    val lengthSquared = dx * dx + dy * dy
    val t = if (lengthSquared == 0f) 0f else (((p.x - a.x) * dx + (p.y - a.y) * dy) / lengthSquared).coerceIn(0f, 1f)
    return hypot(p.x - (a.x + t * dx), p.y - (a.y + t * dy))
}

private fun turn(a: InkPoint, b: InkPoint, c: InkPoint) = (b.x - a.x) * (c.y - a.y) - (b.y - a.y) * (c.x - a.x)
