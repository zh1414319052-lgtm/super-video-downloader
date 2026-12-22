package com.myAllVideoBrowser.ui.component.adapter

import android.content.Context
import android.util.Log
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.databinding.DataBindingUtil
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.RecyclerView
import com.bumptech.glide.Glide
import com.bumptech.glide.GlideBuilder
import com.bumptech.glide.annotation.GlideModule
import com.bumptech.glide.load.engine.DiskCacheStrategy
import com.bumptech.glide.module.AppGlideModule
import com.bumptech.glide.request.RequestOptions
import com.myAllVideoBrowser.R
import com.myAllVideoBrowser.data.local.model.LocalVideo
import com.myAllVideoBrowser.databinding.ItemVideoBinding
import com.myAllVideoBrowser.util.FileUtil

class VideoAdapter(
    private var localVideos: List<LocalVideo>,
    private val videoListener: VideoListener,
    private val fileUtil: FileUtil
) : RecyclerView.Adapter<VideoAdapter.VideoViewHolder>() {

    companion object {
        private const val PAYLOAD_SELECTION = "payload_selection"
        private val AUDIO_EXTENSIONS = setOf(".mp3", ".m4a", ".aac", ".ogg", ".opus", ".wav", ".flac")
        private val VIDEO_EXTENSIONS = setOf(".mp4", ".m4v", ".webm", ".mkv", ".mov", ".3gp")
    }

    var isSelectionMode = false
        set(value) {
            if (field != value) {
                field = value
                if (localVideos.isNotEmpty()) {
                    notifyItemRangeChanged(0, localVideos.size, PAYLOAD_SELECTION)
                }
            }
        }

    val selectedItems = mutableSetOf<Long>()

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VideoViewHolder {
        val binding = DataBindingUtil.inflate<ItemVideoBinding>(
            LayoutInflater.from(parent.context), R.layout.item_video, parent, false
        )

        return VideoViewHolder(binding, fileUtil)
    }

    override fun getItemCount() = localVideos.size

    override fun onBindViewHolder(holder: VideoViewHolder, position: Int) =
        holder.bind(
            localVideos[position],
            videoListener,
            isSelectionMode,
            selectedItems.contains(localVideos[position].id)
        )

    override fun onBindViewHolder(
        holder: VideoViewHolder,
        position: Int,
        payloads: MutableList<Any>
    ) {
        if (payloads.contains(PAYLOAD_SELECTION)) {
            holder.bindSelection(
                isSelectionMode,
                selectedItems.contains(localVideos[position].id)
            )
            return
        }
        super.onBindViewHolder(holder, position, payloads)
    }

    inner class VideoViewHolder(var binding: ItemVideoBinding, var fileUtil: FileUtil) :
        RecyclerView.ViewHolder(binding.root) {

        private var boundThumbnailKey: String? = null

        fun bindSelection(selectionMode: Boolean, isSelected: Boolean) {
            with(binding) {
                this.isSelectionMode = selectionMode
                this.isSelected = isSelected
                executePendingBindings()
            }
        }

        fun bind(
            localVideo: LocalVideo,
            videoListener: VideoListener,
            selectionMode: Boolean,
            isSelected: Boolean
        ) {
            val metrics = itemView.resources.displayMetrics
            val thumbW = (metrics.widthPixels / 8).coerceAtLeast(120)
            val thumbH = (metrics.heightPixels / 8).coerceAtLeast(120)

            with(binding) {
                this.localVideo = localVideo
                this.videoListener = videoListener
                this.isSelectionMode = selectionMode
                this.isSelected = isSelected

                val uriLower = localVideo.uri.toString().lowercase()
                val nextKey = "${localVideo.uri}|${localVideo.size}"
                if (boundThumbnailKey != nextKey) {
                    boundThumbnailKey = nextKey
                    val options = RequestOptions().override(thumbW, thumbH)
                    when {
                        AUDIO_EXTENSIONS.any { uriLower.endsWith(it) } -> {
                            Glide.with(this@VideoViewHolder.itemView.context)
                                .load(R.drawable.audio_file_24px)
                                .fitCenter()
                                .error(R.drawable.audio_file_24px)
                                .placeholder(R.drawable.audio_file_24px)
                                .diskCacheStrategy(DiskCacheStrategy.AUTOMATIC)
                                .apply(options)
                                .into(this.ivThumbnail)
                        }

                        VIDEO_EXTENSIONS.any { uriLower.endsWith(it) } -> {
                            Glide.with(this@VideoViewHolder.itemView.context)
                                .load(localVideo.uri)
                                .fitCenter()
                                .error(R.drawable.ic_video_24dp)
                                .placeholder(R.drawable.ic_video_24dp)
                                .diskCacheStrategy(DiskCacheStrategy.AUTOMATIC)
                                .apply(options)
                                .into(this.ivThumbnail)
                        }

                        else -> {
                            Glide.with(this@VideoViewHolder.itemView.context)
                                .load(R.drawable.ic_video_24dp)
                                .fitCenter()
                                .error(R.drawable.ic_video_24dp)
                                .placeholder(R.drawable.ic_video_24dp)
                                .diskCacheStrategy(DiskCacheStrategy.AUTOMATIC)
                                .apply(options)
                                .into(this.ivThumbnail)
                        }
                    }
                }

                root.setOnLongClickListener {
                    videoListener.onItemLongClicked(localVideo)
                    true
                }

                cbSelect.setOnClickListener {
                    videoListener.onItemSelected(localVideo, cbSelect.isChecked)
                }

                executePendingBindings()
            }
        }
    }

    fun setData(newLocalVideos: List<LocalVideo>) {
        val oldList = this.localVideos
        val diffCallback = object : DiffUtil.Callback() {
            override fun getOldListSize(): Int = oldList.size
            override fun getNewListSize(): Int = newLocalVideos.size

            override fun areItemsTheSame(oldItemPosition: Int, newItemPosition: Int): Boolean {
                return oldList[oldItemPosition].id == newLocalVideos[newItemPosition].id
            }

            override fun areContentsTheSame(oldItemPosition: Int, newItemPosition: Int): Boolean {
                return oldList[oldItemPosition] == newLocalVideos[newItemPosition]
            }
        }
        val diffResult = DiffUtil.calculateDiff(diffCallback)
        this.localVideos = newLocalVideos
        diffResult.dispatchUpdatesTo(this)
    }

    fun selectAll() {
        selectedItems.clear()
        selectedItems.addAll(localVideos.map { it.id })
        if (localVideos.isNotEmpty()) {
            notifyItemRangeChanged(0, localVideos.size, PAYLOAD_SELECTION)
        }
    }

    fun deselectAll() {
        if (selectedItems.isEmpty()) return
        selectedItems.clear()
        if (localVideos.isNotEmpty()) {
            notifyItemRangeChanged(0, localVideos.size, PAYLOAD_SELECTION)
        }
    }

    fun toggleSelection(id: Long) {
        if (selectedItems.contains(id)) {
            selectedItems.remove(id)
        } else {
            selectedItems.add(id)
        }
        val idx = localVideos.indexOfFirst { it.id == id }
        if (idx >= 0) {
            notifyItemChanged(idx, PAYLOAD_SELECTION)
        }
    }
}

interface VideoListener {
    fun onItemClicked(localVideo: LocalVideo)
    fun onMenuClicked(view: View, localVideo: LocalVideo)
    fun onItemLongClicked(localVideo: LocalVideo)
    fun onItemSelected(localVideo: LocalVideo, isSelected: Boolean)
}

@GlideModule
class MyGlideModule : AppGlideModule() {
    override fun applyOptions(context: Context, builder: GlideBuilder) {
        builder.setLogLevel(Log.ERROR)
    }
}
