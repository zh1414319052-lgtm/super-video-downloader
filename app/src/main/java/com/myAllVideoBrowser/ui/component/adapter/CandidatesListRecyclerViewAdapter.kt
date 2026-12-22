package com.myAllVideoBrowser.ui.component.adapter

import android.annotation.SuppressLint
import android.content.Context
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.myAllVideoBrowser.R
import com.myAllVideoBrowser.data.local.room.entity.VideoFormatEntity
import com.myAllVideoBrowser.data.local.room.entity.VideoInfo
import com.myAllVideoBrowser.databinding.DownloadCandidateItemBinding
import com.myAllVideoBrowser.util.FileUtil
import com.myAllVideoBrowser.util.get
import java.util.Locale


interface DownloadVideoListener {
    fun onPreviewVideo(
        videoInfo: VideoInfo, dialog: BottomSheetDialog?, format: String, isForce: Boolean
    )

    fun onDownloadVideo(
        videoInfo: VideoInfo, dialog: BottomSheetDialog?, format: String, videoTitle: String
    )
}

interface DownloadTabVideoListener {
    fun onPreviewVideo(
        videoInfo: VideoInfo, format: String, isForce: Boolean
    )

    fun onDownloadVideo(
        videoInfo: VideoInfo, format: String, videoTitle: String
    )
}

interface DownloadDialogListener : DownloadVideoListener, CandidateFormatListener {
    fun onCancel(dialog: BottomSheetDialog?)
}

interface DownloadTabListener : DownloadTabVideoListener, CandidateFormatListener {
    fun onCancel()

    fun onCopyFormatUrl(videoInfo: VideoInfo, format: String): Boolean = false

    fun onBatchDownloadVideos(items: List<Triple<VideoInfo, String, String>>) {}
}

interface CandidateFormatListener {
    fun onSelectFormat(videoInfo: VideoInfo, format: String)

    fun onFormatUrlShare(videoInfo: VideoInfo, format: String): Boolean
}

