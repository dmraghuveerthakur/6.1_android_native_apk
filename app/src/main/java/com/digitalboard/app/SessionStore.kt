package com.digitalboard.app

import android.content.Context
import android.graphics.PointF
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

data class RestoredSession(
    val docs: Map<String, File>,
    val slots: List<PageSlot>,
    val drawings: MutableMap<Int, MutableList<DrawItem>>,
    val currentPageIndex: Int
)

class SessionStore(private val context: Context) {

    private val sessionDir: File by lazy {
        File(context.filesDir, "autosave_session").apply { mkdirs() }
    }
    private val sessionFile: File get() = File(sessionDir, "session.json")
    private val tempFile: File get() = File(sessionDir, "session.json.tmp")

    suspend fun save(
        pdfManager: PdfManager,
        slots: List<PageSlot>,
        drawings: Map<Int, List<DrawItem>>,
        currentPageIndex: Int
    ) = withContext(Dispatchers.IO) {
        try {
            if (slots.isEmpty()) return@withContext
            val root = JSONObject()
            root.put("currentPageIndex", currentPageIndex)

            val docsObj = JSONObject()
            val usedDocIds = slots.mapNotNull { it.docId }.toSet()
            for (docId in usedDocIds) {
                val f = pdfManager.getDocFile(docId) ?: continue
                docsObj.put(docId, f.absolutePath)
            }
            root.put("docs", docsObj)

            val slotsArr = JSONArray()
            for (s in slots) {
                slotsArr.put(JSONObject().apply {
                    put("docId", s.docId ?: JSONObject.NULL)
                    put("sourcePageIndex", s.sourcePageIndex ?: JSONObject.NULL)
                    put("bgColor", s.bgColor)
                })
            }
            root.put("slots", slotsArr)

            val drawObj = JSONObject()
            for ((pageIdx, items) in drawings) {
                if (items.isEmpty()) continue
                val arr = JSONArray()
                for (it in items) {
                    val jo = JSONObject().apply {
                        put("id", it.id)
                        put("tool", it.tool.name)
                        put("style", it.strokeStyle.name)
                        put("color", it.color)
                        put("sw", it.strokeWidth.toDouble())
                        put("x", it.x.toDouble()); put("y", it.y.toDouble())
                        put("w", it.w.toDouble()); put("h", it.h.toDouble())
                        put("rot", it.rotation.toDouble())
                        put("fillEn", it.fillEnabled); put("fillCol", it.fillColor)
                        put("gr", it.gridRows); put("gc", it.gridCols)
                        put("img", it.imagePath ?: JSONObject.NULL)
                        put("fh", it.flipH); put("fv", it.flipV)
                        put("cl", it.cropLeft.toDouble()); put("ct", it.cropTop.toDouble())
                        put("cr", it.cropRight.toDouble()); put("cb", it.cropBottom.toDouble())
                    }
                    if (it.points.isNotEmpty()) {
                        val pts = JSONArray()
                        for (p in it.points) {
                            pts.put(p.x.toDouble()); pts.put(p.y.toDouble())
                        }
                        jo.put("pts", pts)
                    }
                    arr.put(jo)
                }
                drawObj.put(pageIdx.toString(), arr)
            }
            root.put("drawings", drawObj)

            tempFile.writeText(root.toString(), Charsets.UTF_8)
            if (sessionFile.exists()) sessionFile.delete()
            tempFile.renameTo(sessionFile)
        } catch (_: Exception) {}
    }

