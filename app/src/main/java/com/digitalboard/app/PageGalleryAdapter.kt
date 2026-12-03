package com.digitalboard.app

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Rect
import android.util.LruCache
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.CheckBox
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.max

class PageGalleryAdapter(
    private val scope: CoroutineScope,
    private val pdfManager: PdfManager,
    private val slots: List<PageSlot>,
    private val drawings: Map<Int, MutableList<DrawItem>>,
    private val boardSizeProvider: () -> Pair<Int, Int>,
    private var currentIndex: Int,
    private val onSelect: (Int) -> Unit,
    private val onDuplicate: (Int) -> Unit,
    private val onDelete: (Int) -> Unit,
    private val onSelectionChanged: (Set<Int>) -> Unit
) : RecyclerView.Adapter<PageGalleryAdapter.Holder>() {

    // Bounded 8MB RGB_565 LRU cache so heavy 200-page PDFs stay ultra-fast & hang-free!
    private val baseThumbCache = object : LruCache<String, Bitmap>(8 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = max(1, value.byteCount / 1024)
    }
    val selectedIndices = mutableSetOf<Int>()

    class Holder(view: View) : RecyclerView.ViewHolder(view) {
        val card: View = view.findViewById(R.id.thumbCard)
        val image: ImageView = view.findViewById(R.id.thumbImage)
        val check: CheckBox = view.findViewById(R.id.thumbCheck)
        val label: TextView = view.findViewById(R.id.thumbLabel)
        val btnDup: View = view.findViewById(R.id.btnThumbDup)
        val btnDel: View = view.findViewById(R.id.btnThumbDel)
        var job: Job? = null
    }

    fun updateCurrent(index: Int) { currentIndex = index; notifyDataSetChanged() }
    fun clearSelection() { selectedIndices.clear(); onSelectionChanged(selectedIndices); notifyDataSetChanged() }
    fun selectAll() { selectedIndices.clear(); for (i in slots.indices) selectedIndices.add(i); onSelectionChanged(selectedIndices); notifyDataSetChanged() }
    fun setSelection(indices: Collection<Int>) { selectedIndices.clear(); selectedIndices.addAll(indices.filter { it in slots.indices }); onSelectionChanged(selectedIndices); notifyDataSetChanged() }
    fun clearCache() { baseThumbCache.evictAll() }

    private fun composeThumbnailSync(baseBmp: Bitmap?, bgColor: Int, pageItems: List<DrawItem>?): Bitmap {
        val tw = 200
        val th = 112
        val out = Bitmap.createBitmap(tw, th, Bitmap.Config.RGB_565)
        val canvas = Canvas(out)
        if (baseBmp != null && !baseBmp.isRecycled) {
            canvas.drawBitmap(baseBmp, null, Rect(0, 0, tw, th), null)
        } else {
            canvas.drawColor(bgColor)
        }
        if (!pageItems.isNullOrEmpty()) {
            val (bw, bh) = boardSizeProvider()
            canvas.save()
            canvas.scale(tw.toFloat() / max(1, bw).toFloat(), th.toFloat() / max(1, bh).toFloat())
            for (item in pageItems) ShapeRenderer.draw(canvas, item)
            canvas.restore()
        }
        return out
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder =
        Holder(LayoutInflater.from(parent.context).inflate(R.layout.item_page_thumb, parent, false))

    override fun getItemCount(): Int = slots.size

    override fun onViewRecycled(holder: Holder) {
        super.onViewRecycled(holder)
        holder.job?.cancel()
        holder.job = null
        holder.image.setImageBitmap(null)
    }

    override fun onBindViewHolder(holder: Holder, position: Int) {
        val slot = slots[position]
        holder.job?.cancel()
        val isChecked = position in selectedIndices
        holder.card.setBackgroundResource(if (isChecked || position == currentIndex) R.drawable.bg_thumb_card_active else R.drawable.bg_thumb_card)
        holder.label.text = if (slot.docId == null) "Page ${position + 1} · Blank" else "Page ${position + 1}"

        holder.check.setOnCheckedChangeListener(null)
        holder.check.isChecked = isChecked
        holder.check.setOnCheckedChangeListener { _, checked ->
            val pos = holder.bindingAdapterPosition
            if (pos != RecyclerView.NO_POSITION) {
                if (checked) selectedIndices.add(pos) else selectedIndices.remove(pos)
                onSelectionChanged(selectedIndices)
                holder.card.setBackgroundResource(if (checked || pos == currentIndex) R.drawable.bg_thumb_card_active else R.drawable.bg_thumb_card)
            }
        }

        val itemsSnapshot = drawings[position]?.toList()
        holder.image.setImageBitmap(null)
        holder.image.setBackgroundColor(if (slot.docId == null) slot.bgColor else Color.WHITE)

        holder.job = scope.launch {
            val composed = try {
                withContext(Dispatchers.Default) {
                    if (slot.docId == null || slot.sourcePageIndex == null) {
                        composeThumbnailSync(null, slot.bgColor, itemsSnapshot)
                    } else {
                        val cacheKey = "${slot.docId}_${slot.sourcePageIndex}"
                        var base = baseThumbCache.get(cacheKey)
                        if (base == null || base.isRecycled) {
                            base = pdfManager.renderThumbnail(slot.docId, slot.sourcePageIndex, 180)
                            if (base != null) baseThumbCache.put(cacheKey, base)
                        }
                        composeThumbnailSync(base, Color.WHITE, itemsSnapshot)
                    }
                }
            } catch (_: Throwable) {
                null
            }
            if (composed != null && holder.bindingAdapterPosition == position) {
                holder.image.setImageBitmap(composed)
            }
        }

        holder.card.setOnClickListener {
            val pos = holder.bindingAdapterPosition
            if (pos == RecyclerView.NO_POSITION) return@setOnClickListener
            if (selectedIndices.isNotEmpty()) {
                if (pos in selectedIndices) selectedIndices.remove(pos) else selectedIndices.add(pos)
                onSelectionChanged(selectedIndices); notifyItemChanged(pos)
            } else onSelect(pos)
        }
        holder.btnDup.setOnClickListener { val pos = holder.bindingAdapterPosition; if (pos != RecyclerView.NO_POSITION) onDuplicate(pos) }
        holder.btnDel.setOnClickListener { val pos = holder.bindingAdapterPosition; if (pos != RecyclerView.NO_POSITION) onDelete(pos) }
    }
}
