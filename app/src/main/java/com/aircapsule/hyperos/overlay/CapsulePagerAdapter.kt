package com.aircapsule.hyperos.overlay

import android.os.SystemClock
import android.telephony.TelephonyManager
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.RecyclerView
import com.aircapsule.hyperos.R
import com.aircapsule.hyperos.data.CapsuleItem
import com.aircapsule.hyperos.databinding.ItemCapsuleCallBinding
import com.aircapsule.hyperos.databinding.ItemCapsuleHotspotBinding
import com.aircapsule.hyperos.databinding.ItemCapsuleMediaBinding
import com.aircapsule.hyperos.databinding.ItemCapsulePreviewBinding
import com.aircapsule.hyperos.databinding.ItemCapsuleTorchBinding
import com.aircapsule.hyperos.util.TimeFormatters

/**
 * Multi-activity adapter rendered inside ViewPager2.
 * Uses fine-grained payloads so ticking Call/Media timers never interrupts horizontal swiping.
 */
class CapsulePagerAdapter(
    private val callbacks: Callbacks
) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {

    interface Callbacks {
        fun onToggleExpand()
        fun onCollapse()
        fun onEndCall()
        fun onToggleSpeakerphone()
        fun onMediaPrevious()
        fun onMediaPlayPause()
        fun onMediaNext()
        fun onTurnOffTorch()
        fun onTurnOffOrOpenHotspot()
    }

    private val items = ArrayList<CapsuleItem>()
    private var isExpanded: Boolean = false
    private var currentCallDurationMs: Long = 0L

    init {
        setHasStableIds(true)
    }

    fun getItemAt(position: Int): CapsuleItem? = items.getOrNull(position)

    fun getItems(): List<CapsuleItem> = items.toList()

    fun setExpanded(expanded: Boolean) {
        if (isExpanded == expanded) return
        isExpanded = expanded
        if (items.isNotEmpty()) {
            notifyItemRangeChanged(0, items.size, PAYLOAD_MODE)
        }
    }

    fun submitItems(newItems: List<CapsuleItem>) {
        val oldIds = items.map { it.id }
        val newIds = newItems.map { it.id }
        if (oldIds == newIds) {
            items.clear()
            items.addAll(newItems)
            for (i in items.indices) {
                notifyItemChanged(i, PAYLOAD_DATA)
            }
        } else {
            items.clear()
            items.addAll(newItems)
            notifyDataSetChanged()
        }
    }

    fun tickCallTimer() {
        val index = items.indexOfFirst { it is CapsuleItem.CallItem }
        if (index == -1) {
            currentCallDurationMs = 0L
            return
        }
        val call = items[index] as CapsuleItem.CallItem
        currentCallDurationMs = (SystemClock.elapsedRealtime() - call.startTimeElapsedMs).coerceAtLeast(0L)
        notifyItemChanged(index, PAYLOAD_CALL_TIMER)
    }

    fun resetCallTimerToZero() {
        currentCallDurationMs = 0L
        val index = items.indexOfFirst { it is CapsuleItem.CallItem }
        if (index != -1) {
            notifyItemChanged(index, PAYLOAD_CALL_TIMER)
        }
    }

    fun tickMediaProgress() {
        val index = items.indexOfFirst { it is CapsuleItem.MediaItem }
        if (index == -1) return
        notifyItemChanged(index, PAYLOAD_MEDIA_PROGRESS)
    }

    override fun getItemCount(): Int = items.size

    override fun getItemId(position: Int): Long = items[position].id.hashCode().toLong()

    override fun getItemViewType(position: Int): Int {
        return when (items[position]) {
            is CapsuleItem.CallItem -> VIEW_TYPE_CALL
            is CapsuleItem.MediaItem -> VIEW_TYPE_MEDIA
            is CapsuleItem.TorchItem -> VIEW_TYPE_TORCH
            is CapsuleItem.HotspotItem -> VIEW_TYPE_HOTSPOT
            is CapsuleItem.PreviewItem -> VIEW_TYPE_PREVIEW
        }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val inflater = LayoutInflater.from(parent.context)
        return when (viewType) {
            VIEW_TYPE_CALL -> CallVH(ItemCapsuleCallBinding.inflate(inflater, parent, false))
            VIEW_TYPE_MEDIA -> MediaVH(ItemCapsuleMediaBinding.inflate(inflater, parent, false))
            VIEW_TYPE_TORCH -> TorchVH(ItemCapsuleTorchBinding.inflate(inflater, parent, false))
            VIEW_TYPE_HOTSPOT -> HotspotVH(ItemCapsuleHotspotBinding.inflate(inflater, parent, false))
            else -> PreviewVH(ItemCapsulePreviewBinding.inflate(inflater, parent, false))
        }
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        val item = items[position]
        when (holder) {
            is CallVH -> holder.bindFull(item as CapsuleItem.CallItem, isExpanded)
            is MediaVH -> holder.bindFull(item as CapsuleItem.MediaItem, isExpanded)
            is TorchVH -> holder.bindFull(isExpanded)
            is HotspotVH -> holder.bindFull(isExpanded)
            is PreviewVH -> holder.bindFull(isExpanded)
        }
    }

    override fun onBindViewHolder(
        holder: RecyclerView.ViewHolder,
        position: Int,
        payloads: MutableList<Any>
    ) {
        if (payloads.isEmpty()) {
            onBindViewHolder(holder, position)
            return
        }
        val item = items[position]
        for (payload in payloads) {
            when (payload) {
                PAYLOAD_MODE -> applyMode(holder, isExpanded)
                PAYLOAD_CALL_TIMER -> if (holder is CallVH && item is CapsuleItem.CallItem) {
                    holder.bindTimer(item)
                }
                PAYLOAD_MEDIA_PROGRESS -> if (holder is MediaVH && item is CapsuleItem.MediaItem) {
                    holder.bindProgress(item)
                }
                PAYLOAD_DATA -> onBindViewHolder(holder, position)
            }
        }
    }

    private fun applyMode(holder: RecyclerView.ViewHolder, expanded: Boolean) {
        val (collapsed, expandedView) = when (holder) {
            is CallVH -> holder.binding.collapsedContainer to holder.binding.expandedContainer
            is MediaVH -> holder.binding.collapsedContainer to holder.binding.expandedContainer
            is TorchVH -> holder.binding.collapsedContainer to holder.binding.expandedContainer
            is HotspotVH -> holder.binding.collapsedContainer to holder.binding.expandedContainer
            is PreviewVH -> holder.binding.collapsedContainer to holder.binding.expandedContainer
            else -> return
        }
        crossfadeContainers(collapsed, expandedView, expanded)
    }

    private fun crossfadeContainers(collapsed: View, expandedView: View, showExpanded: Boolean) {
        val incoming = if (showExpanded) expandedView else collapsed
        val outgoing = if (showExpanded) collapsed else expandedView

        outgoing.animate().cancel()
        incoming.animate().cancel()

        outgoing.animate()
            .alpha(0f)
            .setDuration(110L)
            .withEndAction {
                outgoing.visibility = View.INVISIBLE
            }
            .start()

        incoming.visibility = View.VISIBLE
        if (incoming.alpha >= 0.99f && outgoing.alpha <= 0.01f) {
            return
        }
        incoming.alpha = 0f
        incoming.animate()
            .alpha(1f)
            .setStartDelay(55L)
            .setDuration(160L)
            .start()
    }

    private fun setInitialVisibility(collapsed: View, expandedView: View, showExpanded: Boolean) {
        collapsed.animate().cancel()
        expandedView.animate().cancel()
        collapsed.visibility = if (showExpanded) View.INVISIBLE else View.VISIBLE
        collapsed.alpha = if (showExpanded) 0f else 1f
        expandedView.visibility = if (showExpanded) View.VISIBLE else View.INVISIBLE
        expandedView.alpha = if (showExpanded) 1f else 0f
    }

    inner class CallVH(val binding: ItemCapsuleCallBinding) : RecyclerView.ViewHolder(binding.root) {

        init {
            binding.collapsedContainer.setOnClickListener { callbacks.onToggleExpand() }
            binding.btnCollapseCall.setOnClickListener { callbacks.onCollapse() }
            binding.btnEndCall.setOnClickListener { callbacks.onEndCall() }
            binding.btnSpeakerToggle.setOnClickListener { callbacks.onToggleSpeakerphone() }
        }

        fun bindFull(item: CapsuleItem.CallItem, expanded: Boolean) {
            val ctx = binding.root.context
            binding.tvCallTitle.text = item.displayTitle
            binding.tvCallStatus.text = when (item.callState) {
                TelephonyManager.CALL_STATE_RINGING -> ctx.getString(R.string.call_incoming)
                else -> ctx.getString(R.string.call_active)
            }

            // Speaker button visual state
            val speakerActive = item.isSpeakerOn
            binding.btnSpeakerToggle.setBackgroundResource(
                if (speakerActive) R.drawable.bg_btn_speaker_active else R.drawable.bg_btn_circle_dark
            )
            binding.btnSpeakerToggle.setColorFilter(
                ContextCompat.getColor(
                    ctx,
                    if (speakerActive) R.color.capsule_bg else R.color.capsule_text_primary
                )
            )
            binding.btnSpeakerToggle.contentDescription = ctx.getString(
                if (speakerActive) R.string.call_speaker_on else R.string.call_speaker_off
            )

            bindTimer(item)
            setInitialVisibility(binding.collapsedContainer, binding.expandedContainer, expanded)
        }

        fun bindTimer(item: CapsuleItem.CallItem) {
            val ctx = binding.root.context
            if (item.callState == TelephonyManager.CALL_STATE_RINGING) {
                binding.tvCallTimerCollapsed.text = ctx.getString(R.string.call_ringing_short)
                binding.tvCallTimerExpanded.text = ctx.getString(R.string.call_incoming)
            } else {
                val elapsed = (SystemClock.elapsedRealtime() - item.startTimeElapsedMs).coerceAtLeast(0L)
                val formatted = if (elapsed == 0L) {
                    ctx.getString(R.string.timer_zero)
                } else {
                    TimeFormatters.formatDurationMs(elapsed)
                }
                binding.tvCallTimerCollapsed.text = formatted
                binding.tvCallTimerExpanded.text = formatted
            }
        }
    }

    inner class MediaVH(val binding: ItemCapsuleMediaBinding) : RecyclerView.ViewHolder(binding.root) {

        init {
            binding.collapsedContainer.setOnClickListener { callbacks.onToggleExpand() }
            binding.btnCollapseMedia.setOnClickListener { callbacks.onCollapse() }
            binding.btnMediaPrev.setOnClickListener { callbacks.onMediaPrevious() }
            binding.btnMediaPlayPause.setOnClickListener { callbacks.onMediaPlayPause() }
            binding.btnMediaNext.setOnClickListener { callbacks.onMediaNext() }
            binding.ivMediaArtExpanded.clipToOutline = true
            binding.ivMediaArtCollapsed.clipToOutline = true
        }

        fun bindFull(item: CapsuleItem.MediaItem, expanded: Boolean) {
            binding.tvMediaTitle.text = item.title
            binding.tvMediaArtist.text = if (item.artist.isNotBlank()) {
                item.artist
            } else {
                binding.root.context.getString(R.string.media_unknown_artist)
            }

            if (item.albumArt != null) {
                binding.ivMediaArtCollapsed.setImageBitmap(item.albumArt)
                binding.ivMediaArtExpanded.setImageBitmap(item.albumArt)
            } else {
                binding.ivMediaArtCollapsed.setImageResource(R.drawable.ic_music_note)
                binding.ivMediaArtExpanded.setImageResource(R.drawable.ic_music_note)
            }

            binding.btnMediaPlayPause.setImageResource(
                if (item.isPlaying) R.drawable.ic_pause else R.drawable.ic_play
            )

            if (item.isPlaying && !expanded) {
                binding.mediaWaveform.startAnimation()
            } else {
                binding.mediaWaveform.stopAnimation()
            }

            bindProgress(item)
            setInitialVisibility(binding.collapsedContainer, binding.expandedContainer, expanded)
        }

        fun bindProgress(item: CapsuleItem.MediaItem) {
            val delta = if (item.isPlaying) {
                ((SystemClock.elapsedRealtime() - item.lastPositionUpdateElapsedMs) * item.playbackSpeed)
                    .toLong()
                    .coerceAtLeast(0L)
            } else {
                0L
            }
            val currentMs = if (item.durationMs > 0L) {
                (item.positionMs + delta).coerceIn(0L, item.durationMs)
            } else {
                (item.positionMs + delta).coerceAtLeast(0L)
            }

            binding.tvMediaCurrentTime.text = TimeFormatters.formatDurationMs(currentMs)
            binding.tvMediaTotalTime.text = if (item.durationMs > 0L) {
                TimeFormatters.formatDurationMs(item.durationMs)
            } else {
                "--:--"
            }

            val progressMax = 1000
            binding.progressMedia.max = progressMax
            binding.progressMedia.progress = if (item.durationMs > 0L) {
                ((currentMs.toDouble() / item.durationMs.toDouble()) * progressMax)
                    .toInt()
                    .coerceIn(0, progressMax)
            } else {
                0
            }
        }
    }

    inner class TorchVH(val binding: ItemCapsuleTorchBinding) : RecyclerView.ViewHolder(binding.root) {

        init {
            binding.collapsedContainer.setOnClickListener { callbacks.onToggleExpand() }
            binding.btnCollapseTorch.setOnClickListener { callbacks.onCollapse() }
            binding.btnTurnOffTorch.setOnClickListener { callbacks.onTurnOffTorch() }
        }

        fun bindFull(expanded: Boolean) {
            setInitialVisibility(binding.collapsedContainer, binding.expandedContainer, expanded)
        }
    }

    inner class HotspotVH(val binding: ItemCapsuleHotspotBinding) :
        RecyclerView.ViewHolder(binding.root) {

        init {
            binding.collapsedContainer.setOnClickListener { callbacks.onToggleExpand() }
            binding.btnCollapseHotspot.setOnClickListener { callbacks.onCollapse() }
            binding.btnHotspotAction.setOnClickListener { callbacks.onTurnOffOrOpenHotspot() }
        }

        fun bindFull(expanded: Boolean) {
            setInitialVisibility(binding.collapsedContainer, binding.expandedContainer, expanded)
        }
    }

    inner class PreviewVH(val binding: ItemCapsulePreviewBinding) :
        RecyclerView.ViewHolder(binding.root) {

        init {
            binding.collapsedContainer.setOnClickListener { callbacks.onToggleExpand() }
            binding.btnCollapsePreview.setOnClickListener { callbacks.onCollapse() }
        }

        fun bindFull(expanded: Boolean) {
            setInitialVisibility(binding.collapsedContainer, binding.expandedContainer, expanded)
        }
    }

    companion object {
        private const val VIEW_TYPE_CALL = 1
        private const val VIEW_TYPE_MEDIA = 2
        private const val VIEW_TYPE_TORCH = 3
        private const val VIEW_TYPE_HOTSPOT = 4
        private const val VIEW_TYPE_PREVIEW = 5

        private const val PAYLOAD_MODE = "payload_mode"
        private const val PAYLOAD_CALL_TIMER = "payload_call_timer"
        private const val PAYLOAD_MEDIA_PROGRESS = "payload_media_progress"
        private const val PAYLOAD_DATA = "payload_data"
    }
}
