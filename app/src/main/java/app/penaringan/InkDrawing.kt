package app.penaringan

import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.RectF
import androidx.ink.brush.Brush
import androidx.ink.brush.InputToolType
import androidx.ink.rendering.android.canvas.CanvasStrokeRenderer
import androidx.ink.strokes.MutableStrokeInputBatch
import androidx.ink.strokes.Stroke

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