    suspend fun load(): RestoredSession? = withContext(Dispatchers.IO) {
        try {
            if (!sessionFile.exists()) return@withContext null
            val root = JSONObject(sessionFile.readText(Charsets.UTF_8))
            val docsMap = mutableMapOf<String, File>()
            val docsObj = root.optJSONObject("docs") ?: JSONObject()
            val keys = docsObj.keys()
            while (keys.hasNext()) {
                val id = keys.next()
                val raw = docsObj.opt(id)
                val pathStr = when (raw) {
                    is String -> raw
                    is JSONObject -> raw.optString("path", "")
                    else -> ""
                }
                if (pathStr.isNotEmpty()) {
                    val f = File(pathStr)
                    if (f.exists()) docsMap[id] = f
                }
            }

            val slots = mutableListOf<PageSlot>()
            val slotsArr = root.optJSONArray("slots") ?: return@withContext null
            for (i in 0 until slotsArr.length()) {
                val s = slotsArr.getJSONObject(i)
                val docId = if (s.isNull("docId")) null else s.optString("docId")
                val srcIdx = if (s.isNull("sourcePageIndex")) null else s.optInt("sourcePageIndex")
                if (docId != null && docId !in docsMap) continue
                slots.add(PageSlot(docId, srcIdx, s.optInt("bgColor", android.graphics.Color.WHITE)))
            }
            if (slots.isEmpty()) return@withContext null

            val drawings = mutableMapOf<Int, MutableList<DrawItem>>()
            val drawObj = root.optJSONObject("drawings") ?: JSONObject()
            val dKeys = drawObj.keys()
            while (dKeys.hasNext()) {
                val k = dKeys.next()
                val pageIdx = k.toIntOrNull() ?: continue
                val arr = drawObj.getJSONArray(k)
                val list = mutableListOf<DrawItem>()
                for (i in 0 until arr.length()) {
                    val jo = arr.getJSONObject(i)
                    val tool = try { ToolType.valueOf(jo.getString("tool")) } catch (_: Exception) { continue }
                    val style = try { StrokeStyle.valueOf(jo.optString("style", "NORMAL")) } catch (_: Exception) { StrokeStyle.NORMAL }
                    val pts = mutableListOf<PointF>()
                    val pArr = jo.optJSONArray("pts")
                    if (pArr != null) {
                        var j = 0
                        while (j + 1 < pArr.length()) {
                            pts.add(PointF(pArr.getDouble(j).toFloat(), pArr.getDouble(j + 1).toFloat()))
                            j += 2
                        }
                    }
                    list.add(
                        DrawItem(
                            id = jo.optString("id"),
                            tool = tool,
                            color = jo.optInt("color", android.graphics.Color.RED),
                            strokeWidth = jo.optDouble("sw", 4.0).toFloat(),
                            points = pts,
                            strokeStyle = style,
                            x = jo.optDouble("x", 0.0).toFloat(),
                            y = jo.optDouble("y", 0.0).toFloat(),
                            w = jo.optDouble("w", 0.0).toFloat(),
                            h = jo.optDouble("h", 0.0).toFloat(),
                            rotation = jo.optDouble("rot", 0.0).toFloat(),
                            fillEnabled = jo.optBoolean("fillEn", false),
                            fillColor = jo.optInt("fillCol", android.graphics.Color.TRANSPARENT),
                            gridRows = jo.optInt("gr", 4),
                            gridCols = jo.optInt("gc", 4),
                            imagePath = if (jo.isNull("img")) null else jo.optString("img"),
                            flipH = jo.optBoolean("fh", false),
                            flipV = jo.optBoolean("fv", false),
                            cropLeft = jo.optDouble("cl", 0.0).toFloat(),
                            cropTop = jo.optDouble("ct", 0.0).toFloat(),
                            cropRight = jo.optDouble("cr", 1.0).toFloat(),
                            cropBottom = jo.optDouble("cb", 1.0).toFloat()
                        )
                    )
                }
                drawings[pageIdx] = list
            }
            val curIdx = root.optInt("currentPageIndex", 0).coerceIn(0, slots.lastIndex)
            RestoredSession(docsMap, slots, drawings, curIdx)
        } catch (_: Exception) {
            null
        }
    }

    suspend fun clear() = withContext(Dispatchers.IO) {
        try { sessionFile.delete(); tempFile.delete() } catch (_: Exception) {}
    }
}
