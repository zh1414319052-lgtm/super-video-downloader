package com.myAllVideoBrowser.ui.main.home.browser.homeTab

import android.content.ClipboardManager
import android.content.Context
import android.os.Bundle
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Toast
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import com.myAllVideoBrowser.R
import com.myAllVideoBrowser.data.local.model.Suggestion
import com.myAllVideoBrowser.data.local.room.entity.PageInfo
import com.myAllVideoBrowser.databinding.FragmentBrowserHomeBinding
import com.myAllVideoBrowser.ui.component.adapter.SuggestionAdapter
import com.myAllVideoBrowser.ui.component.adapter.SuggestionListener
import com.myAllVideoBrowser.ui.component.adapter.TopPageAdapter
import com.myAllVideoBrowser.ui.main.home.MainViewModel
import com.myAllVideoBrowser.ui.main.home.browser.BaseWebTabFragment
import com.myAllVideoBrowser.ui.main.home.browser.BrowserListener
import com.myAllVideoBrowser.ui.main.home.browser.TabManagerProvider
import com.myAllVideoBrowser.ui.main.home.browser.webTab.WebTabFactory
import com.myAllVideoBrowser.util.AppUtil
import com.myAllVideoBrowser.util.ClipboardUrlHelper
import com.myAllVideoBrowser.util.StyleEMotion
import com.myAllVideoBrowser.util.get
import kotlinx.coroutines.launch
import javax.inject.Inject

interface BrowserHomeListener : BrowserListener {

    override fun onBrowserReloadClicked() {
    }

    override fun onTabCloseClicked() {
    }

    override fun onBrowserStopClicked() {
    }

    override fun onBrowserBackClicked() {
    }

    override fun onBrowserForwardClicked() {
    }
}

class BrowserHomeFragment : BaseWebTabFragment() {

    companion object {
        fun newInstance() = BrowserHomeFragment()
    }

    @Inject
    lateinit var viewModelFactory: ViewModelProvider.Factory

    @Inject
    lateinit var appUtil: AppUtil

    lateinit var binding: FragmentBrowserHomeBinding

    private lateinit var openPageIProvider: TabManagerProvider

    private lateinit var homeViewModel: BrowserHomeViewModel

    private lateinit var mainViewModel: MainViewModel

    private lateinit var topPageAdapter: TopPageAdapter

    private lateinit var suggestionAdapter: SuggestionAdapter

    private var currentBannerUrl: String? = null

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        mainViewModel = mainActivity.mainViewModel
        homeViewModel = ViewModelProvider(this, viewModelFactory)[BrowserHomeViewModel::class.java]
        openPageIProvider = mainActivity.mainViewModel.browserServicesProvider!!

        topPageAdapter = TopPageAdapter(requireContext(), emptyList(), itemListener)
        suggestionAdapter = SuggestionAdapter(requireContext(), emptyList(), suggestionListener)

        binding = FragmentBrowserHomeBinding.inflate(inflater, container, false).apply {
            this.lifecycleOwner = viewLifecycleOwner
            buildWebTabMenu(this.browserHomeMenuButton, true)

            this.viewModel = homeViewModel
            this.mainVModel = mainViewModel
            this.browserMenuListener = menuListener
            this.topPagesGrid.adapter = topPageAdapter

            this.homeEtSearch.setAdapter(suggestionAdapter)
            this.homeEtSearch.addTextChangedListener(onInputHomeSearchChangeListener)
            this.homeEtSearch.imeOptions = EditorInfo.IME_ACTION_DONE
            this.homeEtSearch.setOnEditorActionListener { _, actionId, _ ->
                if (actionId == EditorInfo.IME_ACTION_DONE) {
                    this.homeEtSearch.clearFocus()
                    viewModel?.viewModelScope?.launch {
                        val inputText = (this@apply.homeEtSearch as EditText).text.toString()
                        this@apply.homeEtSearch.text.clear()
                        openNewTab(inputText)
                    }
                    false
                } else false
            }
            this.goButton.setOnClickListener {
                viewModel?.viewModelScope?.launch {
                    val inputText = (this@apply.homeEtSearch as EditText).text.toString()
                    this@apply.homeEtSearch.text.clear()
                    openNewTab(inputText)
                }
            }
            StyleEMotion.attachFrostPressFeedback(this.pasteDownloadButton)
            StyleEMotion.attachFrostPressFeedback(this.goButton)
            StyleEMotion.attachFrostPressFeedback(this.btnClipboardOpen)
            StyleEMotion.attachFrostPressFeedback(this.browserHomeMenuButton)

            this.pasteDownloadButton.setOnClickListener {
                handlePasteAndDownloadClick()
            }
            this.btnClipboardOpen.setOnClickListener {
                val url = currentBannerUrl
                if (!url.isNullOrBlank()) {
                    ClipboardUrlHelper.markDismissed(url)
                    StyleEMotion.hideBannerAnimated(this.clipboardBannerCard)
                    currentBannerUrl = null
                    openLinkForDetection(url)
                }
            }
            this.btnDismissClipboard.setOnClickListener {
                ClipboardUrlHelper.markDismissed(currentBannerUrl)
                StyleEMotion.hideBannerAnimated(this.clipboardBannerCard)
                currentBannerUrl = null
            }
        }

        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        handleFirstStartGuide()

