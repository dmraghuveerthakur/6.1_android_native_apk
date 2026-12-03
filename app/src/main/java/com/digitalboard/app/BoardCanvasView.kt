package com.digitalboard.app

import android.content.Context
import android.graphics.*
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import kotlin.math.*

class BoardCanvasView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    var activeTool: ToolType = ToolType.PEN
        set(value) {
            field = value
            isCropMode = false
            if (value != ToolType.SELECT) {
                selectedItem = null
                onSelectionChanged?.invoke(null)
            }
            if (value != ToolType.ERASER) {
                showEraserRing = false
            }
            invalidate()
        }

    var activePenStyle: StrokeStyle = StrokeStyle.NORMAL
    var activeHighlighterStyle: StrokeStyle = StrokeStyle.HL_CLASSIC
    var activeColor: Int = Color.parseColor("#E53935")
    var activeStrokeWidth: Float = 4f
    var zoomLocked: Boolean = false
    var isCropMode: Boolean = false
        set(value) {
            field = value && selectedItem?.isImage() == true
            invalidate()
        }

    var onItemsMutated: (() -> Unit)? = null
    var onSelectionChanged: ((DrawItem?) -> Unit)? = null
    var onZoomChanged: ((Float) -> Unit)? = null
    var onBoardSizeChanged: ((Int, Int) -> Unit)? = null
    var onBoardTouchDown: (() -> Unit)? = null

    private var pdfBitmap: Bitmap? = null
    private var pageBgColor: Int = Color.WHITE

    // Capped committed layer (max 1920px wide) to avoid 33MB 4K bitmaps & OOM hangs!
    private var committedBitmap: Bitmap? = null
    private var committedCanvas: Canvas? = null
    private var commitScale: Float = 1f
    private val boardDstRect = Rect()
    private val bmpFilterPaint = Paint(Paint.FILTER_BITMAP_FLAG)

    private var items: MutableList<DrawItem> = mutableListOf()
    private val undoStack: ArrayDeque<List<DrawItem>> = ArrayDeque()
    private val redoStack: ArrayDeque<List<DrawItem>> = ArrayDeque()

    var selectedItem: DrawItem? = null
        private set

    private var liveItem: DrawItem? = null
    private val livePath = Path()
    private var lastLiveX = 0f
    private var lastLiveY = 0f

    private var zoomScale = 1f
    private var panX = 0f
    private var panY = 0f
    private var isTwoFingerGesture = false
    private var lastMidX = 0f
    private var lastMidY = 0f

    private var isMultiTouchErase = false
    private var isErasing = false
    private var eraseChanged = false
    private var showEraserRing = false
    private var eraserScreenX = 0f
    private var eraserScreenY = 0f
    private var eraserScreenRadius = 24f

    // 0=none, 1=move, 2=resize, 3=rotate, 4=crop
    private var transformMode = 0
    private var activeHx = 0
    private var activeHy = 0
    private var dragStartX = 0f
    private var dragStartY = 0f
    private var origRect = RectF()
    private var origRotation = 0f
    private var rotateCenterX = 0f
    private var rotateCenterY = 0f
    private var rotateStartAngle = 0f
    private var origCropL = 0f; private var origCropT = 0f; private var origCropR = 1f; private var origCropB = 1f

    private val selectionPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#2563EB"); style = Paint.Style.STROKE; strokeWidth = 2.4f
        pathEffect = DashPathEffect(floatArrayOf(10f, 8f), 0f)
    }
    private val cropPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#EA580C"); style = Paint.Style.STROKE; strokeWidth = 3.2f
    }
    private val stemPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#2563EB"); style = Paint.Style.STROKE; strokeWidth = 2.4f
    }
    private val handleFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; style = Paint.Style.FILL }
    private val handleStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#2563EB"); style = Paint.Style.STROKE; strokeWidth = 2.8f }
    private val cropHandlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#EA580C"); style = Paint.Style.FILL }

    private val eraserRingFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(215, 255, 255, 255); style = Paint.Style.FILL }
    private val eraserRingStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#EF4444"); style = Paint.Style.STROKE; strokeWidth = 4f }
    private val eraserGlyphPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#DC2626"); style = Paint.Style.STROKE; strokeWidth = 3.2f; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }

    private val scaleDetector = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(detector: ScaleGestureDetector): Boolean {
            if (zoomLocked || isMultiTouchErase) return false
            val next = (zoomScale * detector.scaleFactor).coerceIn(0.5f, 5.0f)
            val f = next / zoomScale
            panX = detector.focusX - (detector.focusX - panX) * f
            panY = detector.focusY - (detector.focusY - panY) * f
            zoomScale = next; clampPan(); onZoomChanged?.invoke(zoomScale); invalidate()
            return true
        }
    })

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w > 0 && h > 0) {
            boardDstRect.set(0, 0, w, h)
            allocateCommittedBitmap(w, h)
            rebuildCommittedLayer()
            onBoardSizeChanged?.invoke(w, h)
        }
    }

    private fun allocateCommittedBitmap(w: Int, h: Int) {
        committedBitmap?.recycle()
        committedBitmap = null
        committedCanvas = null
        // Cap offscreen drawing layer at 1920x1080 max (~8MB instead of 33MB on 4K boards)
        val scale = min(1f, min(1920f / w.toFloat(), 1080f / h.toFloat()))
        val cw = max(1, (w * scale).roundToInt())
        val ch = max(1, (h * scale).roundToInt())
        commitScale = cw.toFloat() / w.toFloat()
        committedBitmap = try {
            Bitmap.createBitmap(cw, ch, Bitmap.Config.ARGB_8888)
        } catch (_: OutOfMemoryError) {
            ShapeRenderer.clearImageCache()
            val halfW = max(1, cw / 2); val halfH = max(1, ch / 2)
            commitScale = halfW.toFloat() / w.toFloat()
            Bitmap.createBitmap(halfW, halfH, Bitmap.Config.ARGB_8888)
        }
        committedCanvas = committedBitmap?.let { Canvas(it) }
    }

    fun setPageData(bitmap: Bitmap?, bgColor: Int, pageItems: MutableList<DrawItem>, resetZoom: Boolean = true) {
        val old = pdfBitmap
        pdfBitmap = bitmap
        if (old != null && old !== bitmap && !old.isRecycled) {
            postDelayed({ if (!old.isRecycled) old.recycle() }, 400L)
        }
        pageBgColor = bgColor; items = pageItems
        selectedItem = null; isCropMode = false; liveItem = null; livePath.reset()
        undoStack.clear(); redoStack.clear()
        if (resetZoom) { zoomScale = 1f; panX = 0f; panY = 0f }
        rebuildCommittedLayer(); onSelectionChanged?.invoke(null); invalidate()
    }

    fun insertImage(imagePath: String, imgW: Int, imgH: Int) {
        val maxW = width * 0.45f; val maxH = height * 0.55f
        val ratio = imgH.toFloat() / max(1, imgW).toFloat()
        var w = maxW.coerceAtLeast(180f)
        var h = w * ratio
        if (h > maxH) { h = maxH; w = h / max(0.1f, ratio) }
        val item = DrawItem(
            tool = ToolType.IMAGE, color = Color.TRANSPARENT, strokeWidth = 2f,
            x = (width - w) * 0.5f, y = (height - h) * 0.5f, w = w, h = h,
            imagePath = imagePath
        )
        pushSnapshot()
        items.add(item)
        activeTool = ToolType.SELECT
        selectedItem = item
        rebuildCommittedLayer()
        onSelectionChanged?.invoke(item)
        onItemsMutated?.invoke()
        invalidate()
    }

    fun flipSelectedImage(horizontal: Boolean) {
        val sel = selectedItem ?: return
        if (!sel.isImage()) return
        pushSnapshot()
        if (horizontal) sel.flipH = !sel.flipH else sel.flipV = !sel.flipV
        rebuildCommittedLayer(); onItemsMutated?.invoke(); invalidate()
    }

    fun resetSelectedImageCrop() {
        val sel = selectedItem ?: return
        if (!sel.isImage()) return
        pushSnapshot()
        sel.cropLeft = 0f; sel.cropTop = 0f; sel.cropRight = 1f; sel.cropBottom = 1f
        isCropMode = false
        rebuildCommittedLayer(); onItemsMutated?.invoke(); invalidate()
    }

    // Interactive Grid Table Expansion (+ Row Above/Below, + Col Left/Right)
    fun expandSelectedGrid(direction: String) {
        val sel = selectedItem ?: return
        if (!sel.isGrid()) return
        pushSnapshot()
        val b = sel.bounds()
        val cellH = max(18f, b.height() / max(1, sel.gridRows))
        val cellW = max(18f, b.width() / max(1, sel.gridCols))
        when (direction) {
            "row_above" -> if (sel.gridRows < 30) {
                sel.gridRows += 1
                val newTop = max(8f, b.top - cellH)
                val added = b.top - newTop
                sel.y = newTop
                sel.h = b.height() + added
            }
            "row_below" -> if (sel.gridRows < 30) {
                sel.gridRows += 1
                val newBot = min(height - 8f, b.bottom + cellH)
                sel.y = b.top
                sel.h = max(b.height(), newBot - b.top)
            }
            "col_left" -> if (sel.gridCols < 30) {
                sel.gridCols += 1
                val newLeft = max(8f, b.left - cellW)
                val added = b.left - newLeft
                sel.x = newLeft
                sel.w = b.width() + added
            }
            "col_right" -> if (sel.gridCols < 30) {
                sel.gridCols += 1
                val newRight = min(width - 8f, b.right + cellW)
                sel.x = b.left
                sel.w = max(b.width(), newRight - b.left)
            }
        }
        rebuildCommittedLayer()
        onItemsMutated?.invoke()
        invalidate()
    }

    fun fitToWindow() { zoomScale = 1f; panX = 0f; panY = 0f; onZoomChanged?.invoke(1f); invalidate() }

    fun setZoomPercent(percent: Float) {
        val next = (percent / 100f).coerceIn(0.5f, 5.0f)
        val cx = width * 0.5f; val cy = height * 0.5f; val ratio = next / zoomScale
        panX = cx - (cx - panX) * ratio; panY = cy - (cy - panY) * ratio
        zoomScale = next; clampPan(); onZoomChanged?.invoke(zoomScale); invalidate()
    }

    fun currentZoomPercent(): Int = (zoomScale * 100f).roundToInt()

    private fun pushSnapshot() {
        undoStack.addLast(items.map { it.deepCopy() })
        if (undoStack.size > 25) undoStack.removeFirst()
        redoStack.clear()
    }

    fun undo() {
        if (undoStack.isEmpty()) return
        redoStack.addLast(items.map { it.deepCopy() })
        items.clear(); items.addAll(undoStack.removeLast())
        selectedItem = null; isCropMode = false; rebuildCommittedLayer()
        onSelectionChanged?.invoke(null); onItemsMutated?.invoke(); invalidate()
    }

    fun redo() {
        if (redoStack.isEmpty()) return
        undoStack.addLast(items.map { it.deepCopy() })
        items.clear(); items.addAll(redoStack.removeLast())
        selectedItem = null; isCropMode = false; rebuildCommittedLayer()
        onSelectionChanged?.invoke(null); onItemsMutated?.invoke(); invalidate()
    }

    fun clearPage() {
        if (items.isEmpty()) return
        pushSnapshot(); items.clear(); selectedItem = null; isCropMode = false; rebuildCommittedLayer()
        onSelectionChanged?.invoke(null); onItemsMutated?.invoke(); invalidate()
    }

    fun deleteSelected() {
        val sel = selectedItem ?: return
        pushSnapshot(); items.remove(sel); selectedItem = null; isCropMode = false; rebuildCommittedLayer()
        onSelectionChanged?.invoke(null); onItemsMutated?.invoke(); invalidate()
    }

    fun updateSelectedColor(color: Int) {
        val sel = selectedItem ?: return
        pushSnapshot(); sel.color = color; rebuildCommittedLayer(); onItemsMutated?.invoke(); invalidate()
    }

    fun updateSelectedFill(enabled: Boolean, color: Int) {
        val sel = selectedItem ?: return
        if (!sel.isFillable()) return
        pushSnapshot(); sel.fillEnabled = enabled; sel.fillColor = color; rebuildCommittedLayer()
        onItemsMutated?.invoke(); invalidate()
    }

    fun updateSelectedStrokeWidth(sw: Float) {
        val sel = selectedItem ?: return
        sel.strokeWidth = sw; rebuildCommittedLayer(); invalidate()
    }

    private fun rebuildCommittedLayer() {
        val c = committedCanvas ?: return
        c.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
        c.save()
        c.scale(commitScale, commitScale)
        for (item in items) ShapeRenderer.draw(c, item)
        c.restore()
    }

    private fun toBoardPoint(screenX: Float, screenY: Float): PointF =
        PointF((screenX - panX) / zoomScale, (screenY - panY) / zoomScale)

    private fun rotatePoint(x: Float, y: Float, cx: Float, cy: Float, angleDeg: Float): PointF {
        val rad = Math.toRadians(angleDeg.toDouble())
        val cosA = cos(rad).toFloat(); val sinA = sin(rad).toFloat()
        val dx = x - cx; val dy = y - cy
        return PointF(cx + dx * cosA - dy * sinA, cy + dx * sinA + dy * cosA)
    }

    private data class HandleInfo(val hx: Int, val hy: Int, val x: Float, val y: Float)

    private fun getHandles(item: DrawItem): List<HandleInfo> {
        val b = item.bounds(); val cx = b.centerX(); val cy = b.centerY()
        val specs = listOf(
            Triple(-1, -1, PointF(b.left, b.top)), Triple(0, -1, PointF(cx, b.top)),
            Triple(1, -1, PointF(b.right, b.top)), Triple(1, 0, PointF(b.right, cy)),
            Triple(1, 1, PointF(b.right, b.bottom)), Triple(0, 1, PointF(cx, b.bottom)),
            Triple(-1, 1, PointF(b.left, b.bottom)), Triple(-1, 0, PointF(b.left, cy))
        )
        return specs.map { (hx, hy, pt) ->
            val rp = rotatePoint(pt.x, pt.y, cx, cy, item.rotation)
            HandleInfo(hx, hy, rp.x, rp.y)
        }
    }

    private fun getRotateHandle(item: DrawItem): PointF {
        val b = item.bounds()
        return rotatePoint(b.centerX(), b.top - 36f / zoomScale, b.centerX(), b.centerY(), item.rotation)
    }

    private fun clampPan() {
        val sw = width * zoomScale; val sh = height * zoomScale
        panX = if (sw <= width) (width - sw) * 0.5f else panX.coerceIn(width - sw, 0f)
        panY = if (sh <= height) (height - sh) * 0.5f else panY.coerceIn(height - sh, 0f)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        canvas.save()
        canvas.translate(panX, panY)
        canvas.scale(zoomScale, zoomScale)

        val bmp = pdfBitmap
        if (bmp != null && !bmp.isRecycled) canvas.drawBitmap(bmp, null, boardDstRect, bmpFilterPaint)
        else canvas.drawColor(pageBgColor)

        committedBitmap?.let {
            if (!it.isRecycled) canvas.drawBitmap(it, null, boardDstRect, bmpFilterPaint)
        }

        val live = liveItem
        if (live != null) {
            if (live.isStroke()) {
                ShapeRenderer.drawStyledPath(canvas, livePath, live.tool, live.strokeStyle, live.color, live.strokeWidth)
            } else {
                ShapeRenderer.draw(canvas, live)
            }
        }

        val sel = selectedItem
        if (sel != null) {
            val b = sel.bounds()
            val pad = 6f / zoomScale
            canvas.save()
            if (sel.rotation != 0f) canvas.rotate(sel.rotation, b.centerX(), b.centerY())
            selectionPaint.strokeWidth = 2.4f / zoomScale
            cropPaint.strokeWidth = 3.2f / zoomScale
            canvas.drawRect(b.left - pad, b.top - pad, b.right + pad, b.bottom + pad, if (isCropMode) cropPaint else selectionPaint)
            canvas.restore()

            val hs = 9f / zoomScale
            handleStrokePaint.strokeWidth = 2.6f / zoomScale
            if (isCropMode && sel.isImage()) {
                for (h in getHandles(sel)) {
                    if (h.hx == 0 || h.hy == 0) {
                        canvas.drawCircle(h.x, h.y, hs * 1.15f, cropHandlePaint)
                        canvas.drawCircle(h.x, h.y, hs * 1.15f, handleStrokePaint)
                    }
                }
            } else {
                val topCenter = rotatePoint(b.centerX(), b.top - pad, b.centerX(), b.centerY(), sel.rotation)
                val rotPt = getRotateHandle(sel)
                stemPaint.strokeWidth = 2.4f / zoomScale
                canvas.drawLine(topCenter.x, topCenter.y, rotPt.x, rotPt.y, stemPaint)
                canvas.drawCircle(rotPt.x, rotPt.y, 11f / zoomScale, handleFillPaint)
                canvas.drawCircle(rotPt.x, rotPt.y, 11f / zoomScale, handleStrokePaint)

                for (h in getHandles(sel)) {
                    canvas.drawRect(h.x - hs, h.y - hs, h.x + hs, h.y + hs, handleFillPaint)
                    canvas.drawRect(h.x - hs, h.y - hs, h.x + hs, h.y + hs, handleStrokePaint)
                }
            }
        }

        canvas.restore()

        if (showEraserRing) {
            canvas.drawCircle(eraserScreenX, eraserScreenY, eraserScreenRadius, eraserRingFill)
            canvas.drawCircle(eraserScreenX, eraserScreenY, eraserScreenRadius, eraserRingStroke)
            val s = (eraserScreenRadius * 0.38f).coerceIn(10f, 20f)
            canvas.save()
            canvas.translate(eraserScreenX, eraserScreenY)
            canvas.rotate(-35f)
            canvas.drawRoundRect(RectF(-s, -s * 0.58f, s, s * 0.58f), 4f, 4f, eraserGlyphPaint)
            canvas.drawLine(0f, -s * 0.58f, 0f, s * 0.58f, eraserGlyphPaint)
            canvas.restore()
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val action = event.actionMasked
        if (action == MotionEvent.ACTION_DOWN) onBoardTouchDown?.invoke()
        val ptrCount = event.pointerCount

        if (ptrCount >= 3) {
            if (!isMultiTouchErase) {
                isMultiTouchErase = true; isTwoFingerGesture = false; liveItem = null; livePath.reset()
                eraseChanged = false; pushSnapshot()
            }
            val (mx, my, rad) = computePalmCenterAndRadius(event)
            eraserScreenX = mx; eraserScreenY = my; eraserScreenRadius = rad; showEraserRing = true
            val bp = toBoardPoint(mx, my)
            val hit = eraseBatchPoints(listOf(bp), (rad / zoomScale) * 1.15f)
            if (hit) { eraseChanged = true; rebuildCommittedLayer() }
            invalidate()
            return true
        }

        if (isMultiTouchErase) {
            if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                isMultiTouchErase = false; showEraserRing = false
                if (eraseChanged) onItemsMutated?.invoke()
                invalidate()
            }
            return true
        }

        if (ptrCount == 2) {
            if (zoomLocked) return true
            if (!isTwoFingerGesture) {
                isTwoFingerGesture = true; liveItem = null; livePath.reset()
                lastMidX = (event.getX(0) + event.getX(1)) * 0.5f; lastMidY = (event.getY(0) + event.getY(1)) * 0.5f
            }
            scaleDetector.onTouchEvent(event)
            if (action == MotionEvent.ACTION_MOVE) {
                val midX = (event.getX(0) + event.getX(1)) * 0.5f; val midY = (event.getY(0) + event.getY(1)) * 0.5f
                panX += midX - lastMidX; panY += midY - lastMidY
                lastMidX = midX; lastMidY = midY; clampPan(); invalidate()
            }
            return true
        }

        if (isTwoFingerGesture) {
            if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) isTwoFingerGesture = false
            return true
        }

        val bp = toBoardPoint(event.x, event.y)

        when (activeTool) {
            ToolType.ERASER -> {
                eraserScreenX = event.x; eraserScreenY = event.y
                eraserScreenRadius = (activeStrokeWidth * 3.0f).coerceIn(22f, 68f)
                val boardRad = eraserScreenRadius / zoomScale
                when (action) {
                    MotionEvent.ACTION_DOWN -> {
                        showEraserRing = true; isErasing = true; eraseChanged = false; pushSnapshot()
                        if (eraseBatchPoints(listOf(bp), boardRad)) { eraseChanged = true; rebuildCommittedLayer() }
                        invalidate()
                    }
                    MotionEvent.ACTION_MOVE -> if (isErasing) {
                        val pts = ArrayList<PointF>(event.historySize + 1)
                        for (h in 0 until event.historySize) pts.add(toBoardPoint(event.getHistoricalX(h), event.getHistoricalY(h)))
                        pts.add(bp)
                        if (eraseBatchPoints(pts, boardRad)) { eraseChanged = true; rebuildCommittedLayer() }
                        invalidate()
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        isErasing = false; showEraserRing = false
                        if (eraseChanged) onItemsMutated?.invoke()
                        invalidate()
                    }
                }
                return true
            }

            ToolType.SELECT -> {
                handleSelectTouch(action, bp)
                return true
            }

            ToolType.PEN, ToolType.HIGHLIGHTER -> {
                when (action) {
                    MotionEvent.ACTION_DOWN -> {
                        val style = if (activeTool == ToolType.HIGHLIGHTER) activeHighlighterStyle else activePenStyle
                        val item = DrawItem(
                            tool = activeTool, color = activeColor, strokeWidth = activeStrokeWidth,
                            points = mutableListOf(bp), strokeStyle = style
                        )
                        liveItem = item; livePath.reset(); livePath.moveTo(bp.x, bp.y)
                        lastLiveX = bp.x; lastLiveY = bp.y; invalidate()
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val item = liveItem ?: return true
                        if (item.strokeStyle == StrokeStyle.HL_UNDERLINE) {
                            val start = item.points.first()
                            if (item.points.size == 1) item.points.add(PointF(bp.x, start.y))
                            else item.points[1] = PointF(bp.x, start.y)
                            livePath.reset()
                            livePath.moveTo(start.x, start.y)
                            livePath.lineTo(bp.x, start.y)
                        } else {
                            for (h in 0 until event.historySize) {
                                val hp = toBoardPoint(event.getHistoricalX(h), event.getHistoricalY(h))
                                if (hypot(hp.x - lastLiveX, hp.y - lastLiveY) >= 2.5f) {
                                    item.points.add(hp)
                                    livePath.quadTo(lastLiveX, lastLiveY, (lastLiveX + hp.x) * 0.5f, (lastLiveY + hp.y) * 0.5f)
                                    lastLiveX = hp.x; lastLiveY = hp.y
                                }
                            }
                            if (hypot(bp.x - lastLiveX, bp.y - lastLiveY) >= 2.5f) {
                                item.points.add(bp)
                                livePath.quadTo(lastLiveX, lastLiveY, (lastLiveX + bp.x) * 0.5f, (lastLiveY + bp.y) * 0.5f)
                                lastLiveX = bp.x; lastLiveY = bp.y
                            }
                        }
                        invalidate()
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        val item = liveItem ?: return true
                        if (item.points.size == 1) item.points.add(PointF(bp.x + 0.5f, bp.y + 0.5f))
                        item.invalidatePath()
                        pushSnapshot(); items.add(item)
                        committedCanvas?.let { c ->
                            c.save()
                            c.scale(commitScale, commitScale)
                            ShapeRenderer.draw(c, item)
                            c.restore()
                        }
                        liveItem = null; livePath.reset(); onItemsMutated?.invoke(); invalidate()
                    }
                }
                return true
            }

            else -> {
                when (action) {
                    MotionEvent.ACTION_DOWN -> {
                        liveItem = DrawItem(tool = activeTool, color = activeColor, strokeWidth = activeStrokeWidth, x = bp.x, y = bp.y, w = 1f, h = 1f)
                        invalidate()
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val item = liveItem ?: return true
                        item.w = bp.x - item.x; item.h = bp.y - item.y
                        if (item.tool == ToolType.CUBE || item.tool == ToolType.SPHERE) {
                            val side = max(abs(item.w), abs(item.h))
                            item.w = if (item.w < 0) -side else side
                            item.h = if (item.h < 0) -side else side
                        }
                        invalidate()
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        val item = liveItem ?: return true
                        if (abs(item.w) < 8f && abs(item.h) < 8f) {
                            item.w = if (item.isGrid()) 260f else 120f
                            item.h = if (item.isGrid()) 180f else 120f
                        }
                        pushSnapshot(); items.add(item)
                        committedCanvas?.let { c ->
                            c.save()
                            c.scale(commitScale, commitScale)
                            ShapeRenderer.draw(c, item)
                            c.restore()
                        }
                        liveItem = null
                        // Auto-select newly drawn Grid so Insert Row/Col bar appears immediately!
                        if (item.isGrid()) {
                            activeTool = ToolType.SELECT
                            selectedItem = item
                            onSelectionChanged?.invoke(item)
                        }
                        onItemsMutated?.invoke(); invalidate()
                    }
                }
                return true
            }
        }
    }

    private fun handleSelectTouch(action: Int, bp: PointF) {
        when (action) {
            MotionEvent.ACTION_DOWN -> {
                val sel = selectedItem
                if (sel != null) {
                    val tol = 28f / zoomScale
                    if (isCropMode && sel.isImage()) {
                        for (h in getHandles(sel)) {
                            if ((h.hx == 0 || h.hy == 0) && hypot(bp.x - h.x, bp.y - h.y) <= tol) {
                                pushSnapshot(); transformMode = 4; activeHx = h.hx; activeHy = h.hy
                                dragStartX = bp.x; dragStartY = bp.y; origRect = sel.bounds()
                                origCropL = sel.cropLeft; origCropT = sel.cropTop; origCropR = sel.cropRight; origCropB = sel.cropBottom
                                return
                            }
                        }
                    } else {
                        val rotPt = getRotateHandle(sel)
                        if (hypot(bp.x - rotPt.x, bp.y - rotPt.y) <= tol) {
                            pushSnapshot(); transformMode = 3
                            val b = sel.bounds(); rotateCenterX = b.centerX(); rotateCenterY = b.centerY()
                            origRotation = sel.rotation
                            rotateStartAngle = Math.toDegrees(atan2((bp.y - rotateCenterY).toDouble(), (bp.x - rotateCenterX).toDouble())).toFloat()
                            return
                        }
                        for (h in getHandles(sel)) {
                            if (hypot(bp.x - h.x, bp.y - h.y) <= tol) {
                                pushSnapshot(); transformMode = 2; activeHx = h.hx; activeHy = h.hy
                                dragStartX = bp.x; dragStartY = bp.y; origRect = sel.bounds(); return
                            }
                        }
                    }
                }

                val hit = findHitItem(bp.x, bp.y)
                if (hit !== selectedItem) isCropMode = false
                selectedItem = hit
                onSelectionChanged?.invoke(hit)
                if (hit != null) {
                    pushSnapshot(); transformMode = 1; dragStartX = bp.x; dragStartY = bp.y
                } else {
                    transformMode = 0
                }
                invalidate()
            }

            MotionEvent.ACTION_MOVE -> {
                val sel = selectedItem ?: return
                when (transformMode) {
                    1 -> {
                        val dx = bp.x - dragStartX; val dy = bp.y - dragStartY
                        dragStartX = bp.x; dragStartY = bp.y
                        if (sel.isStroke()) {
                            for (p in sel.points) { p.x += dx; p.y += dy }
                            sel.invalidatePath()
                        } else { sel.x += dx; sel.y += dy }
                        rebuildCommittedLayer(); invalidate()
                    }
                    2 -> {
                        val cx = origRect.centerX(); val cy = origRect.centerY()
                        val localPt = rotatePoint(bp.x, bp.y, cx, cy, -sel.rotation)
                        var l = origRect.left; var t = origRect.top; var r = origRect.right; var b = origRect.bottom
                        val minS = 24f
                        if (activeHx == -1) l = min(r - minS, localPt.x)
                        if (activeHx == 1) r = max(l + minS, localPt.x)
                        if (activeHy == -1) t = min(b - minS, localPt.y)
                        if (activeHy == 1) b = max(t + minS, localPt.y)
                        if (sel.isStroke() && origRect.width() > 2f && origRect.height() > 2f) {
                            val curB = sel.bounds()
                            val sx = (r - l) / max(2f, curB.width()); val sy = (b - t) / max(2f, curB.height())
                            for (p in sel.points) { p.x = l + (p.x - curB.left) * sx; p.y = t + (p.y - curB.top) * sy }
                            sel.invalidatePath()
                        } else {
                            sel.x = l; sel.y = t; sel.w = r - l; sel.h = b - t
                        }
                        rebuildCommittedLayer(); invalidate()
                    }
                    3 -> {
                        val curA = Math.toDegrees(atan2((bp.y - rotateCenterY).toDouble(), (bp.x - rotateCenterX).toDouble())).toFloat()
                        sel.rotation = origRotation + (curA - rotateStartAngle)
                        rebuildCommittedLayer(); invalidate()
                    }
                    4 -> {
                        val dxFrac = (bp.x - dragStartX) / max(20f, origRect.width())
                        val dyFrac = (bp.y - dragStartY) / max(20f, origRect.height())
                        if (activeHx == -1) {
                            val nl = (origCropL + dxFrac * (origCropR - origCropL)).coerceIn(0f, sel.cropRight - 0.1f)
                            val deltaPx = ((nl - origCropL) / max(0.05f, origCropR - origCropL)) * origRect.width()
                            sel.cropLeft = nl; sel.x = origRect.left + deltaPx; sel.w = max(24f, origRect.width() - deltaPx)
                        } else if (activeHx == 1) {
                            val nr = (origCropR + dxFrac * (origCropR - origCropL)).coerceIn(sel.cropLeft + 0.1f, 1f)
                            val deltaPx = ((origCropR - nr) / max(0.05f, origCropR - origCropL)) * origRect.width()
                            sel.cropRight = nr; sel.w = max(24f, origRect.width() - deltaPx)
                        } else if (activeHy == -1) {
                            val nt = (origCropT + dyFrac * (origCropB - origCropT)).coerceIn(0f, sel.cropBottom - 0.1f)
                            val deltaPx = ((nt - origCropT) / max(0.05f, origCropB - origCropT)) * origRect.height()
                            sel.cropTop = nt; sel.y = origRect.top + deltaPx; sel.h = max(24f, origRect.height() - deltaPx)
                        } else if (activeHy == 1) {
                            val nb = (origCropB + dyFrac * (origCropB - origCropT)).coerceIn(sel.cropTop + 0.1f, 1f)
                            val deltaPx = ((origCropB - nb) / max(0.05f, origCropB - origCropT)) * origRect.height()
                            sel.cropBottom = nb; sel.h = max(24f, origRect.height() - deltaPx)
                        }
                        rebuildCommittedLayer(); invalidate()
                    }
                }
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (transformMode != 0) onItemsMutated?.invoke()
                transformMode = 0
            }
        }
    }

    private fun computePalmCenterAndRadius(event: MotionEvent): Triple<Float, Float, Float> {
        var sumX = 0f; var sumY = 0f; val n = event.pointerCount
        for (i in 0 until n) { sumX += event.getX(i); sumY += event.getY(i) }
        val cx = sumX / n; val cy = sumY / n
        var maxD = 0f
        for (i in 0 until n) maxD = max(maxD, hypot(event.getX(i) - cx, event.getY(i) - cy))
        return Triple(cx, cy, (maxD * 0.85f).coerceIn(32f, 96f))
    }

    private fun eraseBatchPoints(erasePts: List<PointF>, radius: Float): Boolean {
        if (erasePts.isEmpty() || items.isEmpty()) return false
        var minEx = Float.MAX_VALUE; var minEy = Float.MAX_VALUE
        var maxEx = -Float.MAX_VALUE; var maxEy = -Float.MAX_VALUE
        for (ep in erasePts) {
            if (ep.x < minEx) minEx = ep.x; if (ep.y < minEy) minEy = ep.y
            if (ep.x > maxEx) maxEx = ep.x; if (ep.y > maxEy) maxEy = ep.y
        }
        val rSq = radius * radius
        var changed = false
        val newList = ArrayList<DrawItem>(items.size)

        for (item in items) {
            // Eraser NEVER erases Shapes or Images — only Pen & Highlighter strokes!
            if (!item.isStroke()) {
                newList.add(item)
                continue
            }
            val b = item.bounds()
            if (b.right + radius < minEx || b.left - radius > maxEx || b.bottom + radius < minEy || b.top - radius > maxEy) {
                newList.add(item)
                continue
            }
            var itemHit = false
            val segments = mutableListOf<MutableList<PointF>>()
            var curSeg = mutableListOf<PointF>()
            for (p in item.points) {
                var removed = false
                for (ep in erasePts) {
                    val dx = p.x - ep.x; val dy = p.y - ep.y
                    if (dx * dx + dy * dy <= rSq) { removed = true; break }
                }
                if (removed) {
                    itemHit = true
                    if (curSeg.size >= 2) segments.add(curSeg)
                    curSeg = mutableListOf()
                } else {
                    curSeg.add(p)
                }
            }
            if (!itemHit) {
                newList.add(item)
            } else {
                changed = true
                if (curSeg.size >= 2) segments.add(curSeg)
                for (seg in segments) {
                    newList.add(item.copy(id = java.util.UUID.randomUUID().toString(), points = seg).also { it.cachedPath = null })
                }
                if (selectedItem === item) { selectedItem = null; onSelectionChanged?.invoke(null) }
            }
        }
        if (changed) { items.clear(); items.addAll(newList) }
        return changed
    }

    private fun findHitItem(x: Float, y: Float): DrawItem? {
        val tol = 18f / zoomScale
        for (i in items.lastIndex downTo 0) {
            val it = items[i]
            val b = it.bounds()
            val lp = if (it.rotation != 0f) rotatePoint(x, y, b.centerX(), b.centerY(), -it.rotation) else PointF(x, y)
            if (lp.x >= b.left - tol && lp.x <= b.right + tol && lp.y >= b.top - tol && lp.y <= b.bottom + tol) return it
        }
        return null
    }
}
