package com.myAllVideoBrowser.ui.main.settings

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.activity.addCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.databinding.Observable
import androidx.lifecycle.ViewModelProvider
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.slider.Slider
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import com.myAllVideoBrowser.R
import com.myAllVideoBrowser.data.local.room.entity.HistoryItem
import com.myAllVideoBrowser.data.local.room.entity.PageInfo
import com.myAllVideoBrowser.databinding.FragmentSettingsBinding
import com.myAllVideoBrowser.ui.component.dialog.PrivateVaultDialogHelper
import com.myAllVideoBrowser.ui.main.base.BaseFragment
import com.myAllVideoBrowser.ui.main.home.MainActivity
import com.myAllVideoBrowser.ui.main.settings.adblock.AdBlockSettingsFragment
import com.myAllVideoBrowser.updates.HaokeUpdateController
import com.myAllVideoBrowser.util.FileUtil
import com.myAllVideoBrowser.util.IntentUtil
import com.myAllVideoBrowser.util.PrivateVaultManager
import com.myAllVideoBrowser.util.SystemUtil
import com.myAllVideoBrowser.util.UserAgentPreset
import com.myAllVideoBrowser.util.get
import javax.inject.Inject

class SettingsFragment : BaseFragment() {

    companion object {
        fun newInstance() = SettingsFragment()
        private const val ABSOLUTE_MAX_THREADS = 16
    }

    @Inject
    lateinit var fileUtil: FileUtil

    @Inject
    lateinit var intentUtil: IntentUtil

    @Inject
    lateinit var systemUtil: SystemUtil

    @Inject
    lateinit var mainActivity: MainActivity

    @Inject
    lateinit var viewModelFactory: ViewModelProvider.Factory

    @Inject
    lateinit var privateVaultManager: PrivateVaultManager

    private lateinit var dataBinding: FragmentSettingsBinding
    private lateinit var settingsViewModel: SettingsViewModel

    private var lastObservedExperimentalDetection: Boolean? = null