        homeViewModel.start()
        mainViewModel.bookmarksList.observe(viewLifecycleOwner) { bookmarks ->
            topPageAdapter.setData(bookmarks ?: emptyList())
        }

        val openingUrl = mainViewModel.openedUrl.get()
        val openingText = mainViewModel.openedText.get()

        if (openingUrl != null) {
            openNewTab(openingUrl)
            mainViewModel.setOpenedUrl(null)
        }

        if (openingText != null) {
            openNewTab(openingText)
            mainViewModel.setOpenedText(null)
        }
    }

    // Bug fix for not updating home page grid after adding new bookmark
    override fun onResume() {
        super.onResume()
        mainViewModel.loadBookmarks()
        binding.root.post {
            if (isAdded) {
                refreshClipboardBanner()
            }
        }
    }

    private fun readClipboardUrl(): String? {
        return try {
            val ctx = context ?: return null
            val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return null
            if (!cm.hasPrimaryClip()) return null
            val clip = cm.primaryClip ?: return null
            if (clip.itemCount <= 0) return null
            val raw = clip.getItemAt(0)?.coerceToText(ctx)
            ClipboardUrlHelper.extractFirstHttpUrl(raw)
        } catch (_: Throwable) {
            null
        }
    }

    private fun refreshClipboardBanner() {
        if (!mainActivity.sharedPrefHelper.getIsClipboardBannerEnabled()) {
            StyleEMotion.hideBannerAnimated(binding.clipboardBannerCard)
            currentBannerUrl = null
            return
        }
        val url = readClipboardUrl()
        if (url != null && ClipboardUrlHelper.shouldOfferBannerFor(url)) {
            currentBannerUrl = url
            binding.tvClipboardUrl.text = url
            StyleEMotion.showBannerAnimated(binding.clipboardBannerCard)
        } else {
            StyleEMotion.hideBannerAnimated(binding.clipboardBannerCard)
            currentBannerUrl = null
        }
    }

    private fun handlePasteAndDownloadClick() {
        val clipUrl = readClipboardUrl()
        if (clipUrl != null) {
            ClipboardUrlHelper.markDismissed(clipUrl)
            StyleEMotion.hideBannerAnimated(binding.clipboardBannerCard)
            currentBannerUrl = null
            openLinkForDetection(clipUrl)
        } else {
            showManualPasteUrlDialog()
        }
    }

    private fun showManualPasteUrlDialog() {
        val ctx = context ?: return
        val density = ctx.resources.displayMetrics.density
        val pad = (16 * density).toInt()
        val container = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, (8 * density).toInt(), pad, 0)
        }
        val til = TextInputLayout(ctx).apply {
            hint = ctx.getString(R.string.paste_dialog_hint)
            boxBackgroundMode = TextInputLayout.BOX_BACKGROUND_OUTLINE
        }
        val et = TextInputEditText(til.context).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            maxLines = 3
        }
        til.addView(et)
        container.addView(til)

        MaterialAlertDialogBuilder(ctx)
            .setTitle(R.string.paste_dialog_title)
            .setView(container)
            .setPositiveButton(R.string.clipboard_parse_download) { dialog, _ ->
                val raw = et.text?.toString()?.trim() ?: ""
                val extracted = ClipboardUrlHelper.extractFirstHttpUrl(raw)
                    ?: if (raw.contains('.') && !raw.contains(' ')) "https://$raw" else null
                if (extracted != null) {
                    openLinkForDetection(extracted)
                    dialog.dismiss()
                } else {
                    Toast.makeText(ctx, R.string.paste_no_valid_url, Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton(R.string.all_text_cancel, null)
            .show()
    }

    private fun openLinkForDetection(url: String) {
        context?.let { ctx ->
            Toast.makeText(ctx, R.string.paste_opening_link, Toast.LENGTH_SHORT).show()
        }
        openNewTab(url)
    }

    private val suggestionListener = object : SuggestionListener {
        override fun onItemClicked(suggestion: Suggestion) {
            openNewTab(suggestion.content)
        }
    }

    private fun openNewTab(input: String) {
        if (input.isNotEmpty()) {
            openPageIProvider.getOpenTabEvent().value = WebTabFactory.createWebTabFromInput(input)
        }
    }

    private val onInputHomeSearchChangeListener = object : TextWatcher {
        override fun afterTextChanged(s: Editable) {
            val input = s.toString()
            homeViewModel.setSearchTextInput(input)
            if (!(input.startsWith("http://") || input.startsWith("https://"))) {
                homeViewModel.showSuggestions()
            }
            homeViewModel.homePublishSubject.onNext(input)
        }

        override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {
        }

        override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
        }
    }

    private val itemListener = object : TopPageAdapter.TopPagesListener {
        override fun onItemClicked(pageInfo: PageInfo) {
            openNewTab(pageInfo.link)
        }
    }

    private val menuListener = object : BrowserHomeListener {
        override fun onBrowserMenuClicked() {
            showPopupMenu()
        }

        override fun onShowLogsClicked() {

        }
    }

    private fun handleFirstStartGuide() {
        if (mainActivity.sharedPrefHelper.getIsFirstStart()) {
            mainActivity.settingsViewModel.setIsFirstStart(false)
            navigateToHelp()
        }
    }

    override fun shareWebLink() {}

    override fun bookmarkCurrentUrl() {}
}
