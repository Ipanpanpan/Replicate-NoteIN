package app.penaringan

import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.RectF
import androidx.ink.brush.Brush
import androidx.ink.brush.InputToolType
import androidx.ink.rendering.android.canvas.CanvasStrokeRenderer
import androidx.ink.strokes.MutableStrokeInputBatch
import androidx.ink.strokes.Stroke
import androidx.ink.strokes.StrokeInput

internal fun CanvasStrokeRenderer.drawMark(canvas: Canvas, mark: InkMark, pageToScreen: Matrix) {
    if (mark.offsetX == 0f && mark.offsetY == 0f) {
        draw(canvas, mark.stroke, pageToScreen)
        return
    }
    val save = canvas.save()
    canvas.translate(mark.offsetX, mark.offsetY)
    draw(canvas, mark.stroke, pageToScreen)
    canvas.restoreToCount(save)
}

/** A straight line stored as an ordinary stroke, so lasso, undo, and export treat it like handwriting. */
internal fun lineStroke(brush: Brush, from: InkPoint, to: InkPoint): Stroke = Stroke(
    brush,
    MutableStrokeInputBatch()
        .add(InputToolType.STYLUS, from.x, from.y, 0)
        .add(InputToolType.STYLUS, to.x, to.y, 100),
)

/**
 * The mark grown or shrunk by [factor] around a fixed corner, with its brush scaled to match. The
 * offset is folded into the new points, so the result is stored like any other stroke.
 */
internal fun InkMark.scaled(anchorX: Float, anchorY: Float, factor: Float): InkMark {
    val source = stroke.inputs
    val input = StrokeInput()
    val points = MutableStrokeInputBatch()
    for (i in 0 until source.size) {
        source.populate(i, input)
        points.add(
            input.toolType,
            anchorX + (input.x + offsetX - anchorX) * factor,
            anchorY + (input.y + offsetY - anchorY) * factor,
            input.elapsedTimeMillis,
            input.strokeUnitLengthCm,
            input.pressure,
            input.tiltRadians,
            input.orientationRadians,
        )
    }
    val brush = penBrush(stroke.brush.colorIntArgb, stroke.brush.size * factor, pressure)
    return copy(stroke = Stroke(brush, points), offsetX = 0f, offsetY = 0f)
}

internal fun inkBounds(marks: List<InkMark>): RectF {
    val result = RectF()
    var found = false
    for (mark in marks) {
        val box = mark.stroke.shape.computeBoundingBox() ?: continue
        val left = box.xMin + mark.offsetX
        val top = box.yMin + mark.offsetY
        val right = box.xMax + mark.offsetX
        val bottom = box.yMax + mark.offsetY
        if (found) result.union(left, top, right, bottom)
        else result.set(left, top, right, bottom)
        found = true
    }
    return result
}