    private val pickHistoryFileLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            result.data?.data?.let { uri ->
                context?.let { ctx ->
                    settingsViewModel.importHistoryFromUri(ctx, uri)
                }
            }
        }
    }

    private val pickBookmarksFileLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            result.data?.data?.let { uri ->
                context?.let { ctx ->
                    settingsViewModel.importBookmarksFromUri(ctx, uri)
                }
            }
        }
    }

    private val pickMediaFileLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            result.data?.data?.let { uri ->
                context?.let { ctx ->
                    settingsViewModel.importMedia(ctx, uri)
                }
            }
        }
    }

    private var lastSavedRegularThreadsCount = -1

    private val regularThreadsListener = Slider.OnChangeListener { _, value, fromUser ->
        if (fromUser) {
            val progress = value.toInt()
            settingsViewModel.setRegularThreadsCount(progress)

            if (lastSavedRegularThreadsCount == 1 && progress > 1) {
                context?.let { showDownloadWarningDialog(it) }
            }
            lastSavedRegularThreadsCount = progress
        }
    }

    private val m3u8ThreadsListener = Slider.OnChangeListener { _, value, fromUser ->
        if (fromUser) {
            settingsViewModel.setM3u8ThreadsCount(value.toInt())
        }
    }

    private val adsTresholdListener = Slider.OnChangeListener { _, value, fromUser ->
        if (fromUser) {
            settingsViewModel.setVideoDetectionTreshold(value.toInt())
        }
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        settingsViewModel = mainActivity.settingsViewModel
        dataBinding = FragmentSettingsBinding.inflate(inflater, container, false)
        dataBinding.viewModel = settingsViewModel
        dataBinding.lifecycleOwner = viewLifecycleOwner

        dataBinding.seekBarAdsTreshold.setLabelFormatter { value: Float ->
            val readableSize = FileUtil.getFileSizeReadable(value.toDouble())
            return@setLabelFormatter readableSize
        }

        ViewCompat.setOnApplyWindowInsetsListener(dataBinding.root) { v, insets ->
            val systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(systemBars.left, systemBars.top, systemBars.right, 0)

            dataBinding.bottomBar.setPadding(0, 0, 0, systemBars.bottom)
            insets
        }

        return dataBinding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        setupSliderListeners()
        setupTextUpdateCallbacks()
        setupHelpButtons()
        setupExperimentalDetectionListener()
        setupUserAgentAndVaultSettings()
        handleUIEvents()

        requireActivity().onBackPressedDispatcher.addCallback(viewLifecycleOwner) {
            parentFragmentManager.popBackStack()
        }

        dataBinding.toolbar.setNavigationOnClickListener {
            parentFragmentManager.popBackStack()
        }

        settingsViewModel.start()

        val coreCount = Runtime.getRuntime().availableProcessors()
        val maxThreads = coreCount.coerceIn(1, ABSOLUTE_MAX_THREADS)
        val sliderMax = maxThreads.coerceAtLeast(2).toFloat()

        dataBinding.seekBarRegular.valueTo = sliderMax
        dataBinding.seekBarM3u8.valueTo = sliderMax
        dataBinding.seekBarRegular.isEnabled = maxThreads > 1
        dataBinding.seekBarM3u8.isEnabled = maxThreads > 1

        lastSavedRegularThreadsCount = settingsViewModel.regularThreadsCount.get()
        dataBinding.seekBarRegular.value =
            lastSavedRegularThreadsCount.coerceIn(1, maxThreads).toFloat()
        dataBinding.seekBarM3u8.value =
            settingsViewModel.m3u8ThreadsCount.get().coerceIn(1, maxThreads).toFloat()
        dataBinding.seekBarAdsTreshold.value =
            settingsViewModel.videoDetectionTreshold.get().toFloat().coerceIn(0f, 52428800f)
    }

    override fun onDestroyView() {
        hideImportProgressDialog()
        importProgressDialog = null

        settingsViewModel.stop()

        dataBinding.seekBarRegular.removeOnChangeListener(regularThreadsListener)
        dataBinding.seekBarM3u8.removeOnChangeListener(m3u8ThreadsListener)
        dataBinding.seekBarAdsTreshold.removeOnChangeListener(adsTresholdListener)

        super.onDestroyView()
    }

    private fun setupSliderListeners() {
        dataBinding.seekBarRegular.addOnChangeListener(regularThreadsListener)
        dataBinding.seekBarM3u8.addOnChangeListener(m3u8ThreadsListener)
        dataBinding.seekBarAdsTreshold.addOnChangeListener(adsTresholdListener)
    }

    private fun openFilePicker(
        launcher: androidx.activity.result.ActivityResultLauncher<Intent>,
        errorResId: Int,
        mimeTypes: Array<String> = arrayOf("application/json", "text/plain", "application/octet-stream", "*/*")
    ) {
        val openDocumentIntent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
            putExtra(Intent.EXTRA_MIME_TYPES, mimeTypes)
        }
        try {
            launcher.launch(openDocumentIntent)
        } catch (_: Exception) {
            val getContentIntent = Intent(Intent.ACTION_GET_CONTENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "*/*"
                putExtra(Intent.EXTRA_MIME_TYPES, mimeTypes)
            }
            try {
                launcher.launch(getContentIntent)
            } catch (_: Exception) {
                Toast.makeText(context, errorResId, Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun handleUIEvents() {
        settingsViewModel.clearCookiesEvent.observe(viewLifecycleOwner) {
            systemUtil.clearCookies(context)
        }
        settingsViewModel.exportHistoryEvent.observe(viewLifecycleOwner) { success ->
            val msg = if (success == true) {
                R.string.history_exported_success
            } else {
                R.string.history_exported_error
            }
            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
        }
        settingsViewModel.openImportHistoryEvent.observe(viewLifecycleOwner) {
            openFilePicker(pickHistoryFileLauncher, R.string.history_imported_error)
        }
        settingsViewModel.importHistoryEvent.observe(viewLifecycleOwner) { success ->
            val msg = if (success == true) {
                mainActivity.historyViewModel.loadHistory()
                R.string.history_imported_success
            } else {
                R.string.history_imported_error
            }
            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
        }
        settingsViewModel.exportBookmarksEvent.observe(viewLifecycleOwner) { success ->
            val msg = if (success == true) {
                R.string.bookmarks_exported_success
            } else {
                R.string.bookmarks_exported_error
            }
            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
        }
        settingsViewModel.openImportBookmarksEvent.observe(viewLifecycleOwner) {
            openFilePicker(pickBookmarksFileLauncher, R.string.bookmarks_imported_error)
        }
        settingsViewModel.importBookmarksEvent.observe(viewLifecycleOwner) { success ->
            val msg = if (success == true) {
                mainActivity.mainViewModel.loadBookmarks()
                R.string.bookmarks_imported_success
            } else {
                R.string.bookmarks_imported_error
            }
            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
        }
        settingsViewModel.isImportingMedia.observe(viewLifecycleOwner) { isImporting ->
            if (isImporting == true) {
                showImportProgressDialog()
            } else {
                hideImportProgressDialog()
            }
        }
        settingsViewModel.openImportMediaEvent.observe(viewLifecycleOwner) {
            openFilePicker(
                pickMediaFileLauncher,
                R.string.media_imported_error,
                arrayOf("video/*", "audio/*", "*/*")
            )
        }
        settingsViewModel.importMediaEvent.observe(viewLifecycleOwner) { success ->
            val msg = if (success == true) {
                R.string.media_imported_success
            } else {
                R.string.media_imported_error
            }
            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
        }
        settingsViewModel.openVideoFolderEvent.observe(viewLifecycleOwner) {
            intentUtil.openVideoFolder(context, fileUtil.folderDir.path)
        }
        settingsViewModel.openAdBlockSettingsEvent.observe(viewLifecycleOwner) {
            parentFragmentManager.beginTransaction()
                .replace(R.id.fragment_container_view, AdBlockSettingsFragment.newInstance())
                .addToBackStack(null)
                .commit()
        }
    }

    private fun setupTextUpdateCallbacks() {
        settingsViewModel.videoDetectionTreshold.observe(viewLifecycleOwner) { currentTreshold ->
            if (!isAdded) {
                return@observe
            }
            val readableSize = FileUtil.getFileSizeReadable((currentTreshold ?: 0).toDouble())
            val readableText = getString(R.string.ads_detection_treshold) + " $readableSize"
            dataBinding.adsTresholdText.text = readableText
        }
    }

    private var importProgressDialog: androidx.appcompat.app.AlertDialog? = null

    private fun showImportProgressDialog() {
        if (!isAdded) return
        if (importProgressDialog == null) {
            val padding = (16 * resources.displayMetrics.density).toInt()
            val layout = android.widget.LinearLayout(context).apply {
                orientation = android.widget.LinearLayout.HORIZONTAL
                setPadding(padding * 2, padding, padding * 2, padding)
                gravity = android.view.Gravity.CENTER_VERTICAL
            }
            val progressBar = com.google.android.material.progressindicator.CircularProgressIndicator(requireContext()).apply {
                isIndeterminate = true
            }
            val textView = com.google.android.material.textview.MaterialTextView(requireContext()).apply {
                text = getString(R.string.importing_media_file)
                setPadding(padding, 0, 0, 0)
                setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodyLarge)
            }
            layout.addView(progressBar)
            layout.addView(textView)

            importProgressDialog = MaterialAlertDialogBuilder(requireContext())
                .setView(layout)
                .setCancelable(false)
                .create()
        }
        importProgressDialog?.show()
    }

    private fun hideImportProgressDialog() {
        importProgressDialog?.dismiss()
    }

    private fun showDownloadWarningDialog(context: Context) {
        MaterialAlertDialogBuilder(context)
            .setTitle(R.string.download_warning_title)
            .setMessage(R.string.download_warning_message)
            .setPositiveButton(R.string.ok) { dialog, _ ->
                dialog.dismiss()
            }
            .show()
    }

    private fun showExplanationDialog(titleResId: Int, messageResId: Int) {
        context?.let { ctx ->
            MaterialAlertDialogBuilder(ctx)
                .setTitle(titleResId)
                .setMessage(messageResId)
                .setPositiveButton(R.string.ok) { dialog, _ ->
                    dialog.dismiss()
                }
                .show()
        }
    }

    private fun setupHelpButtons() {
        dataBinding.btnHelpAskRedirection.setOnClickListener {
            showExplanationDialog(
                R.string.ask_redirection_title,
                R.string.setting_explanation_ask_redirection
            )
        }
        dataBinding.btnHelpInterruptIntercepted.setOnClickListener {
            showExplanationDialog(
                R.string.is_interrupt_intrecepted_resources,
                R.string.setting_explanation_interrupt_intercepted
            )
        }
        dataBinding.btnHelpShowVideoAlert.setOnClickListener {
            showExplanationDialog(
                R.string.show_video_found_alert,
                R.string.setting_explanation_show_video_alert
            )
        }
        dataBinding.btnHelpShowActionButton.setOnClickListener {
            showExplanationDialog(
                R.string.show_action_button,
                R.string.setting_explanation_show_action_button
            )
        }
        dataBinding.btnHelpFindVideosByUrl.setOnClickListener {
            showExplanationDialog(
                R.string.find_videos_by_url,
                R.string.setting_explanation_find_videos_by_url
            )
        }
        dataBinding.btnHelpCheckEveryMp4.setOnClickListener {
            showExplanationDialog(
                R.string.check_every_request_on_video_mp4,
                R.string.setting_explanation_check_every_mp4
            )
        }
        dataBinding.btnHelpCheckEveryM3u8.setOnClickListener {
            showExplanationDialog(
                R.string.check_every_request_on_video_m3u8,
                R.string.setting_explanation_check_every_m3u8
            )
        }
        dataBinding.btnHelpCheckEveryAudio.setOnClickListener {
            showExplanationDialog(
                R.string.check_every_request_on_audio,
                R.string.setting_explanation_check_every_audio
            )
        }
        dataBinding.btnHelpForceStreamDetection.setOnClickListener {
            showExplanationDialog(
                R.string.force_stream_detection,
                R.string.setting_explanation_force_stream_detection
            )
        }
        dataBinding.btnHelpUseLegacyM3u8Detection.setOnClickListener {
            showExplanationDialog(
                R.string.use_legacy_m3u8_detection,
                R.string.setting_explanation_use_legacy_m3u8_detection
            )
        }
        dataBinding.btnHelpUseExperimentalDetection.setOnClickListener {
            showExplanationDialog(
                R.string.use_experimental_detection,
                R.string.setting_explanation_use_experimental_detection
            )
        }
        dataBinding.btnHelpAdblockSettings.setOnClickListener {
            showExplanationDialog(
                R.string.adblock_lists_title,
                R.string.setting_explanation_adblock_settings
            )
        }
        dataBinding.btnHelpAdsTreshold.setOnClickListener {
            showExplanationDialog(
                R.string.ads_detection_treshold,
                R.string.setting_explanation_ads_treshold
            )
        }
        dataBinding.btnHelpDownloadSubtitles.setOnClickListener {
            showExplanationDialog(
                R.string.download_subtitles,
                R.string.setting_explanation_download_subtitles
            )
        }
        dataBinding.btnHelpForceStreamDownloading.setOnClickListener {
            showExplanationDialog(
                R.string.force_stream_downloading,
                R.string.setting_explanation_force_stream_downloading
            )
        }
        dataBinding.btnHelpAlwaysRemuxRegular.setOnClickListener {
            showExplanationDialog(
                R.string.is_always_remux_regular_downloads,
                R.string.setting_explanation_always_remux_regular
            )
        }
        dataBinding.btnHelpRemuxOnlyLive.setOnClickListener {
            showExplanationDialog(
                R.string.is_remux_only_live_regular_downloads,
                R.string.setting_explanation_remux_only_live
            )
        }
        dataBinding.btnHelpRegularThreads.setOnClickListener {
            showExplanationDialog(
                R.string.regular_threads_count,
                R.string.setting_explanation_regular_threads
            )
        }
        dataBinding.btnHelpM3u8Threads.setOnClickListener {
            showExplanationDialog(
                R.string.m3u8_threads_count,
                R.string.setting_explanation_m3u8_threads
            )
        }
        dataBinding.btnHelpDownloadsLocation.setOnClickListener {
            showExplanationDialog(
                R.string.downloads_location,
                R.string.setting_explanation_downloads_location
            )
        }
    }

    private fun setupExperimentalDetectionListener() {
        settingsViewModel.isUseExperimentalDetection.observe(viewLifecycleOwner) { isChecked ->
            if (lastObservedExperimentalDetection != null && lastObservedExperimentalDetection == false && isChecked == true) {
                showExplanationDialog(
                    R.string.use_experimental_detection,
                    R.string.reopen_browser_tab_notice
                )
            }
            lastObservedExperimentalDetection = isChecked
        }
    }

    private fun setupUserAgentAndVaultSettings() {
        settingsViewModel.userAgentPreset.observe(viewLifecycleOwner) { preset ->
            updateUserAgentSummary(preset ?: UserAgentPreset.DEFAULT, settingsViewModel.customUserAgent.value ?: "")
        }
        settingsViewModel.customUserAgent.observe(viewLifecycleOwner) { custom ->
            updateUserAgentSummary(settingsViewModel.userAgentPreset.value ?: UserAgentPreset.DEFAULT, custom ?: "")
        }
        dataBinding.layoutBrowserUserAgent.setOnClickListener {
            showUserAgentSelectorDialog()
        }

        updatePrivateVaultSummary()
        dataBinding.layoutPrivateVaultLock.setOnClickListener {
            handlePrivateVaultSettingClick()
        }
        dataBinding.layoutCheckHaokeUpdate.setOnClickListener {
            HaokeUpdateController.checkManually(mainActivity)
        }
    }

    private fun updateUserAgentSummary(preset: UserAgentPreset, customUa: String) {
        if (!isAdded) return
        dataBinding.tvUserAgentSummary.text = when (preset) {
            UserAgentPreset.DEFAULT -> getString(R.string.ua_preset_default)
            UserAgentPreset.ANDROID_CHROME -> getString(R.string.ua_preset_android_chrome)
            UserAgentPreset.IOS_SAFARI -> getString(R.string.ua_preset_ios_safari)
            UserAgentPreset.DESKTOP_CHROME -> getString(R.string.ua_preset_desktop_chrome)
            UserAgentPreset.CUSTOM -> {
                if (customUa.isNotBlank()) customUa
                else getString(R.string.ua_preset_custom)
            }
        }
    }

    private fun showUserAgentSelectorDialog() {
        val ctx = context ?: return
        val presets = arrayOf(
            UserAgentPreset.DEFAULT,
            UserAgentPreset.ANDROID_CHROME,
            UserAgentPreset.IOS_SAFARI,
            UserAgentPreset.DESKTOP_CHROME,
            UserAgentPreset.CUSTOM
        )
        val labels = arrayOf(
            getString(R.string.ua_preset_default),
            getString(R.string.ua_preset_android_chrome),
            getString(R.string.ua_preset_ios_safari),
            getString(R.string.ua_preset_desktop_chrome),
            getString(R.string.ua_preset_custom)
        )
        val currentIdx = presets.indexOf(settingsViewModel.userAgentPreset.value ?: UserAgentPreset.DEFAULT)
            .coerceAtLeast(0)

        MaterialAlertDialogBuilder(ctx)
            .setTitle(R.string.settings_browser_ua_title)
            .setSingleChoiceItems(labels, currentIdx) { dialog, which ->
                val chosen = presets[which]
                dialog.dismiss()
                if (chosen == UserAgentPreset.CUSTOM) {
                    showCustomUserAgentInputDialog()
                } else {
                    settingsViewModel.setUserAgentConfig(chosen)
                    Toast.makeText(ctx, R.string.settings_browser_ua_saved, Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton(R.string.all_text_cancel, null)
            .show()
    }

    private fun showCustomUserAgentInputDialog() {
        val ctx = context ?: return
        val density = ctx.resources.displayMetrics.density
        val pad = (16 * density).toInt()
        val container = android.widget.LinearLayout(ctx).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            setPadding(pad, (8 * density).toInt(), pad, 0)
        }
        val til = com.google.android.material.textfield.TextInputLayout(ctx).apply {
            hint = getString(R.string.settings_browser_ua_custom_hint)
            boxBackgroundMode = com.google.android.material.textfield.TextInputLayout.BOX_BACKGROUND_OUTLINE
        }
        val et = com.google.android.material.textfield.TextInputEditText(til.context).apply {
            setText(settingsViewModel.customUserAgent.value ?: "")
            maxLines = 4
        }
        til.addView(et)
        container.addView(til)

        MaterialAlertDialogBuilder(ctx)
            .setTitle(R.string.ua_preset_custom)
            .setView(container)
            .setPositiveButton(R.string.ok) { dialog, _ ->
                val input = et.text?.toString()?.trim() ?: ""
                if (input.isNotEmpty()) {
                    settingsViewModel.setUserAgentConfig(UserAgentPreset.CUSTOM, input)
                    Toast.makeText(ctx, R.string.settings_browser_ua_saved, Toast.LENGTH_SHORT).show()
                    dialog.dismiss()
                } else {
                    Toast.makeText(ctx, R.string.settings_browser_ua_empty, Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton(R.string.all_text_cancel, null)
            .show()
    }

    private fun updatePrivateVaultSummary() {
        if (!isAdded) return
        dataBinding.tvPrivateVaultStatus.text = getString(
            if (privateVaultManager.isLockEnabled()) R.string.private_vault_status_on
            else R.string.private_vault_status_off
        )
    }

    private fun handlePrivateVaultSettingClick() {
        val ctx = context ?: return
        if (!privateVaultManager.isLockEnabled()) {
            PrivateVaultDialogHelper.showSetPinDialog(ctx, privateVaultManager) {
                updatePrivateVaultSummary()
            }
        } else {
            val options = arrayOf(
                getString(R.string.private_vault_change_pin),
                getString(R.string.private_vault_disable_lock)
            )
            MaterialAlertDialogBuilder(ctx)
                .setTitle(R.string.private_vault_lock_title)
                .setItems(options) { dialog, which ->
                    dialog.dismiss()
                    when (which) {
                        0 -> {
                            PrivateVaultDialogHelper.showVerifyPinDialog(
                                ctx,
                                privateVaultManager,
                                titleResId = R.string.private_vault_verify_current_pin
                            ) {
                                PrivateVaultDialogHelper.showSetPinDialog(ctx, privateVaultManager) {
                                    updatePrivateVaultSummary()
                                }
                            }
                        }
                        1 -> {
                            PrivateVaultDialogHelper.showVerifyPinDialog(
                                ctx,
                                privateVaultManager,
                                titleResId = R.string.private_vault_verify_current_pin
                            ) {
                                privateVaultManager.disableLock()
                                updatePrivateVaultSummary()
                                Toast.makeText(
                                    ctx,
                                    R.string.private_vault_disabled_toast,
                                    Toast.LENGTH_SHORT
                                ).show()
                            }
                        }
                    }
                }
                .setNegativeButton(R.string.all_text_cancel, null)
                .show()
        }
    }
}
