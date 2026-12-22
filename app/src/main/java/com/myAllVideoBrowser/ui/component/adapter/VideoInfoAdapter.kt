package com.myAllVideoBrowser.ui.component.adapter

import android.annotation.SuppressLint
import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import androidx.databinding.DataBindingUtil
import androidx.lifecycle.Observer
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.myAllVideoBrowser.R
import com.myAllVideoBrowser.data.local.room.entity.VideoInfo
import com.myAllVideoBrowser.databinding.ItemVideoInfoBinding
import com.myAllVideoBrowser.ui.main.home.browser.detectedVideos.VideoDetectionTabViewModel
import com.myAllVideoBrowser.util.AppUtil
import com.myAllVideoBrowser.util.FileUtil
import com.myAllVideoBrowser.util.get

class VideoInfoAdapter(
    private var videoInfoList: List<VideoInfo>,
    private val model: VideoDetectionTabViewModel,
    private val downloadVideoListener: DownloadTabListener,
    private val appUtil: AppUtil,
    private val onSelectionChanged: (Int) -> Unit = {}
) :
    RecyclerView.Adapter<VideoInfoAdapter.VideoInfoViewHolder>() {

    companion object {
        private const val PAYLOAD_BATCH_SELECT = "payload_batch_select"
    }

    private val selectedVideoIds = LinkedHashSet<String>()

    fun getSelectedCount(): Int = selectedVideoIds.size

    fun isAllSelected(): Boolean =
        videoInfoList.isNotEmpty() && selectedVideoIds.size == videoInfoList.size

    fun selectAll() {
        selectedVideoIds.clear()
        videoInfoList.forEach { selectedVideoIds.add(it.id) }
        if (videoInfoList.isNotEmpty()) {
            notifyItemRangeChanged(0, videoInfoList.size, PAYLOAD_BATCH_SELECT)
        }
        onSelectionChanged(selectedVideoIds.size)
    }

    fun clearSelection() {
        if (selectedVideoIds.isEmpty()) return
        selectedVideoIds.clear()
        if (videoInfoList.isNotEmpty()) {
            notifyItemRangeChanged(0, videoInfoList.size, PAYLOAD_BATCH_SELECT)
        }
        onSelectionChanged(0)
    }

    fun getSelectedVideosInOrder(): List<VideoInfo> {
        return videoInfoList.filter { it.id in selectedVideoIds }
    }

    private fun setItemSelected(videoId: String, checked: Boolean) {
        val changed = if (checked) {
            selectedVideoIds.add(videoId)
        } else {
            selectedVideoIds.remove(videoId)
        }
        if (changed) {
            onSelectionChanged(selectedVideoIds.size)
        }
    }

    inner class VideoInfoViewHolder(
        val binding: ItemVideoInfoBinding,
        val model: VideoDetectionTabViewModel,
        private val candidateFormatListener: DownloadTabListener,
        private val appUtil: AppUtil
    ) :
        RecyclerView.ViewHolder(binding.root) {

        private val selectedFormatsObserver = Observer<Map<String, String>> { selectedFormatsMap ->
            val currentVideoInfo = binding.videoInfo ?: return@Observer
            updateSelectedFormatMeta(currentVideoInfo, selectedFormatsMap[currentVideoInfo.id])
        }

        private val textWatcher = object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                val title = s.toString()
                binding.videoInfo?.id?.let { videoId ->
                    val titlesF = model.formatsTitles.get()?.toMutableMap() ?: mutableMapOf()
                    titlesF[videoId] = title
                    model.setFormatsTitles(titlesF)
                }
            }

            override fun afterTextChanged(s: Editable?) {}
        }
        private var isCallbackAdded = false

        fun bindBatchSelectionOnly(videoId: String) {
            binding.cbBatchSelect.setOnCheckedChangeListener(null)
            binding.cbBatchSelect.isChecked = videoId in selectedVideoIds
            binding.cbBatchSelect.setOnCheckedChangeListener { _, isChecked ->
                setItemSelected(videoId, isChecked)
            }
        }

        private fun updateSelectedFormatMeta(info: VideoInfo, selectedFormatKey: String?) {
            val ctx = binding.root.context
            val formats = info.formats.allFormats()
            val foundFormat = formats.find { it.format == selectedFormatKey }
                ?: formats.lastOrNull()

            val displayUrl = if (foundFormat?.url?.isNotBlank() == true) {
                foundFormat.url
            } else if (info.isRegularDownload) {
                info.firstUrlToString
            } else {
                ""
            }
            binding.urlTextView.text = displayUrl

            val resolutionText = if (foundFormat?.format != null) {
                CandidatesListRecyclerViewAdapter.makeShortFormatLabel(
                    foundFormat.format,
                    info.isDetectedBySuperX,
                    ctx
                )
            } else {
                ""
            }
            if (resolutionText.isNotBlank() &&
                resolutionText != ctx.getString(R.string.format_error_label)
            ) {
                binding.badgeResolution.text = resolutionText
                binding.badgeResolution.visibility = View.VISIBLE
            } else {
                binding.badgeResolution.visibility = View.GONE
            }

            val sizeBytes = when {
                (foundFormat?.fileSizeApproximate ?: 0L) > 0L -> foundFormat!!.fileSizeApproximate
                (foundFormat?.fileSize ?: 0L) > 0L -> foundFormat!!.fileSize
                else -> 0L
            }
            val sizeStr = if (sizeBytes > 0L) FileUtil.getFileSizeReadable(sizeBytes.toDouble()) else ""
            val durationStr = CandidatesListRecyclerViewAdapter.formatDuration(foundFormat?.duration ?: 0L)

            val metaParts = listOf(sizeStr, durationStr).filter { it.isNotBlank() }
            if (metaParts.isNotEmpty()) {
                binding.badgeSizeDuration.text = metaParts.joinToString(" · ")
                binding.badgeSizeDuration.visibility = View.VISIBLE
            } else {
                binding.badgeSizeDuration.visibility = View.GONE
            }

            if (sizeBytes > 0L) {
                binding.sizeTextView.text = ctx.getString(R.string.download_size_format, sizeStr)
                binding.sizeTextView.visibility = View.VISIBLE
            } else {
                binding.sizeTextView.text = ""
                binding.sizeTextView.visibility = View.GONE
            }
        }

        @SuppressLint("ClickableViewAccessibility", "SetTextI18n")
        fun bind(info: VideoInfo) {
            with(binding) {
                videoTitleEdit.removeTextChangedListener(textWatcher)

                val titles = model.formatsTitles.get()?.toMutableMap() ?: mutableMapOf()
                titles[info.id] = titles[info.id] ?: info.title
                model.setFormatsTitles(titles)

                val frmts = model.selectedFormats.get()?.toMutableMap() ?: mutableMapOf()
                val selected = frmts[info.id]
                val defaultFormat = info.formats.allFormats().lastOrNull()?.format ?: "unknown"
                if (selected == null) {
                    frmts[info.id] = defaultFormat
                }
                model.setSelectedFormats(frmts)

                videoInfo = info
                val ctx = root.context
                val isMpd = info.isMpd || info.formats.allFormats().firstOrNull()?.isMpd == true
                val shortStreamBadge = when {
                    isMpd -> "DASH"
                    info.isM3u8 || info.isMaster -> "HLS"
                    info.isRegularDownload -> "MP4"
                    else -> "MEDIA"
                }
                badgeStreamType.text = shortStreamBadge

                val typeText = if (info.isM3u8 || info.isMpd) {
                    if (isMpd) ctx.getString(R.string.stream_type_mpd_list)
                    else ctx.getString(R.string.stream_type_m3u8_list)
                } else if (info.isMaster) {
                    if (isMpd) ctx.getString(R.string.stream_type_mpd_master_list)
                    else ctx.getString(R.string.stream_type_m3u8_master_list)
                } else if (info.isRegularDownload) {
                    ctx.getString(R.string.stream_type_regular_mp4)
                } else {
                    ""
                }
                typeTextView.text = typeText

                updateSelectedFormatMeta(info, frmts[info.id])

                bindBatchSelectionOnly(info.id)

                videoTitleRenameButton.setOnClickListener {
                    videoTitleEdit.requestFocus()
                    this.videoTitleEdit.selectAll()
                    appUtil.showSoftKeyboard(videoTitleEdit)
                }

                this.videoTitleEdit.setOnEditorActionListener { _, actionId, _ ->
                    if (actionId == EditorInfo.IME_ACTION_DONE) {
                        this.videoTitleEdit.clearFocus()
                        appUtil.hideSoftKeyboard(videoTitleEdit)
                        false
                    } else false
                }

                videoTitleEdit.setText(titles[info.id])

                viewModel = model

                val layoutManager =
                    LinearLayoutManager(
                        binding.root.context,
                        RecyclerView.HORIZONTAL,
                        false
                    )
                candidatesList.layoutManager = layoutManager
                candidatesList.adapter = CandidatesListRecyclerViewAdapter(
                    info,
                    model.selectedFormats,
                    candidateFormatListener
                )

                audioOnlyCheckbox.setOnCheckedChangeListener(null)
                audioOnlyCheckbox.isChecked = info.isAudioOnlyExtract
                audioOnlyCheckbox.setOnCheckedChangeListener { _, isChecked ->
                    info.isAudioOnlyExtract = isChecked
                }

                tvCopyUrl.setOnClickListener {
                    val curFormat = model.selectedFormats.get()?.get(info.id)
                        ?: info.formats.allFormats().lastOrNull()?.format
                        ?: ""
                    candidateFormatListener.onCopyFormatUrl(info, curFormat)
                }

                dialogListener = object : DownloadTabListener {
                    override fun onCancel() {
                        candidateFormatListener.onCancel()
                    }

                    override fun onPreviewVideo(
                        videoInfo: VideoInfo,
                        format: String,
                        isForce: Boolean
                    ) {
                        candidateFormatListener.onPreviewVideo(videoInfo, format, isForce)
                    }

                    override fun onFormatUrlShare(videoInfo: VideoInfo, format: String): Boolean {
                        return candidateFormatListener.onFormatUrlShare(videoInfo, format)
                    }

                    override fun onCopyFormatUrl(videoInfo: VideoInfo, format: String): Boolean {
                        return candidateFormatListener.onCopyFormatUrl(videoInfo, format)
                    }

                    override fun onBatchDownloadVideos(items: List<Triple<VideoInfo, String, String>>) {
                        candidateFormatListener.onBatchDownloadVideos(items)
                    }

                    override fun onDownloadVideo(
                        videoInfo: VideoInfo,
                        format: String,
                        videoTitle: String
                    ) {
                        val text = model.formatsTitles.get()?.get(videoInfo.id) ?: videoTitle
                        candidateFormatListener.onDownloadVideo(videoInfo, format, text)
                    }

                    override fun onSelectFormat(videoInfo: VideoInfo, format: String) {
                        candidateFormatListener.onSelectFormat(videoInfo, format)
                    }
                }

                videoTitleEdit.addTextChangedListener(textWatcher)

                executePendingBindings()
            }
        }

        fun addCallback() {
            if (!isCallbackAdded) {
                model.selectedFormats.observeForever(selectedFormatsObserver)
                isCallbackAdded = true
            }
        }

        fun removeCallback() {
            if (isCallbackAdded) {
                model.selectedFormats.removeObserver(selectedFormatsObserver)
                isCallbackAdded = false
            }
        }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VideoInfoViewHolder {
        val binding = DataBindingUtil.inflate<ItemVideoInfoBinding>(
            LayoutInflater.from(parent.context),
            R.layout.item_video_info,
            parent,
            false
        )

        return VideoInfoViewHolder(binding, model, downloadVideoListener, appUtil)
    }

    override fun onBindViewHolder(holder: VideoInfoViewHolder, position: Int) {
        val videoInfo = videoInfoList[position]
        holder.bind(videoInfo)
    }

    override fun onBindViewHolder(
        holder: VideoInfoViewHolder,
        position: Int,
        payloads: MutableList<Any>
    ) {
        if (payloads.contains(PAYLOAD_BATCH_SELECT)) {
            holder.bindBatchSelectionOnly(videoInfoList[position].id)
            return
        }
        super.onBindViewHolder(holder, position, payloads)
    }

    override fun onViewAttachedToWindow(holder: VideoInfoViewHolder) {
        super.onViewAttachedToWindow(holder)
        holder.addCallback()
    }

    override fun onViewDetachedFromWindow(holder: VideoInfoViewHolder) {
        super.onViewDetachedFromWindow(holder)
        holder.removeCallback()
    }

    override fun getItemCount(): Int = videoInfoList.size

    fun setData(localVideos: List<VideoInfo>) {
        val newList = localVideos.reversed()
        val oldList = this.videoInfoList
        val validIds = newList.map { it.id }.toSet()
        selectedVideoIds.retainAll(validIds)

        val diffCallback = object : DiffUtil.Callback() {
            override fun getOldListSize(): Int = oldList.size
            override fun getNewListSize(): Int = newList.size

            override fun areItemsTheSame(oldItemPosition: Int, newItemPosition: Int): Boolean {
                return oldList[oldItemPosition].id == newList[newItemPosition].id
            }

            override fun areContentsTheSame(oldItemPosition: Int, newItemPosition: Int): Boolean {
                return oldList[oldItemPosition] == newList[newItemPosition]
            }
        }
        val diffResult = DiffUtil.calculateDiff(diffCallback)
        this.videoInfoList = newList
        diffResult.dispatchUpdatesTo(this)
        onSelectionChanged(selectedVideoIds.size)
    }
}
