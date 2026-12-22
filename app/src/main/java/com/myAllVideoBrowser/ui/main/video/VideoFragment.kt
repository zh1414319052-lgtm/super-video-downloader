package com.myAllVideoBrowser.ui.main.video

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.os.Environment
import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.OptIn
import androidx.appcompat.widget.PopupMenu
import androidx.core.content.FileProvider
import androidx.core.net.toFile
import androidx.core.net.toUri
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.util.UnstableApi
import androidx.recyclerview.widget.LinearLayoutManager
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.myAllVideoBrowser.R
import com.myAllVideoBrowser.data.local.model.LocalVideo
import com.myAllVideoBrowser.databinding.FragmentVideoBinding
import com.myAllVideoBrowser.ui.component.adapter.VideoAdapter
import com.myAllVideoBrowser.ui.component.adapter.VideoListener
import com.myAllVideoBrowser.ui.component.dialog.PrivateVaultDialogHelper
import com.myAllVideoBrowser.ui.component.dialog.showRenameVideoDialog
import com.myAllVideoBrowser.ui.main.base.BaseFragment
import com.myAllVideoBrowser.ui.main.home.MainActivity
import com.myAllVideoBrowser.ui.main.player.VideoPlayerActivity
import com.myAllVideoBrowser.ui.main.player.VideoPlayerFragment
import com.myAllVideoBrowser.ui.main.progress.WrapContentLinearLayoutManager
import com.myAllVideoBrowser.ui.main.video.VideoViewModel.Companion.FILE_EXIST_ERROR_CODE
import com.myAllVideoBrowser.util.AppUtil
import com.myAllVideoBrowser.util.FileUtil
import com.myAllVideoBrowser.util.IntentUtil
import com.myAllVideoBrowser.util.PrivateVaultManager
import io.reactivex.rxjava3.android.schedulers.AndroidSchedulers
import io.reactivex.rxjava3.disposables.Disposable
import io.reactivex.rxjava3.schedulers.Schedulers
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject

class VideoFragment : BaseFragment() {

    companion object {
        fun newInstance() = VideoFragment()
    }

    private var disposable: Disposable? = null

    @Inject
    lateinit var viewModelFactory: ViewModelProvider.Factory

    @Inject
    lateinit var intentUtil: IntentUtil

    @Inject
    lateinit var fileUtil: FileUtil

    @Inject
    lateinit var appUtil: AppUtil

    @Inject
    lateinit var mainActivity: MainActivity

    @Inject
    lateinit var privateVaultManager: PrivateVaultManager

    private lateinit var dataBinding: FragmentVideoBinding

    private lateinit var videoViewModel: VideoViewModel

    private lateinit var videoAdapter: VideoAdapter

    private var backPressedCallback: OnBackPressedCallback? = null

    private var pendingSwitchToPrivateChip = false

