package com.digitalboard.app

import android.graphics.*
import android.util.LruCache
import kotlin.math.*

object ShapeRenderer {

    private class PaintSet {
        val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
        }
        val dashPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        val imgPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    }

    private val threadPaints = object : ThreadLocal<PaintSet>() {
        override fun initialValue(): PaintSet = PaintSet()
    }

    private fun paints(): PaintSet = threadPaints.get() ?: PaintSet()

    // Bounded LRU cache for inserted images (max 12 MB) so digital board stays hang-free!
    private val imageCache = object : LruCache<String, Bitmap>(12 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = max(1, value.byteCount / 1024)
    }

    fun clearImageCache() { imageCache.evictAll() }

    private fun getImageBitmap(path: String?): Bitmap? {
        if (path.isNullOrEmpty()) return null
        val cached = imageCache.get(path)
        if (cached != null && !cached.isRecycled) return cached
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, opts)
        var sample = 1
        while (opts.outWidth / sample > 1280 || opts.outHeight / sample > 1280) sample *= 2
        val decOpts = BitmapFactory.Options().apply { inSampleSize = sample }
        val bmp = BitmapFactory.decodeFile(path, decOpts) ?: return null
        imageCache.put(path, bmp)
        return bmp
    }

    private fun shadeColor(color: Int, factor: Float): Int {
        val r = (Color.red(color) * factor).roundToInt().coerceIn(0, 255)
        val g = (Color.green(color) * factor).roundToInt().coerceIn(0, 255)
        val b = (Color.blue(color) * factor).roundToInt().coerceIn(0, 255)
        return Color.argb(Color.alpha(color), r, g, b)
    }

    fun draw(canvas: Canvas, item: DrawItem) {
        val ps = paints()
        if (item.isStroke()) {
            drawStroke(canvas, item, ps)
            return
        }

        val b = item.bounds()
        canvas.save()
        if (item.rotation != 0f) {
            canvas.rotate(item.rotation, b.centerX(), b.centerY())
        }

        if (item.isImage()) {
            drawImageItem(canvas, item, b, ps)
            canvas.restore()
            return
        }

        ps.strokePaint.color = item.color
        ps.strokePaint.alpha = 255
        ps.strokePaint.strokeWidth = item.strokeWidth
        ps.strokePaint.strokeCap = Paint.Cap.ROUND
        ps.strokePaint.strokeJoin = Paint.Join.ROUND
        ps.strokePaint.pathEffect = null

        val left = min(item.x, item.x + item.w)
        val top = min(item.y, item.y + item.h)
        val w = max(2f, abs(item.w))
        val h = max(2f, abs(item.h))
        val rect = RectF(left, top, left + w, top + h)

        val hasFill = item.isFillable() && item.fillEnabled && item.fillColor != Color.TRANSPARENT

        if (hasFill && item.tool in setOf(ToolType.RECT, ToolType.ROUND_RECT, ToolType.ELLIPSE, ToolType.TRIANGLE, ToolType.DIAMOND, ToolType.GRID)) {
            ps.fillPaint.color = item.fillColor
            ps.fillPaint.alpha = 255
            when (item.tool) {
                ToolType.RECT, ToolType.GRID -> canvas.drawRect(rect, ps.fillPaint)
                ToolType.ROUND_RECT -> {
                    val rr = min(18f, min(w, h) / 5f)
                    canvas.drawRoundRect(rect, rr, rr, ps.fillPaint)
                }
                ToolType.ELLIPSE -> canvas.drawOval(rect, ps.fillPaint)
                ToolType.TRIANGLE -> canvas.drawPath(trianglePath(rect), ps.fillPaint)
                ToolType.DIAMOND -> canvas.drawPath(diamondPath(rect), ps.fillPaint)
                else -> {}
            }
        }

        when (item.tool) {
            ToolType.LINE -> canvas.drawLine(item.x, item.y, item.x + item.w, item.y + item.h, ps.strokePaint)
            ToolType.ARROW -> drawArrow(canvas, item.x, item.y, item.x + item.w, item.y + item.h, item.color, item.strokeWidth, ps)
            ToolType.RECT -> canvas.drawRect(rect, ps.strokePaint)
            ToolType.ROUND_RECT -> {
                val rr = min(18f, min(w, h) / 5f)
                canvas.drawRoundRect(rect, rr, rr, ps.strokePaint)
            }
            ToolType.ELLIPSE -> canvas.drawOval(rect, ps.strokePaint)
            ToolType.TRIANGLE -> canvas.drawPath(trianglePath(rect), ps.strokePaint)
            ToolType.DIAMOND -> canvas.drawPath(diamondPath(rect), ps.strokePaint)
            ToolType.GRID -> {
                canvas.drawRect(rect, ps.strokePaint)
                val rows = item.gridRows.coerceIn(1, 30)
                val cols = item.gridCols.coerceIn(1, 30)
                for (i in 1 until cols) { val xx = rect.left + w * i / cols; canvas.drawLine(xx, rect.top, xx, rect.bottom, ps.strokePaint) }
                for (i in 1 until rows) { val yy = rect.top + h * i / rows; canvas.drawLine(rect.left, yy, rect.right, yy, ps.strokePaint) }
            }
            ToolType.CUBE, ToolType.CUBOID -> drawBox3D(canvas, rect, item.color, item.strokeWidth, if (hasFill) item.fillColor else null, ps)
            ToolType.CYLINDER -> drawCylinder(canvas, rect, item.color, item.strokeWidth, false, if (hasFill) item.fillColor else null, ps)
            ToolType.HOLLOW_CYLINDER -> drawCylinder(canvas, rect, item.color, item.strokeWidth, true, if (hasFill) item.fillColor else null, ps)
            ToolType.CONE -> drawCone(canvas, rect, item.color, item.strokeWidth, if (hasFill) item.fillColor else null, ps)
            ToolType.FRUSTUM -> drawFrustum(canvas, rect, item.color, item.strokeWidth, if (hasFill) item.fillColor else null, ps)
            ToolType.SPHERE -> drawSphere(canvas, rect, item.color, item.strokeWidth, if (hasFill) item.fillColor else null, ps)
            ToolType.HEMISPHERE -> drawHemisphere(canvas, rect, item.color, item.strokeWidth, if (hasFill) item.fillColor else null, ps)
            else -> {}
        }
        canvas.restore()
    }

    private fun drawImageItem(canvas: Canvas, item: DrawItem, dst: RectF, ps: PaintSet) {
        val bmp = getImageBitmap(item.imagePath) ?: return
        val sl = (item.cropLeft.coerceIn(0f, 0.95f) * bmp.width).roundToInt()
        val st = (item.cropTop.coerceIn(0f, 0.95f) * bmp.height).roundToInt()
        val sr = (item.cropRight.coerceIn(item.cropLeft + 0.05f, 1f) * bmp.width).roundToInt().coerceAtLeast(sl + 1)
        val sb = (item.cropBottom.coerceIn(item.cropTop + 0.05f, 1f) * bmp.height).roundToInt().coerceAtLeast(st + 1)
        val src = Rect(sl, st, sr, sb)

        canvas.save()
        if (item.flipH || item.flipV) {
            canvas.scale(if (item.flipH) -1f else 1f, if (item.flipV) -1f else 1f, dst.centerX(), dst.centerY())
        }
        canvas.drawBitmap(bmp, src, dst, ps.imgPaint)
        canvas.restore()
    }

    private fun getOrBuildPath(item: DrawItem): Path {
        item.cachedPath?.let { return it }
        val pts = item.points
        val path = Path()
        if (pts.isNotEmpty()) {
            path.moveTo(pts[0].x, pts[0].y)
            if (pts.size == 1) path.lineTo(pts[0].x + 0.5f, pts[0].y + 0.5f)
            else if (pts.size == 2) path.lineTo(pts[1].x, pts[1].y)
            else if (item.strokeStyle == StrokeStyle.HL_UNDERLINE) {
                val last = pts.last()
                path.lineTo(last.x, pts[0].y)
            } else {
                for (i in 1 until pts.size - 1) {
                    path.quadTo(pts[i].x, pts[i].y, (pts[i].x + pts[i + 1].x) * 0.5f, (pts[i].y + pts[i + 1].y) * 0.5f)
                }
                val last = pts.last()
                path.lineTo(last.x, last.y)
            }
        }
        item.cachedPath = path
        return path
    }

    private fun drawStroke(canvas: Canvas, item: DrawItem, ps: PaintSet) {
        if (item.points.isEmpty()) return
        val path = getOrBuildPath(item)
        drawStyledPathInternal(canvas, path, item.tool, item.strokeStyle, item.color, item.strokeWidth, ps)
    }

    fun drawStyledPath(canvas: Canvas, path: Path, tool: ToolType, style: StrokeStyle, color: Int, sw: Float) {
        drawStyledPathInternal(canvas, path, tool, style, color, sw, paints())
    }

    private fun drawStyledPathInternal(canvas: Canvas, path: Path, tool: ToolType, style: StrokeStyle, color: Int, sw: Float, ps: PaintSet) {
        ps.strokePaint.color = color
        ps.strokePaint.pathEffect = null
        ps.strokePaint.strokeCap = Paint.Cap.ROUND
        ps.strokePaint.strokeJoin = Paint.Join.ROUND

        if (tool == ToolType.HIGHLIGHTER) {
            when (style) {
                StrokeStyle.HL_CHISEL -> {
                    ps.strokePaint.alpha = 84
                    ps.strokePaint.strokeWidth = sw * 3.8f
                    ps.strokePaint.strokeCap = Paint.Cap.SQUARE
                    ps.strokePaint.strokeJoin = Paint.Join.BEVEL
                    canvas.drawPath(path, ps.strokePaint)
                }
                StrokeStyle.HL_UNDERLINE -> {
                    ps.strokePaint.alpha = 105
                    ps.strokePaint.strokeWidth = max(6f, sw * 2.2f)
                    ps.strokePaint.strokeCap = Paint.Cap.BUTT
                    canvas.drawPath(path, ps.strokePaint)
                }
                StrokeStyle.HL_GLOW -> {
                    ps.glowPaint.color = color
                    ps.glowPaint.alpha = 38
                    ps.glowPaint.strokeWidth = sw * 6.0f
                    canvas.drawPath(path, ps.glowPaint)
                    ps.strokePaint.alpha = 72
                    ps.strokePaint.strokeWidth = sw * 3.2f
                    canvas.drawPath(path, ps.strokePaint)
                }
                else -> {
                    ps.strokePaint.alpha = 76
                    ps.strokePaint.strokeWidth = sw * 3.5f
                    canvas.drawPath(path, ps.strokePaint)
                }
            }
            return
        }

        when (style) {
            StrokeStyle.CALLIGRAPHY -> {
                ps.strokePaint.alpha = 255
                ps.strokePaint.strokeWidth = sw * 1.5f
                ps.strokePaint.strokeCap = Paint.Cap.SQUARE
                ps.strokePaint.strokeJoin = Paint.Join.BEVEL
                canvas.drawPath(path, ps.strokePaint)
            }
            StrokeStyle.DASHED -> {
                ps.strokePaint.alpha = 255
                ps.strokePaint.strokeWidth = sw
                ps.strokePaint.pathEffect = DashPathEffect(floatArrayOf(max(12f, sw * 3f), max(9f, sw * 2.2f)), 0f)
                canvas.drawPath(path, ps.strokePaint)
            }
            StrokeStyle.LASER -> {
                ps.glowPaint.color = color
                ps.glowPaint.alpha = 65
                ps.glowPaint.strokeWidth = sw * 3.2f
                canvas.drawPath(path, ps.glowPaint)
                ps.glowPaint.alpha = 135
                ps.glowPaint.strokeWidth = sw * 1.9f
                canvas.drawPath(path, ps.glowPaint)
                ps.strokePaint.color = Color.WHITE
                ps.strokePaint.alpha = 245
                ps.strokePaint.strokeWidth = max(2f, sw * 0.72f)
                canvas.drawPath(path, ps.strokePaint)
            }
            StrokeStyle.MARKER -> {
                ps.strokePaint.alpha = 235
                ps.strokePaint.strokeWidth = sw * 1.95f
                ps.strokePaint.strokeCap = Paint.Cap.SQUARE
                canvas.drawPath(path, ps.strokePaint)
            }
            else -> {
                ps.strokePaint.alpha = 255
                ps.strokePaint.strokeWidth = sw
                canvas.drawPath(path, ps.strokePaint)
            }
        }
    }

    private fun trianglePath(r: RectF): Path = Path().apply { moveTo(r.centerX(), r.top); lineTo(r.right, r.bottom); lineTo(r.left, r.bottom); close() }
    private fun diamondPath(r: RectF): Path = Path().apply { moveTo(r.centerX(), r.top); lineTo(r.right, r.centerY()); lineTo(r.centerX(), r.bottom); lineTo(r.left, r.centerY()); close() }

    private fun drawArrow(canvas: Canvas, sx: Float, sy: Float, ex: Float, ey: Float, color: Int, sw: Float, ps: PaintSet) {
        val dx = ex - sx; val dy = ey - sy; val len = hypot(dx, dy)
        if (len < 1f) return
        val ux = dx / len; val uy = dy / len
        val headLen = min(len * 0.42f, max(12f, sw * 4.2f))
        val headW = min(headLen * 0.72f, max(8f, sw * 2.8f))
        val bx = ex - ux * headLen; val by = ey - uy * headLen
        canvas.drawLine(sx, sy, bx, by, ps.strokePaint)
        val px = -uy; val py = ux
        val head = Path().apply {
            moveTo(ex, ey)
            lineTo(bx + px * headW * 0.5f, by + py * headW * 0.5f)
            lineTo(bx - px * headW * 0.5f, by - py * headW * 0.5f)
            close()
        }
        ps.fillPaint.color = color; ps.fillPaint.alpha = 255
        canvas.drawPath(head, ps.fillPaint)
    }

    private fun prepareDash(color: Int, sw: Float, ps: PaintSet) {
        ps.dashPaint.color = color; ps.dashPaint.alpha = 230; ps.dashPaint.strokeWidth = sw
        ps.dashPaint.pathEffect = DashPathEffect(floatArrayOf(max(8f, sw * 2f), max(6f, sw * 1.5f)), 0f)
    }

    private fun drawBox3D(canvas: Canvas, r: RectF, color: Int, sw: Float, fillCol: Int?, ps: PaintSet) {
        val d = max(8f, min(r.width(), r.height()) * 0.24f)
        val fw = max(2f, r.width() - d); val fh = max(2f, r.height() - d)
        val x = r.left; val y = r.top
        if (fillCol != null) {
            ps.fillPaint.color = fillCol; ps.fillPaint.alpha = 210
            canvas.drawRect(x, y + d, x + fw, y + d + fh, ps.fillPaint)
            val topFace = Path().apply { moveTo(x, y + d); lineTo(x + d, y); lineTo(r.right, y); lineTo(x + fw, y + d); close() }
            ps.fillPaint.color = shadeColor(fillCol, 1.12f); ps.fillPaint.alpha = 210
            canvas.drawPath(topFace, ps.fillPaint)
            val sideFace = Path().apply { moveTo(x + fw, y + d); lineTo(r.right, y); lineTo(r.right, y + fh); lineTo(x + fw, r.bottom); close() }
            ps.fillPaint.color = shadeColor(fillCol, 0.86f); ps.fillPaint.alpha = 210
            canvas.drawPath(sideFace, ps.fillPaint)
        }
        canvas.drawRect(x, y + d, x + fw, y + d + fh, ps.strokePaint)
        canvas.drawLine(x, y + d, x + d, y, ps.strokePaint)
        canvas.drawLine(x + fw, y + d, r.right, y, ps.strokePaint)
        canvas.drawLine(x + fw, r.bottom, r.right, y + fh, ps.strokePaint)
        canvas.drawLine(x + d, y, r.right, y, ps.strokePaint)
        canvas.drawLine(r.right, y, r.right, y + fh, ps.strokePaint)
        prepareDash(color, sw, ps)
        canvas.drawLine(x + d, y, x + d, y + fh, ps.dashPaint)
        canvas.drawLine(x + d, y + fh, r.right, y + fh, ps.dashPaint)
        canvas.drawLine(x, r.bottom, x + d, y + fh, ps.dashPaint)
    }

    private fun drawCylinder(canvas: Canvas, r: RectF, color: Int, sw: Float, hollow: Boolean, fillCol: Int?, ps: PaintSet) {
        val rx = r.width() / 2f; val ry = min(r.height() * 0.16f, rx * 0.45f)
        val topOval = RectF(r.left, r.top, r.right, r.top + ry * 2f)
        val botOval = RectF(r.left, r.bottom - ry * 2f, r.right, r.bottom)
        if (fillCol != null) {
            val body = Path().apply {
                moveTo(r.left, r.top + ry)
                lineTo(r.left, r.bottom - ry)
                arcTo(botOval, 180f, -180f, false)
                lineTo(r.right, r.top + ry)
                close()
            }
            ps.fillPaint.color = fillCol; ps.fillPaint.alpha = 200
            canvas.drawPath(body, ps.fillPaint)
            ps.fillPaint.color = shadeColor(fillCol, 1.12f); ps.fillPaint.alpha = 215
            canvas.drawOval(topOval, ps.fillPaint)
        }
        canvas.drawOval(topOval, ps.strokePaint)
        canvas.drawLine(r.left, r.top + ry, r.left, r.bottom - ry, ps.strokePaint)
        canvas.drawLine(r.right, r.top + ry, r.right, r.bottom - ry, ps.strokePaint)
        canvas.drawArc(botOval, 0f, 180f, false, ps.strokePaint)
        prepareDash(color, sw, ps)
        canvas.drawArc(botOval, 180f, 180f, false, ps.dashPaint)
        if (hollow) {
            val irx = rx * 0.52f; val iry = ry * 0.52f
            val inTop = RectF(r.centerX() - irx, r.top + ry - iry, r.centerX() + irx, r.top + ry + iry)
            val inBot = RectF(r.centerX() - irx, r.bottom - ry - iry, r.centerX() + irx, r.bottom - ry + iry)
            canvas.drawOval(inTop, ps.strokePaint)
            canvas.drawLine(inTop.left, r.top + ry, inBot.left, r.bottom - ry, ps.dashPaint)
            canvas.drawLine(inTop.right, r.top + ry, inBot.right, r.bottom - ry, ps.dashPaint)
            canvas.drawOval(inBot, ps.dashPaint)
        }
    }

    private fun drawCone(canvas: Canvas, r: RectF, color: Int, sw: Float, fillCol: Int?, ps: PaintSet) {
        val ry = min(r.height() * 0.18f, r.width() * 0.22f)
        val botOval = RectF(r.left, r.bottom - ry * 2f, r.right, r.bottom)
        if (fillCol != null) {
            val body = Path().apply {
                moveTo(r.centerX(), r.top)
                lineTo(r.left, r.bottom - ry)
                arcTo(botOval, 180f, -180f, false)
                close()
            }
            ps.fillPaint.color = fillCol; ps.fillPaint.alpha = 205
            canvas.drawPath(body, ps.fillPaint)
        }
        canvas.drawLine(r.centerX(), r.top, r.left, r.bottom - ry, ps.strokePaint)
        canvas.drawLine(r.centerX(), r.top, r.right, r.bottom - ry, ps.strokePaint)
        canvas.drawArc(botOval, 0f, 180f, false, ps.strokePaint)
        prepareDash(color, sw, ps)
        canvas.drawArc(botOval, 180f, 180f, false, ps.dashPaint)
    }

    private fun drawFrustum(canvas: Canvas, r: RectF, color: Int, sw: Float, fillCol: Int?, ps: PaintSet) {
        val topRx = r.width() * 0.28f; val topRy = min(r.height() * 0.12f, topRx * 0.45f)
        val botRy = min(r.height() * 0.16f, r.width() * 0.22f)
        val topOval = RectF(r.centerX() - topRx, r.top, r.centerX() + topRx, r.top + topRy * 2f)
        val botOval = RectF(r.left, r.bottom - botRy * 2f, r.right, r.bottom)
        if (fillCol != null) {
            val body = Path().apply {
                moveTo(topOval.left, r.top + topRy)
                lineTo(r.left, r.bottom - botRy)
                arcTo(botOval, 180f, -180f, false)
                lineTo(topOval.right, r.top + topRy)
                close()
            }
            ps.fillPaint.color = fillCol; ps.fillPaint.alpha = 200
            canvas.drawPath(body, ps.fillPaint)
            ps.fillPaint.color = shadeColor(fillCol, 1.12f); ps.fillPaint.alpha = 215
            canvas.drawOval(topOval, ps.fillPaint)
        }
        canvas.drawOval(topOval, ps.strokePaint)
        canvas.drawLine(topOval.left, r.top + topRy, r.left, r.bottom - botRy, ps.strokePaint)
        canvas.drawLine(topOval.right, r.top + topRy, r.right, r.bottom - botRy, ps.strokePaint)
        canvas.drawArc(botOval, 0f, 180f, false, ps.strokePaint)
        prepareDash(color, sw, ps)
        canvas.drawArc(botOval, 180f, 180f, false, ps.dashPaint)
    }

    private fun drawSphere(canvas: Canvas, r: RectF, color: Int, sw: Float, fillCol: Int?, ps: PaintSet) {
        val rad = min(r.width(), r.height()) / 2f; val cx = r.centerX(); val cy = r.centerY()
        if (fillCol != null) {
            ps.fillPaint.color = fillCol; ps.fillPaint.alpha = 205
            canvas.drawCircle(cx, cy, rad, ps.fillPaint)
        }
        canvas.drawCircle(cx, cy, rad, ps.strokePaint)
        val eq = RectF(cx - rad, cy - rad * 0.28f, cx + rad, cy + rad * 0.28f)
        canvas.drawArc(eq, 0f, 180f, false, ps.strokePaint)
        prepareDash(color, sw, ps)
        canvas.drawArc(eq, 180f, 180f, false, ps.dashPaint)
    }

    private fun drawHemisphere(canvas: Canvas, r: RectF, color: Int, sw: Float, fillCol: Int?, ps: PaintSet) {
        val rx = r.width() / 2f; val topRy = min(r.height() * 0.24f, rx * 0.32f)
        val cy = r.top + topRy; val domeH = max(4f, r.bottom - cy)
        val topOval = RectF(r.left, r.top, r.right, r.top + topRy * 2f)
        val domeRect = RectF(r.left, cy - domeH, r.right, cy + domeH)
        if (fillCol != null) {
            val domePath = Path().apply { arcTo(domeRect, 0f, 180f, true); close() }
            ps.fillPaint.color = fillCol; ps.fillPaint.alpha = 205
            canvas.drawPath(domePath, ps.fillPaint)
            ps.fillPaint.color = shadeColor(fillCol, 1.12f); ps.fillPaint.alpha = 215
            canvas.drawOval(topOval, ps.fillPaint)
        }
        canvas.drawOval(topOval, ps.strokePaint)
        canvas.drawArc(domeRect, 0f, 180f, false, ps.strokePaint)
    }
}
