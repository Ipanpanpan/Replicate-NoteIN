package app.penaringan

import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.RectF
import androidx.ink.rendering.android.canvas.CanvasStrokeRenderer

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