    private val deviceCredentialLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            privateVaultManager.unlockByDeviceCredential()
            onVaultUnlockedUi()
        } else {
            pendingSwitchToPrivateChip = false
            restoreChipSelection()
        }
    }

    private val searchTextWatcher = object : TextWatcher {
        override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
        override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
            videoViewModel.setSearchQuery(s?.toString() ?: "")
            updateEmptyStateText()
        }
        override fun afterTextChanged(s: Editable?) {}
    }

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?
    ): View {
        videoViewModel = ViewModelProvider(this, viewModelFactory)[VideoViewModel::class.java]
        videoAdapter = VideoAdapter(emptyList(), videoListener, fileUtil)

        dataBinding = FragmentVideoBinding.inflate(inflater, container, false).apply {
            val managerL =
                WrapContentLinearLayoutManager(context, LinearLayoutManager.VERTICAL, false)

            this.lifecycleOwner = viewLifecycleOwner
            this.viewModel = videoViewModel
            this.mainViewModel = mainActivity.mainViewModel
            this.rvVideo.layoutManager = managerL
            this.rvVideo.adapter = videoAdapter
            this.rvVideo.isClickable = true
            this.clContent.isClickable = true
            this.isSelectionMode = false
            this.isAllSelected = false
        }

        videoViewModel.shareEvent.observe(viewLifecycleOwner) { uri ->
            intentUtil.shareVideo(requireContext(), uri)
        }

        setupToolbarActions()
        setupSearchAndFilterControls()
        setupSelectionControls()
        setupNavigationObservers()

        return dataBinding.root
    }

    private fun setupToolbarActions() {
        dataBinding.toolbar.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                R.id.action_sort_videos -> {
                    showSortDialog()
                    true
                }
                R.id.action_private_vault -> {
                    handleVaultToolbarClick()
                    true
                }
                else -> false
            }
        }
        updateVaultToolbarIcon()
    }

    private fun updateVaultToolbarIcon() {
        val lockItem = dataBinding.toolbar.menu.findItem(R.id.action_private_vault) ?: return
        if (!privateVaultManager.isLockEnabled()) {
            lockItem.setIcon(R.drawable.ic_lock_open_24px)
            lockItem.title = getString(R.string.private_vault_lock_title)
        } else if (privateVaultManager.isUnlocked()) {
            lockItem.setIcon(R.drawable.ic_lock_open_24px)
            lockItem.title = getString(R.string.private_vault_lock_now)
        } else {
            lockItem.setIcon(R.drawable.ic_lock_24px)
            lockItem.title = getString(R.string.private_vault_unlock_title)
        }
    }

    private fun handleVaultToolbarClick() {
        val ctx = context ?: return
        when {
            !privateVaultManager.isLockEnabled() -> {
                PrivateVaultDialogHelper.showSetPinDialog(ctx, privateVaultManager) {
                    updateVaultToolbarIcon()
                    videoViewModel.onVaultStateChanged()
                    updateEmptyStateText()
                }
            }
            privateVaultManager.isUnlocked() -> {
                privateVaultManager.lock()
                if (videoViewModel.filterType.value == VideoFilterType.PRIVATE) {
                    videoViewModel.setFilterType(VideoFilterType.ALL)
                    dataBinding.chipFilterAll.isChecked = true
                }
                videoViewModel.onVaultStateChanged()
                updateVaultToolbarIcon()
                updateEmptyStateText()
                Toast.makeText(ctx, R.string.private_vault_locked_toast, Toast.LENGTH_SHORT).show()
            }
            else -> {
                pendingSwitchToPrivateChip = false
                promptUnlockVault()
            }
        }
    }

    private fun promptUnlockVault() {
        val ctx = context ?: return
        PrivateVaultDialogHelper.showVerifyPinDialog(
            context = ctx,
            privateVaultManager = privateVaultManager,
            onDeviceCredentialRequested = {
                val intent = PrivateVaultDialogHelper.createDeviceCredentialIntent(ctx)
                if (intent != null) {
                    deviceCredentialLauncher.launch(intent)
                }
            },
            onVerified = {
                onVaultUnlockedUi()
            }
        )
    }

    private fun onVaultUnlockedUi() {
        if (pendingSwitchToPrivateChip) {
            pendingSwitchToPrivateChip = false
            videoViewModel.setFilterType(VideoFilterType.PRIVATE)
            dataBinding.chipFilterPrivate.isChecked = true
        }
        videoViewModel.onVaultStateChanged()
        updateVaultToolbarIcon()
        updateEmptyStateText()
        context?.let {
            Toast.makeText(it, R.string.private_vault_unlocked_toast, Toast.LENGTH_SHORT).show()
        }
    }

    private fun restoreChipSelection() {
        when (videoViewModel.filterType.value ?: VideoFilterType.ALL) {
            VideoFilterType.ALL -> dataBinding.chipFilterAll.isChecked = true
            VideoFilterType.VIDEO -> dataBinding.chipFilterVideo.isChecked = true
            VideoFilterType.AUDIO -> dataBinding.chipFilterAudio.isChecked = true
            VideoFilterType.PRIVATE -> dataBinding.chipFilterPrivate.isChecked = true
        }
    }

    private fun setupSearchAndFilterControls() {
        dataBinding.etVideoSearch.addTextChangedListener(searchTextWatcher)
        dataBinding.chipGroupFilter.setOnCheckedStateChangeListener { _, checkedIds ->
            val checkedId = checkedIds.firstOrNull() ?: return@setOnCheckedStateChangeListener
            when (checkedId) {
                R.id.chip_filter_all -> videoViewModel.setFilterType(VideoFilterType.ALL)
                R.id.chip_filter_video -> videoViewModel.setFilterType(VideoFilterType.VIDEO)
                R.id.chip_filter_audio -> videoViewModel.setFilterType(VideoFilterType.AUDIO)
                R.id.chip_filter_private -> {
                    if (privateVaultManager.isLockEnabled() && !privateVaultManager.isUnlocked()) {
                        pendingSwitchToPrivateChip = true
                        restoreChipSelection()
                        promptUnlockVault()
                    } else {
                        videoViewModel.setFilterType(VideoFilterType.PRIVATE)
                    }
                }
            }
            updateEmptyStateText()
        }
    }

    private fun showSortDialog() {
        val ctx = context ?: return
        val orders = arrayOf(
            VideoSortOrder.NEWEST,
            VideoSortOrder.NAME,
            VideoSortOrder.SIZE
        )
        val labels = arrayOf(
            getString(R.string.video_sort_newest),
            getString(R.string.video_sort_name),
            getString(R.string.video_sort_size)
        )
        val currentIdx = orders.indexOf(videoViewModel.sortOrder.value ?: VideoSortOrder.NEWEST)
            .coerceAtLeast(0)
        MaterialAlertDialogBuilder(ctx)
            .setTitle(R.string.video_sort_title)
            .setSingleChoiceItems(labels, currentIdx) { dialog, which ->
                videoViewModel.setSortOrder(orders[which])
                dialog.dismiss()
            }
            .setNegativeButton(R.string.all_text_cancel, null)
            .show()
    }

    private fun updateEmptyStateText() {
        val currentFilter = videoViewModel.filterType.value ?: VideoFilterType.ALL
        val hasQuery = videoViewModel.getSearchQuery().isNotEmpty()
        dataBinding.tvEmptyText.text = when {
            hasQuery -> getString(R.string.video_empty_search_result)
            currentFilter == VideoFilterType.PRIVATE &&
                privateVaultManager.isLockEnabled() && !privateVaultManager.isUnlocked() ->
                getString(R.string.private_vault_locked_hint)
            currentFilter != VideoFilterType.ALL -> getString(R.string.video_empty_filter_result)
            else -> getString(R.string.video_empty_message)
        }
    }

    private fun setupNavigationObservers() {
        mainActivity.mainViewModel.isBrowserCurrent.observe(viewLifecycleOwner) {
            if (videoAdapter.isSelectionMode) {
                exitSelectionMode()
            }
        }
        mainActivity.mainViewModel.currentItem.observe(viewLifecycleOwner) {
            if (videoAdapter.isSelectionMode) {
                exitSelectionMode()
            }
        }
        mainActivity.mainViewModel.openNavDrawerEvent.observe(viewLifecycleOwner) {
            if (videoAdapter.isSelectionMode) {
                exitSelectionMode()
            }
        }
    }

    override fun onDestroyView() {
        backPressedCallback?.remove()
        backPressedCallback = null

        disposable?.dispose()
        disposable = null

        dataBinding.let {
            it.etVideoSearch.removeTextChangedListener(searchTextWatcher)
            it.cbSelectAll.setOnClickListener(null)
            it.btnDeleteSelected.setOnClickListener(null)
            it.rvVideo.setOnClickListener(null)
            it.clContent.setOnClickListener(null)
            it.root.setOnClickListener(null)
        }
        super.onDestroyView()
    }

    private fun setupSelectionControls() {
        dataBinding.cbSelectAll.setOnClickListener {
            if (dataBinding.cbSelectAll.isChecked) {
                videoAdapter.selectAll()
            } else {
                videoAdapter.deselectAll()
            }
            updateSelectionState()
        }

        dataBinding.btnDeleteSelected.setOnClickListener {
            showDeleteConfirmationDialog {
                val selectedIds = videoAdapter.selectedItems.toList()
                val videosToDelete =
                    videoViewModel.localVideos.value?.filter { selectedIds.contains(it.id) }
                videosToDelete?.forEach { video ->
                    context?.let { videoViewModel.deleteVideo(it, video) }
                }
                exitSelectionMode()
            }
        }

        val exitSelectionClickListener = View.OnClickListener {
            if (videoAdapter.isSelectionMode) {
                exitSelectionMode()
            }
        }

        dataBinding.rvVideo.setOnClickListener(exitSelectionClickListener)
        dataBinding.clContent.setOnClickListener(exitSelectionClickListener)
        dataBinding.root.setOnClickListener(exitSelectionClickListener)

        backPressedCallback = object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (videoAdapter.isSelectionMode) {
                    exitSelectionMode()
                } else {
                    isEnabled = false
                    requireActivity().onBackPressedDispatcher.onBackPressed()
                }
            }
        }
        requireActivity().onBackPressedDispatcher.addCallback(
            viewLifecycleOwner,
            backPressedCallback!!
        )
    }

    private fun showDeleteConfirmationDialog(onConfirm: () -> Unit) {
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.delete)
            .setPositiveButton(R.string.delete) { _, _ -> onConfirm() }
            .setNegativeButton(R.string.all_text_cancel, null)
            .show()
    }

    private fun exitSelectionMode() {
        videoAdapter.isSelectionMode = false
        videoAdapter.deselectAll()
        dataBinding.isSelectionMode = false
        dataBinding.isAllSelected = false
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        handleUIEvents()
        handleIfStartedFromNotification()
    }

    override fun onStart() {
        super.onStart()
        updateVaultToolbarIcon()
        if (videoViewModel.filterType.value == VideoFilterType.PRIVATE &&
            privateVaultManager.isLockEnabled() && !privateVaultManager.isUnlocked()
        ) {
            videoViewModel.setFilterType(VideoFilterType.ALL)
            dataBinding.chipFilterAll.isChecked = true
        }
        videoViewModel.onVaultStateChanged()
        updateEmptyStateText()
        videoViewModel.start()
    }

    override fun onStop() {
        videoViewModel.stop()
        super.onStop()
    }

    private fun handleUIEvents() {
        videoViewModel.apply {
            renameErrorEvent.observe(viewLifecycleOwner) { errorCode ->
                val errorMessage =
                    if (errorCode == FILE_EXIST_ERROR_CODE) R.string.video_rename_exist else R.string.video_rename_invalid
                activity?.runOnUiThread {
                    Toast.makeText(context, context?.getString(errorMessage), Toast.LENGTH_SHORT)
                        .show()
                }
            }
            extractAudioEvent.observe(viewLifecycleOwner) { (success, fileName) ->
                val ctx = context ?: return@observe
                val msg = if (success) {
                    ctx.getString(R.string.extract_audio_success, fileName)
                } else {
                    ctx.getString(R.string.extract_audio_failed)
                }
                Toast.makeText(ctx, msg, Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun handleIfStartedFromNotification() {
        mainActivity.mainViewModel.openDownloadedVideoEvent.observe(viewLifecycleOwner) { downloadFilename ->
            if (videoAdapter.isSelectionMode) {
                exitSelectionMode()
            }
            disposable?.dispose()
            disposable = null
            disposable =
                videoViewModel.findVideoByName(downloadFilename).subscribeOn(Schedulers.io())
                    .observeOn(AndroidSchedulers.mainThread()).subscribe({ video ->
                        if (isAdded) {
                            startVideo(video)
                        }
                    }, { error ->
                        com.myAllVideoBrowser.util.AppLogger.e("findVideoByName failed: ${error.message}")
                    })
        }
    }

    private val videoListener = object : VideoListener {
        override fun onItemClicked(localVideo: LocalVideo) {
            if (videoAdapter.isSelectionMode) {
                videoAdapter.toggleSelection(localVideo.id)
                updateSelectionState()
            } else {
                startVideo(localVideo)
            }
        }

        override fun onMenuClicked(view: View, localVideo: LocalVideo) {
            showPopupMenu(view, localVideo)
        }

        override fun onItemLongClicked(localVideo: LocalVideo) {
            if (!videoAdapter.isSelectionMode) {
                videoAdapter.isSelectionMode = true
                videoAdapter.toggleSelection(localVideo.id)
                dataBinding.isSelectionMode = true
                updateSelectionState()
            }
        }

        override fun onItemSelected(localVideo: LocalVideo, isSelected: Boolean) {
            videoAdapter.toggleSelection(localVideo.id)
            updateSelectionState()
        }
    }

    private fun updateSelectionState() {
        val totalItems = videoViewModel.localVideos.value?.size ?: 0
        val selectedCount = videoAdapter.selectedItems.size
        dataBinding.isAllSelected = totalItems > 0 && selectedCount == totalItems
    }

    private fun showPopupMenu(view: View, video: LocalVideo) {
        val popupMenu = PopupMenu(view.context, view)

        popupMenu.menuInflater.inflate(R.menu.menu_video, popupMenu.menu)
        popupMenu.setForceShowIcon(true)
        val isInHiddenFolder = isVideoInHiddenFolderFolder(video)
        popupMenu.menu.findItem(R.id.item_move_to_downloads)?.isVisible = isInHiddenFolder
        popupMenu.menu.findItem(R.id.item_move_to_private)?.isVisible = !isInHiddenFolder
        popupMenu.menu.findItem(R.id.item_extract_audio)?.isVisible = !video.isAudio
        popupMenu.show()

        popupMenu.setOnMenuItemClickListener { arg0 ->
            when (arg0.itemId) {
                R.id.item_rename -> {
                    showRenameVideoDialog(
                        view.context, appUtil, video.name
                    ) { v ->
                        with(v as EditText) {
                            val newName = v.text.toString().trim()
                            videoViewModel.renameVideo(
                                v.context, video.uri, newName
                            )
                        }
                    }
                    true
                }

                R.id.item_open_with -> {
                    startVideoWith(video)
                    true
                }

                R.id.item_delete -> {
                    showDeleteConfirmationDialog {
                        context?.let { videoViewModel.deleteVideo(it, video) }
                    }
                    true
                }

                R.id.item_share -> {
                    videoViewModel.shareEvent.value = video.uri
                    true
                }

                R.id.item_extract_audio -> {
                    context?.let { ctx ->
                        Toast.makeText(ctx, R.string.extract_audio_started, Toast.LENGTH_SHORT).show()
                        videoViewModel.extractAudioToMp3(ctx, video)
                    }
                    true
                }

                R.id.item_open_in_folder -> {
                    true
                }

                R.id.item_move_to_downloads -> {
                    val targetDir =
                        Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                    val target = File(targetDir, video.name)

                    if (target.exists()) {
                        Toast.makeText(
                            requireContext(),
                            R.string.filename_already_exists,
                            Toast.LENGTH_SHORT
                        ).show()
                        return@setOnMenuItemClickListener true
                    }

                    viewLifecycleOwner.lifecycleScope.launch(Dispatchers.IO) {
                        videoViewModel.setLoading(true)
                        try {
                            val isSuccess =
                                fileUtil.moveMedia(requireContext(), video.uri, target.toUri())
                            if (isSuccess) {
                                videoViewModel.refreshNow()
                            }
                            withContext(Dispatchers.Main) {
                                val msg =
                                    if (isSuccess) R.string.media_move_success else R.string.media_move_error
                                context?.let { ctx ->
                                    Toast.makeText(ctx, msg, Toast.LENGTH_SHORT).show()
                                }
                            }
                        } catch (_: Throwable) {
                            withContext(Dispatchers.Main) {
                                context?.let { ctx ->
                                    Toast.makeText(
                                        ctx,
                                        R.string.media_move_error,
                                        Toast.LENGTH_SHORT
                                    ).show()
                                }
                            }
                        } finally {
                            videoViewModel.setLoading(false)
                        }
                    }
                    true
                }

                R.id.item_move_to_private -> {
                    val targetDir = File(requireContext().filesDir, FileUtil.FOLDER_NAME)
                    if (!targetDir.exists()) {
                        targetDir.mkdirs()
                    }
                    val target = File(targetDir, video.name)

                    if (target.exists()) {
                        Toast.makeText(
                            requireContext(),
                            R.string.filename_already_exists,
                            Toast.LENGTH_SHORT
                        ).show()
                        return@setOnMenuItemClickListener true
                    }

                    viewLifecycleOwner.lifecycleScope.launch(Dispatchers.IO) {
                        videoViewModel.setLoading(true)
                        try {
                            val isSuccess =
                                fileUtil.moveMedia(requireContext(), video.uri, target.toUri())
                            if (isSuccess) {
                                videoViewModel.refreshNow()
                            }
                            withContext(Dispatchers.Main) {
                                val msg =
                                    if (isSuccess) R.string.media_move_success else R.string.media_move_error
                                context?.let { ctx ->
                                    Toast.makeText(ctx, msg, Toast.LENGTH_SHORT).show()
                                }
                            }
                        } catch (_: Throwable) {
                            withContext(Dispatchers.Main) {
                                context?.let { ctx ->
                                    Toast.makeText(
                                        ctx,
                                        R.string.media_move_error,
                                        Toast.LENGTH_SHORT
                                    ).show()
                                }
                            }
                        } finally {
                            videoViewModel.setLoading(false)
                        }
                    }
                    true
                }

                else -> false
            }
        }
    }

    @OptIn(UnstableApi::class)
    private fun startVideo(localVideo: LocalVideo) {
        startActivity(
            Intent(
                requireContext(), VideoPlayerActivity::class.java
            ).apply {
                putExtra(VideoPlayerFragment.VIDEO_NAME, localVideo.name)
                putExtra(
                    VideoPlayerFragment.VIDEO_URL, localVideo.uri.toString()
                )
            })
    }

    private fun isVideoInHiddenFolderFolder(video: LocalVideo): Boolean {
        if (video.uri.scheme != "file") {
            return false
        }

        return try {
            val downloadsDir =
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
            val videoParentDir = video.uri.toFile().parentFile
            videoParentDir != null && videoParentDir.absolutePath != downloadsDir.absolutePath
        } catch (_: Throwable) {
            false
        }
    }

    private fun startVideoWith(localVideo: LocalVideo) {
        val ctx = context ?: return
        try {
            val mimeType = fileUtil.getMimeTypeForUri(ctx, localVideo.uri)
            val intent = Intent(Intent.ACTION_VIEW)
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            val fileSupported = fileUtil.isFileApiSupportedByUri(ctx, localVideo.uri)
            if (fileSupported && localVideo.uri.scheme == "file") {
                val videoUri = try {
                    FileProvider.getUriForFile(
                        ctx,
                        ctx.applicationContext.packageName + ".provider",
                        localVideo.uri.toFile()
                    )
                } catch (_: Throwable) {
                    localVideo.uri
                }
                intent.setDataAndType(videoUri, mimeType)
            } else {
                intent.setDataAndType(localVideo.uri, mimeType)
            }
            ctx.startActivity(intent)
        } catch (_: Throwable) {
            Toast.makeText(ctx, R.string.video_share_message, Toast.LENGTH_SHORT).show()
        }
    }
}
