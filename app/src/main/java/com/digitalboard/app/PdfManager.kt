package com.digitalboard.app

import android.content.Context
import android.graphics.*
import android.graphics.pdf.PdfDocument
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

data class LoadedDocumentInfo(val docId: String, val fileName: String, val pageCount: Int)

class PdfManager(private val context: Context) {

    private class OpenPdfDoc(
        val id: String,
        val file: File,
        val pfd: ParcelFileDescriptor,
        val pdfRenderer: PdfRenderer
    ) {
        val pageCount: Int get() = pdfRenderer.pageCount
        fun close() {
            try { pdfRenderer.close() } catch (_: Throwable) {}
            try { pfd.close() } catch (_: Throwable) {}
        }
    }

    private val docs = mutableMapOf<String, OpenPdfDoc>()
    private val mutex = Mutex()
    private val docsDir: File by lazy {
        File(context.filesDir, "autosave_session/docs").apply { mkdirs() }
    }

    suspend fun openDocument(uri: Uri): LoadedDocumentInfo = withContext(Dispatchers.IO) {
        mutex.withLock {
            val docId = "pdf_${UUID.randomUUID().toString().take(8)}"
            val stored = File(docsDir, "$docId.pdf")
            context.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(stored).use { output -> input.copyTo(output, 65536) }
            } ?: throw IllegalStateException("Could not open PDF stream")
            val openDoc = openStoredFileLocked(docId, stored)
            LoadedDocumentInfo(docId, stored.name, openDoc.pageCount)
        }
    }

    suspend fun restoreStoredDocument(docId: String, file: File): Int = withContext(Dispatchers.IO) {
        mutex.withLock {
            if (!file.exists()) return@withContext 0
            val existing = docs[docId]
            if (existing != null) return@withContext existing.pageCount
            try {
                openStoredFileLocked(docId, file).pageCount
            } catch (_: Throwable) {
                0
            }
        }
    }

    private fun openStoredFileLocked(docId: String, file: File): OpenPdfDoc {
        val pfd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
        val doc = OpenPdfDoc(docId, file, pfd, PdfRenderer(pfd))
        docs[docId] = doc
        return doc
    }

    fun getDocFile(docId: String): File? = docs[docId]?.file

    // IMPORTANT: Android PdfRenderer.Page.render() STRICTLY requires Bitmap.Config.ARGB_8888!
    // We cap pixels to ~1.6MP (1600x1000 = ~6.4MB) so 4K digital boards stay crisp & never OOM.
    suspend fun renderPageExact(docId: String, pageIndex: Int, targetW: Int, targetH: Int): Bitmap? = withContext(Dispatchers.IO) {
        mutex.withLock {
            try {
                val doc = docs[docId] ?: return@withContext null
                if (pageIndex < 0 || pageIndex >= doc.pageCount) return@withContext null
                val maxPixels = 1_650_000.0
                var bw = max(120, targetW)
                var bh = max(120, targetH)
                val scaleCap = min(min(1600f / bw, 1080f / bh), sqrt(maxPixels / (bw.toDouble() * bh.toDouble())).toFloat())
                if (scaleCap < 1f) {
                    bw = max(120, (bw * scaleCap).roundToInt())
                    bh = max(120, (bh * scaleCap).roundToInt())
                }
                val bmp = try {
                    Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888)
                } catch (_: OutOfMemoryError) {
                    ShapeRenderer.clearImageCache()
                    Bitmap.createBitmap(max(120, bw / 2), max(120, bh / 2), Bitmap.Config.ARGB_8888)
                }
                bmp.eraseColor(Color.WHITE)
                doc.pdfRenderer.openPage(pageIndex).use { page ->
                    val matrix = Matrix().apply {
                        setScale(bmp.width.toFloat() / max(1, page.width).toFloat(), bmp.height.toFloat() / max(1, page.height).toFloat())
                    }
                    page.render(bmp, null, matrix, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                }
                bmp
            } catch (_: Throwable) {
                null
            }
        }
    }

    suspend fun renderThumbnail(docId: String, pageIndex: Int, maxWidth: Int = 180): Bitmap? = withContext(Dispatchers.IO) {
        mutex.withLock {
            try {
                val doc = docs[docId] ?: return@withContext null
                if (pageIndex < 0 || pageIndex >= doc.pageCount) return@withContext null
                doc.pdfRenderer.openPage(pageIndex).use { page ->
                    val ratio = page.height.toFloat() / max(1, page.width).toFloat()
                    val w = max(80, maxWidth)
                    val h = max(54, (w * ratio).roundToInt().coerceIn(54, 180))
                    val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                    bmp.eraseColor(Color.WHITE)
                    page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    bmp
                }
            } catch (_: Throwable) {
                null
            }
        }
    }

    suspend fun exportAnnotatedPdf(
        outputUri: Uri,
        slots: List<PageSlot>,
        drawings: Map<Int, List<DrawItem>>,
        boardW: Int,
        boardH: Int,
        onProgress: (done: Int, total: Int, etaSec: Int) -> Unit
    ) = withContext(Dispatchers.IO) {
        val outDoc = PdfDocument()
        val exportW = 1600
        val exportH = max(720, (1600f * max(1, boardH) / max(1, boardW)).roundToInt().coerceIn(720, 1200))
        val scaleX = exportW.toFloat() / max(1, boardW).toFloat()
        val scaleY = exportH.toFloat() / max(1, boardH).toFloat()
        val startMs = System.currentTimeMillis()
        val dstRect = Rect(0, 0, exportW, exportH)
        val bmpPaint = Paint(Paint.FILTER_BITMAP_FLAG)

        try {
            slots.forEachIndexed { idx, slot ->
                yield()
                val pageInfo = PdfDocument.PageInfo.Builder(exportW, exportH, idx + 1).create()
                val page = outDoc.startPage(pageInfo)
                val canvas = page.canvas
                if (slot.docId != null && slot.sourcePageIndex != null) {
                    val bmp = renderPageExact(slot.docId, slot.sourcePageIndex, exportW, exportH)
                    if (bmp != null) {
                        canvas.drawBitmap(bmp, null, dstRect, bmpPaint)
                        bmp.recycle()
                    } else {
                        canvas.drawColor(Color.WHITE)
                    }
                } else {
                    canvas.drawColor(slot.bgColor)
                }
                val pageItems = drawings[idx] ?: emptyList()
                if (pageItems.isNotEmpty()) {
                    canvas.save()
                    canvas.scale(scaleX, scaleY)
                    for (item in pageItems) ShapeRenderer.draw(canvas, item)
                    canvas.restore()
                }
                outDoc.finishPage(page)

                val done = idx + 1
                val elapsedMs = max(1L, System.currentTimeMillis() - startMs)
                val msPerPage = elapsedMs.toDouble() / done
                val remSec = (((slots.size - done) * msPerPage) / 1000.0).roundToInt().coerceAtLeast(0)
                onProgress(done, slots.size, remSec)
            }
            context.contentResolver.openOutputStream(outputUri)?.use { out -> outDoc.writeTo(out) }
                ?: throw IllegalStateException("Could not write output PDF")
        } finally {
            outDoc.close()
        }
    }

    suspend fun clearAllDocuments(deleteFiles: Boolean = true) = withContext(Dispatchers.IO) {
        mutex.withLock {
            docs.values.forEach { it.close() }
            docs.clear()
            if (deleteFiles) {
                docsDir.listFiles()?.forEach { it.delete() }
            }
        }
    }

    fun close() {
        docs.values.forEach { it.close() }
        docs.clear()
    }
}
