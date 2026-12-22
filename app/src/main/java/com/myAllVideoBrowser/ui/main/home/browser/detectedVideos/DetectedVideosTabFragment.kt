package com.myAllVideoBrowser.ui.main.home.browser.detectedVideos

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.activity.addCallback
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.recyclerview.widget.LinearLayoutManager
import com.myAllVideoBrowser.R
import com.myAllVideoBrowser.databinding.FragmentDetectedVideosTabBinding
import com.myAllVideoBrowser.ui.component.adapter.DownloadTabListener
import com.myAllVideoBrowser.ui.component.adapter.VideoInfoAdapter
import com.myAllVideoBrowser.ui.main.base.BaseFragment
import com.myAllVideoBrowser.ui.main.home.MainActivity
import com.myAllVideoBrowser.ui.main.progress.WrapContentLinearLayoutManager
import com.myAllVideoBrowser.util.AppUtil
import com.myAllVideoBrowser.util.get
import java.util.Locale
import javax.inject.Inject

class DetectedVideosTabFragment : BaseFragment() {
    var detectedVideosTabViewModel: VideoDetectionTabViewModel? = null
    var candidateFormatListener: DownloadTabListener? = null

    @Inject
    lateinit var mainActivity: MainActivity

    @Inject
    lateinit var appUtil: AppUtil

    private lateinit var binding: FragmentDetectedVideosTabBinding

    private lateinit var layoutMngr: WrapContentLinearLayoutManager

    private var videoInfoAdapter: VideoInfoAdapter? = null

    companion object {
        fun newInstance() = DetectedVideosTabFragment()
    }

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?
    ): View {
        if (detectedVideosTabViewModel == null || candidateFormatListener == null) {
            Toast.makeText(context, R.string.something_went_wrong_retry, Toast.LENGTH_SHORT).show()
            parentFragmentManager.popBackStack()
            return View(context)
        }

        val vm = detectedVideosTabViewModel!!
        val listener = candidateFormatListener!!

        val adapter = VideoInfoAdapter(
            vm.detectedVideosList.get()?.toList() ?: emptyList(),
            vm,
            listener,
            appUtil
        ) { selectedCount ->
            updateBatchControls(selectedCount)
        }
        videoInfoAdapter = adapter

        layoutMngr = WrapContentLinearLayoutManager(context, LinearLayoutManager.VERTICAL, false)

        binding = FragmentDetectedVideosTabBinding.inflate(inflater, container, false).apply {
            lifecycleOwner = viewLifecycleOwner
            val url = vm.webTabModel?.tabUrlInput?.get()
            title.text = if (!url.isNullOrEmpty()) {
                getString(R.string.found_videos_from, url).split("?").firstOrNull()
            } else {
                getString(R.string.title_video)
            }

            viewModel = vm
            videoInfoList.layoutManager = layoutMngr
            videoInfoList.isNestedScrollingEnabled = true
            videoInfoList.adapter = adapter
            dialogListener = listener

            cbSelectAllDetected.setOnClickListener {
                if (cbSelectAllDetected.isChecked) {
                    adapter.selectAll()
                } else {
                    adapter.clearSelection()
                }
            }

            btnBatchDownload.setOnClickListener {
                val selected = adapter.getSelectedVideosInOrder()
                if (selected.isEmpty()) return@setOnClickListener
                val autoNumber = switchAutoNumber.isChecked && selected.size > 1
                val formatsMap = vm.selectedFormats.get() ?: emptyMap()
                val titlesMap = vm.formatsTitles.get() ?: emptyMap()

                val batchItems = selected.mapIndexed { idx, info ->
                    val chosenFormat = formatsMap[info.id]
                        ?: info.formats.allFormats().lastOrNull()?.format
                        ?: ""
                    val rawTitle = titlesMap[info.id]?.takeIf { it.isNotBlank() } ?: info.title
                    val finalTitle = if (autoNumber) {
                        String.format(Locale.US, "%02d_%s", idx + 1, rawTitle)
                    } else {
                        rawTitle
                    }
                    Triple(info, chosenFormat, finalTitle)
                }
                listener.onBatchDownloadVideos(batchItems)
                adapter.clearSelection()
            }

            ViewCompat.setOnApplyWindowInsetsListener(this.root) { v, insets ->
                val systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
                v.setPadding(systemBars.left, systemBars.top, systemBars.right, 0)
                this.bottomBar.setPadding(0, 0, 0, systemBars.bottom)
                insets
            }
        }

        vm.detectedVideosList.observe(viewLifecycleOwner) { list ->
            val count = list?.size ?: 0
            binding.batchBarCard.visibility = if (count > 0) View.VISIBLE else View.GONE
            updateBatchControls(videoInfoAdapter?.getSelectedCount() ?: 0)
        }

        requireActivity().onBackPressedDispatcher.addCallback(viewLifecycleOwner) {
            parentFragmentManager.popBackStack()
        }

        return binding.root
    }

    private fun updateBatchControls(selectedCount: Int) {
        if (!::binding.isInitialized) return
        val adapter = videoInfoAdapter
        binding.cbSelectAllDetected.isChecked = adapter?.isAllSelected() == true
        binding.btnBatchDownload.isEnabled = selectedCount > 0
        binding.btnBatchDownload.text = if (selectedCount > 0) {
            getString(R.string.batch_download_selected_count, selectedCount)
        } else {
            getString(R.string.batch_download_selected)
        }
    }
}
