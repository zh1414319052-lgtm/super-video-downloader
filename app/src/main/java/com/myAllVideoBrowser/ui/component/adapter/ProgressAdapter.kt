package com.myAllVideoBrowser.ui.component.adapter

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.databinding.DataBindingUtil
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.RecyclerView
import com.bumptech.glide.Glide
import com.bumptech.glide.load.engine.DiskCacheStrategy
import com.bumptech.glide.request.RequestOptions
import com.myAllVideoBrowser.R
import com.myAllVideoBrowser.data.local.room.entity.ProgressInfo
import com.myAllVideoBrowser.databinding.ItemProgressBinding

class ProgressAdapter(
    private var progressInfos: List<ProgressInfo>,
    private var videoListener: ProgressListener
) : RecyclerView.Adapter<ProgressAdapter.ProgressViewHolder>() {

    companion object {
        private const val PAYLOAD_PROGRESS_ONLY = "payload_progress_only"
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ProgressViewHolder {
        val binding = DataBindingUtil.inflate<ItemProgressBinding>(
            LayoutInflater.from(parent.context), R.layout.item_progress, parent, false
        )

        return ProgressViewHolder(binding)
    }

    override fun getItemCount() = progressInfos.size

    override fun onBindViewHolder(holder: ProgressViewHolder, position: Int) =
        holder.bind(progressInfos[position], videoListener, reloadThumbnail = true)

    override fun onBindViewHolder(
        holder: ProgressViewHolder,
        position: Int,
        payloads: MutableList<Any>
    ) {
        if (payloads.contains(PAYLOAD_PROGRESS_ONLY)) {
            holder.bind(progressInfos[position], videoListener, reloadThumbnail = false)
            return
        }
        super.onBindViewHolder(holder, position, payloads)
    }

    class ProgressViewHolder(val binding: ItemProgressBinding) :
        RecyclerView.ViewHolder(binding.root) {

        private var boundThumbnail: String? = null

        fun bind(
            progressInfo: ProgressInfo,
            progressListener: ProgressListener,
            reloadThumbnail: Boolean
        ) {
            val thumbnail = progressInfo.thumbnail
            val placeholder = R.drawable.ic_video_24dp

            with(binding) {
                this.progressInfo = progressInfo
                this.progressListener = progressListener
                this.downloadId = progressInfo.downloadId

                if (reloadThumbnail || boundThumbnail != thumbnail) {
                    boundThumbnail = thumbnail
                    val metrics = itemView.resources.displayMetrics
                    val thumbW = (metrics.widthPixels / 8).coerceAtLeast(120)
                    val thumbH = (metrics.heightPixels / 8).coerceAtLeast(120)
                    Glide.with(this@ProgressViewHolder.itemView.context).load(thumbnail).fitCenter()
                        .error(placeholder)
                        .placeholder(placeholder)
                        .diskCacheStrategy(DiskCacheStrategy.ALL)
                        .apply(RequestOptions().override(thumbW, thumbH))
                        .into(this.ivThumbnail)
                }

                executePendingBindings()
            }
        }
    }

    fun setData(newProgressInfos: List<ProgressInfo>) {
        val oldList = this.progressInfos
        val diffCallback = object : DiffUtil.Callback() {
            override fun getOldListSize(): Int = oldList.size
            override fun getNewListSize(): Int = newProgressInfos.size

            override fun areItemsTheSame(oldItemPosition: Int, newItemPosition: Int): Boolean {
                return oldList[oldItemPosition].id == newProgressInfos[newItemPosition].id
            }

            override fun areContentsTheSame(oldItemPosition: Int, newItemPosition: Int): Boolean {
                return oldList[oldItemPosition] == newProgressInfos[newItemPosition]
            }

            override fun getChangePayload(oldItemPosition: Int, newItemPosition: Int): Any? {
                val oldItem = oldList[oldItemPosition]
                val newItem = newProgressInfos[newItemPosition]
                return if (oldItem.thumbnail == newItem.thumbnail) {
                    PAYLOAD_PROGRESS_ONLY
                } else {
                    null
                }
            }
        }
        val diffResult = DiffUtil.calculateDiff(diffCallback)
        this.progressInfos = newProgressInfos
        diffResult.dispatchUpdatesTo(this)
    }
}

interface ProgressListener {
    fun onMenuClicked(view: View, downloadId: Long)
}