class CandidatesListRecyclerViewAdapter(
    private val downloadCandidates: VideoInfo,
    private val selectedFormat: androidx.lifecycle.LiveData<Map<String, String>>,
    private val downloadDialogListener: CandidateFormatListener
) : RecyclerView.Adapter<CandidatesListRecyclerViewAdapter.CandidatesViewHolder>() {

    companion object {
        fun formatDuration(milliseconds: Long): String {
            if (milliseconds <= 0) {
                return ""
            }

            val totalSeconds = milliseconds / 1000
            val hours = totalSeconds / 3600
            val minutes = (totalSeconds % 3600) / 60
            val seconds = totalSeconds % 60

            return if (hours > 0) {
                String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
            } else {
                String.format(Locale.US, "%02d:%02d", minutes, seconds)
            }
        }

        fun makeShortFormatLabel(
            format: String?,
            detectedBySuperX: Boolean,
            context: Context
        ): String {
            val raw = format ?: "error"
            val formattedFormat = makeVideoFormatHumanReadable(raw, detectedBySuperX, context)
            if (formattedFormat != "error") {
                return if (formattedFormat.contains("x")) {
                    val h = parseHeight(formattedFormat)
                    if (h != null) "${h}P" else formattedFormat
                } else if (!formattedFormat.contains("x") &&
                    !formattedFormat.contains("audio only", ignoreCase = true) &&
                    formattedFormat.contains("-")
                ) {
                    val leftSide = formattedFormat.split("-").first()
                    if (leftSide.lowercase(Locale.ROOT).contains("hd") ||
                        leftSide.lowercase(Locale.ROOT).contains("sd")
                    ) {
                        return leftSide.trim()
                    }
                    val rightSide = formattedFormat.split("-").last()
                    rightSide.replace("p", "P").trim()
                } else if (formattedFormat.contains("audio only", ignoreCase = true)) {
                    context.getString(R.string.video_filter_audio)
                } else {
                    formattedFormat
                }
            }
            return context.getString(R.string.format_error_label)
        }

        private fun makeVideoFormatHumanReadable(
            input: String,
            isDetectedBySuperX: Boolean,
            context: Context
        ): String {
            val lowercasedInput = input.lowercase(Locale.ROOT)
            return when {
                isDetectedBySuperX && (lowercasedInput.startsWith("mpd-") || lowercasedInput.startsWith("hls-")) -> {
                    val parts = lowercasedInput.split('-')
                    if (parts.size >= 2) {
                        val type = parts[0].uppercase(Locale.ROOT)
                        val resolution = parts[1]
                        if (resolution.contains("p") || resolution.contains("unknown")) {
                            "$type ${resolution.uppercase(Locale.ROOT)}"
                        } else {
                            "$type ${context.getString(R.string.video_filter_audio)}"
                        }
                    } else {
                        input
                    }
                }
                else -> input.replace(Regex("-\\w+"), "")
            }
        }

        private fun parseHeight(input: String): Int? {
            val regex = Regex("""\d+x(\d+)""")
            val matchResult = regex.find(input)
            return matchResult?.groupValues?.get(1)?.toIntOrNull()
        }
    }

    private var formats: List<VideoFormatEntity> = arrayListOf()

    init {
        val allFormats = downloadCandidates.formats.allFormats()
        formats = getShortenFormats(allFormats)
    }

    class CandidatesViewHolder(val binding: DownloadCandidateItemBinding) :
        RecyclerView.ViewHolder(binding.root)

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): CandidatesViewHolder {
        val inflater = LayoutInflater.from(parent.context)
        val binding = DownloadCandidateItemBinding.inflate(inflater, parent, false)
        return CandidatesViewHolder(binding)
    }

    @SuppressLint("SetTextI18n")
    override fun onBindViewHolder(holder: CandidatesViewHolder, position: Int) {
        val formatEntity = formats[position]
        val candidate = formatEntity.format ?: "error"
        val ctx = holder.binding.root.context

        with(holder.binding) {
            val selected = selectedFormat.get()?.get(downloadCandidates.id)

            this.videoInfo = downloadCandidates
            this.downloadCandidate = candidate
            this.isCandidateSelected = candidate == selected
            this.tvTitle.text =
                makeShortFormatLabel(candidate, downloadCandidates.isDetectedBySuperX, ctx)

            this.listener = object : CandidateFormatListener {
                override fun onSelectFormat(videoInfo: VideoInfo, format: String) {
                    val currentPosition = holder.bindingAdapterPosition
                    if (currentPosition != RecyclerView.NO_POSITION) {
                        downloadDialogListener.onSelectFormat(videoInfo, format)
                        notifyDataSetChanged()
                    }
                }

                override fun onFormatUrlShare(videoInfo: VideoInfo, format: String): Boolean {
                    val currentPosition = holder.bindingAdapterPosition
                    return if (currentPosition != RecyclerView.NO_POSITION) {
                        downloadDialogListener.onFormatUrlShare(videoInfo, format)
                    } else {
                        false
                    }
                }
            }

            val unknownLabel = ctx.getString(R.string.format_unknown)
            val formatSize = if (formatEntity.fileSizeApproximate > 0) {
                FileUtil.getFileSizeReadable(formatEntity.fileSizeApproximate.toDouble())
            } else if (formatEntity.fileSize > 0) {
                FileUtil.getFileSizeReadable(formatEntity.fileSize.toDouble())
            } else {
                unknownLabel
            }
            val fileSizeLine = ctx.getString(R.string.format_file_size_label, formatSize)

            val durationLine = formatDuration(formatEntity.duration ?: 0)
            val details = listOf(
                ctx.getString(R.string.format_vcodec_label, formatEntity.vcodec ?: unknownLabel),
                ctx.getString(R.string.format_acodec_label, formatEntity.acodec ?: unknownLabel),
                fileSizeLine,
                formatEntity.formatNote,
                if (durationLine.isNotEmpty()) ctx.getString(R.string.format_duration_label, durationLine) else ""
            ).filter { it != null && it.isNotBlank() }.joinToString("\n")

            this.tvData.text = details

            this.executePendingBindings()
        }
    }

    override fun getItemCount(): Int = formats.size

    fun setData(formats: List<VideoFormatEntity>) {
        this.formats = formats
        notifyDataSetChanged()
    }

    private fun getShortenFormats(allFormats: List<VideoFormatEntity>): List<VideoFormatEntity> {
        val formatsMap = mutableMapOf<String, VideoFormatEntity>()
        for (format in allFormats) {
            formatsMap[format.format.toString()] = format
        }

        formatsMap.remove("")

        formatsMap.toSortedMap()

        return formatsMap.toSortedMap().values.toList().sortedBy { it.formatNote }
    }
}
