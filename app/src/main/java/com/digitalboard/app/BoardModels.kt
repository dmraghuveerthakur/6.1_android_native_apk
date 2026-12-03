package com.digitalboard.app

import android.graphics.Color
import android.graphics.Path
import android.graphics.PointF
import android.graphics.RectF
import java.util.UUID
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

enum class ToolType {
    PEN, HIGHLIGHTER, ERASER, SELECT,
    LINE, ARROW, RECT, ROUND_RECT, ELLIPSE, TRIANGLE, DIAMOND, GRID,
    CUBE, CUBOID, CYLINDER, HOLLOW_CYLINDER, CONE, FRUSTUM, SPHERE, HEMISPHERE,
    IMAGE
}

enum class StrokeStyle {
    NORMAL, CALLIGRAPHY, DASHED, LASER, MARKER,
    HL_CLASSIC, HL_CHISEL, HL_UNDERLINE, HL_GLOW
}

data class PageSlot(
    val docId: String? = null,
    val sourcePageIndex: Int? = null,
    var bgColor: Int = Color.WHITE
)

data class DrawItem(
    val id: String = UUID.randomUUID().toString(),
    val tool: ToolType,
    var color: Int,
    var strokeWidth: Float,
    val points: MutableList<PointF> = mutableListOf(),
    var strokeStyle: StrokeStyle = StrokeStyle.NORMAL,
    var x: Float = 0f,
    var y: Float = 0f,
    var w: Float = 0f,
    var h: Float = 0f,
    var rotation: Float = 0f,
    var fillEnabled: Boolean = false,
    var fillColor: Int = Color.TRANSPARENT,
    var gridRows: Int = 4,
    var gridCols: Int = 4,
    var imagePath: String? = null,
    var flipH: Boolean = false,
    var flipV: Boolean = false,
    var cropLeft: Float = 0f,
    var cropTop: Float = 0f,
    var cropRight: Float = 1f,
    var cropBottom: Float = 1f
) {
    @Volatile
    @Transient
    var cachedPath: Path? = null

    fun isStroke(): Boolean = tool == ToolType.PEN || tool == ToolType.HIGHLIGHTER

    fun isImage(): Boolean = tool == ToolType.IMAGE

    fun isGrid(): Boolean = tool == ToolType.GRID

    fun isFillable(): Boolean = tool in setOf(
        ToolType.RECT, ToolType.ROUND_RECT, ToolType.ELLIPSE,
        ToolType.TRIANGLE, ToolType.DIAMOND, ToolType.GRID,
        ToolType.CUBE, ToolType.CUBOID, ToolType.CYLINDER, ToolType.HOLLOW_CYLINDER,
        ToolType.CONE, ToolType.FRUSTUM, ToolType.SPHERE, ToolType.HEMISPHERE
    )

    fun invalidatePath() {
        cachedPath = null
    }

    fun bounds(): RectF {
        if (isStroke() && points.isNotEmpty()) {
            var minX = Float.MAX_VALUE
            var minY = Float.MAX_VALUE
            var maxX = -Float.MAX_VALUE
            var maxY = -Float.MAX_VALUE
            for (p in points) {
                if (p.x < minX) minX = p.x
                if (p.y < minY) minY = p.y
                if (p.x > maxX) maxX = p.x
                if (p.y > maxY) maxY = p.y
            }
            return RectF(minX, minY, max(minX + 8f, maxX), max(minY + 8f, maxY))
        }
        val left = min(x, x + w)
        val top = min(y, y + h)
        return RectF(left, top, left + abs(w), top + abs(h))
    }

    fun deepCopy(): DrawItem = copy(
        points = points.map { PointF(it.x, it.y) }.toMutableList()
    ).also { it.cachedPath = null }
}
