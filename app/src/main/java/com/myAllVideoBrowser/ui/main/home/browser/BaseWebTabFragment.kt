package com.myAllVideoBrowser.ui.main.home.browser

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Toast
import androidx.appcompat.widget.PopupMenu
import androidx.core.app.ShareCompat
import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentContainerView
import androidx.fragment.app.FragmentTransaction
import androidx.lifecycle.lifecycleScope
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.textview.MaterialTextView
import com.myAllVideoBrowser.BuildConfig
import com.myAllVideoBrowser.R
import com.myAllVideoBrowser.ui.main.base.BaseFragment
import com.myAllVideoBrowser.ui.main.bookmarks.BookmarksFragment
import com.myAllVideoBrowser.ui.main.help.HelpFragment
import com.myAllVideoBrowser.ui.main.history.HistoryFragment
import com.myAllVideoBrowser.ui.main.home.MainActivity
import com.myAllVideoBrowser.ui.main.home.browser.detectedVideos.DetectionLogsFragment
import com.myAllVideoBrowser.ui.main.proxies.ProxiesFragment
import com.myAllVideoBrowser.ui.main.settings.SettingsFragment
import com.myAllVideoBrowser.ui.main.settings.adblock.AdBlockSettingsFragment
import com.myAllVideoBrowser.updates.HaokeUpdateController
import com.myAllVideoBrowser.util.AppLogger
import com.myAllVideoBrowser.util.SharedPrefHelper
import com.myAllVideoBrowser.util.get
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Request
import javax.inject.Inject
import com.myAllVideoBrowser.util.proxy_utils.CustomProxyController
import com.myAllVideoBrowser.util.proxy_utils.OkHttpProxyClient
import com.myAllVideoBrowser.util.proxy_utils.proxy_manager.ProxyManager
import androidx.core.net.toUri


abstract class BaseWebTabFragment : BaseFragment() {
    @Inject
    lateinit var customProxyController: CustomProxyController

    @Inject
    lateinit var okHttpProxyClient: OkHttpProxyClient

    @Inject
    lateinit var mainActivity: MainActivity

    @Inject
    lateinit var sharedPrefHelper: SharedPrefHelper

    private var popupMenu: PopupMenu? = null

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        observeSettings()
    }

    private fun observeSettings() {
        mainActivity.settingsViewModel.isDarkMode.observe(viewLifecycleOwner) { isDark ->
            popupMenu?.menu?.findItem(R.id.is_dark)?.isChecked = isDark == true
        }
        mainActivity.settingsViewModel.isAutoDarkMode.observe(viewLifecycleOwner) { isAuto ->
            popupMenu?.menu?.findItem(R.id.is_dark)?.isEnabled = isAuto != true
        }
        mainActivity.settingsViewModel.isDesktopMode.observe(viewLifecycleOwner) { isDesktop ->
            popupMenu?.menu?.findItem(R.id.desktop_mode)?.isChecked = isDesktop == true
        }
        mainActivity.settingsViewModel.isAdBlockOn.observe(viewLifecycleOwner) { isOn ->
            popupMenu?.menu?.findItem(R.id.adblock_toggle)?.isChecked = isOn == true
        }
        mainActivity.proxiesViewModel.isProxyOn.observe(viewLifecycleOwner) { isProxyOn ->
            val proxyActive = isProxyOn == true
            popupMenu?.menu?.findItem(R.id.proxies)?.isChecked = proxyActive
            sharedPrefHelper.setIsProxyOn(proxyActive)
        }
    }

    override fun onDestroyView() {
        popupMenu?.dismiss()
        popupMenu = null

        super.onDestroyView()
    }

    abstract fun shareWebLink()

    abstract fun bookmarkCurrentUrl()

    fun buildWebTabMenu(browserMenu: View, isHomeTab: Boolean) {
        if (popupMenu == null) {
            popupMenu = buildPopupMenu(browserMenu)

            val menu = popupMenu!!.menu

            menu.findItem(R.id.bookmark).isVisible = !isHomeTab
            menu.findItem(R.id.share_link).isVisible = !isHomeTab

            menu.findItem(R.id.adblock_toggle).isChecked =
                mainActivity.settingsViewModel.isAdBlockOn.get()
            menu.findItem(R.id.desktop_mode).isChecked =
                mainActivity.settingsViewModel.isDesktopMode.get()
            menu.findItem(R.id.proxies).isChecked =
                mainActivity.proxiesViewModel.isProxyOn.get() == true

            val isDarkModeItem = menu.findItem(R.id.is_dark)
            isDarkModeItem.isChecked = mainActivity.settingsViewModel.isDarkMode.get()
            isDarkModeItem.isEnabled = !mainActivity.settingsViewModel.isAutoDarkMode.get()

            popupMenu!!.setForceShowIcon(true)
        }
    }

    fun showPopupMenu() {
        popupMenu?.show()
    }

    open fun setIsDesktop(isDesktop: Boolean) {
        mainActivity.settingsViewModel.setIsDesktopMode(isDesktop)

        val text = if (isDesktop) {
            requireContext().getString(R.string.desktop_mode_on)
        } else {
            requireContext().getString(R.string.desktop_mode_off)
        }

        Toast.makeText(requireContext(), text, Toast.LENGTH_SHORT).show()
    }

    private fun buildPopupMenu(view: View): PopupMenu {
        val popupMenu = PopupMenu(requireContext(), view)

        popupMenu.gravity = Gravity.END
        popupMenu.menuInflater.inflate(R.menu.menu_browser, popupMenu.menu)

        popupMenu.menu.findItem(R.id.proxies).isEnabled = ProxyManager.isProxySupported()
        popupMenu.setOnMenuItemClickListener { menuItem ->
            when (menuItem.itemId) {
                R.id.share_link -> {
                    shareWebLink()
                    true
                }

                R.id.history_screen_menu_item -> {
                    navigateToHistory()
                    true
                }

                R.id.bookmarks_list -> {
                    navigateToBookMarks()
                    true
                }

                R.id.bookmark -> {
                    bookmarkCurrentUrl()
                    true
                }

                R.id.adblock_toggle -> {
                    menuItem.isChecked = !menuItem.isChecked
                    mainActivity.settingsViewModel.setIsAdBlockOn(menuItem.isChecked)
                    false
                }

                R.id.adblock_settings -> {
                    navigateToAdBlockSettings()
                    true
                }

                R.id.desktop_mode -> {
                    menuItem.isChecked = !menuItem.isChecked
                    setIsDesktop(menuItem.isChecked)
                    false
                }

                R.id.settings -> {
                    navigateToSettings()
                    true
                }

                R.id.detection_logs -> {
                    navigateToDetectionLogs()
                    true
                }

                R.id.help -> {
                    navigateToHelp()
                    true
                }

                R.id.about -> {
                    showAboutDialog()
                    true
                }

                R.id.proxies -> {
                    navigateToProxies()
                    true
                }

                R.id.is_dark -> {
                    mainActivity.settingsViewModel.setIsDarkMode(!mainActivity.settingsViewModel.isDarkMode.get())
                    true
                }

                else -> false
            }
        }

        return popupMenu
    }

    private fun openExternalUrl(url: String) {
        val ctx = context ?: return
        try {
            val intent = Intent(Intent.ACTION_VIEW, url.toUri()).apply {
                addCategory(Intent.CATEGORY_BROWSABLE)
            }
            ctx.startActivity(intent)
        } catch (_: Throwable) {
            Toast.makeText(ctx, R.string.open_link_failed, Toast.LENGTH_SHORT).show()
        }
    }

    private fun showAboutDialog() {
        val ctx = context ?: return
        val currentVersion = BuildConfig.VERSION_NAME
        val developerUrl = "https://github.com/alexch33"
        val haokeUrl = "https://haoke.org"
        val latestReleaseUrl = "https://github.com/alexch33/super-video-downloader/releases/latest"
        val btcAddress = "bc1q97xgwurjf2p5at9kzm96fkxymf3rh6gfmfq8fj"
        val currentVersionString = ctx.getString(R.string.currentVersion)
        val latestVersionString = ctx.getString(R.string.latestVersion)
        val checkingUpdatesString = ctx.getString(R.string.checkingForUpdates)
        val checkingFailedString = ctx.getString(R.string.checkingForUpdatesFailed)
        val developerString = ctx.getString(R.string.developer)
        val copyBtcString = ctx.getString(R.string.copyBTC)
        val btcAddressString = ctx.getString(R.string.btcAddress)
        val btcCopiedString = ctx.getString(R.string.btcCopied)
        val projectSupportString = ctx.getString(R.string.supportString)
        val editionNotice = ctx.getString(R.string.about_edition_notice)

        val density = ctx.resources.displayMetrics.density
        val padH = (24 * density).toInt()
        val padTop = (12 * density).toInt()
        val padBottom = (8 * density).toInt()

        val messageView = MaterialTextView(ctx).apply {
            setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodyMedium)
            setTextIsSelectable(true)
            text = "$editionNotice\n\n$currentVersionString: $currentVersion\n$checkingUpdatesString"
        }

        val checkUpdateButton = MaterialButton(
            ctx,
            null,
            com.google.android.material.R.attr.materialButtonTonalStyle
        ).apply {
            text = ctx.getString(R.string.haoke_update_check_title)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = (14 * density).toInt()
            }
            setOnClickListener {
                HaokeUpdateController.checkManually(mainActivity)
            }
        }

        val haokeButton = MaterialButton(
            ctx,
            null,
            com.google.android.material.R.attr.materialButtonOutlinedStyle
        ).apply {
            text = ctx.getString(R.string.haoke_tools_site)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = (8 * density).toInt()
            }
            setOnClickListener {
                openExternalUrl(haokeUrl)
            }
        }

        val contentContainer = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(padH, padTop, padH, padBottom)
            addView(messageView)
            addView(checkUpdateButton)
            addView(haokeButton)
        }
        val scrollView = ScrollView(ctx).apply {
            addView(contentContainer)
        }

        val dialog = MaterialAlertDialogBuilder(ctx)
            .setTitle("${ctx.getString(R.string.about)} - ${ctx.getString(R.string.app_name)}")
            .setView(scrollView)
            .setPositiveButton(R.string.ok, null)
            .setNeutralButton(developerString) { _, _ ->
                openExternalUrl(developerUrl)
            }
            .setNegativeButton(copyBtcString) { _, _ ->
                val clipboard =
                    ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                val clip = ClipData.newPlainText(btcAddressString, btcAddress)
                clipboard.setPrimaryClip(clip)
                Toast.makeText(
                    ctx,
                    btcCopiedString,
                    Toast.LENGTH_SHORT
                ).show()
            }
            .show()

        lifecycleScope.launch(Dispatchers.IO) {
            try {
                val client = okHttpProxyClient.getProxyOkHttpClient()
                val request = Request.Builder()
                    .url(latestReleaseUrl)
                    .build()

                client.newCall(request).execute().use { response ->
                    val redirectedUrl = response.request.url.toString()
                    val latestVersion = redirectedUrl.substringAfterLast("/")

                    withContext(Dispatchers.Main) {
                        if (isAdded && dialog.isShowing) {
                            messageView.text =
                                "$editionNotice\n\n$currentVersionString: $currentVersion\n$latestVersionString: $latestVersion\n\n$developerString: $developerUrl\n\n$projectSupportString: $btcAddress"
                        }
                    }
                }
            } catch (_: Exception) {
                withContext(Dispatchers.Main) {
                    if (isAdded && dialog.isShowing) {
                        messageView.text =
                            "$editionNotice\n\n$currentVersionString: $currentVersion\n$checkingFailedString\n\n$developerString: $developerUrl\n\n$projectSupportString: $btcAddress"
                    }
                }
            }
        }
    }

    private fun navigateToFragmentSafely(fragment: Fragment, backStackName: String) {
        try {
            val hostActivity = activity ?: return
            val fm = hostActivity.supportFragmentManager
            if (fm.isStateSaved) {
                return
            }
            val activityFragmentContainer =
                hostActivity.findViewById<FragmentContainerView>(R.id.fragment_container_view)
            activityFragmentContainer?.let {
                val transaction = fm.beginTransaction()
                transaction.add(it.id, fragment)
                transaction.addToBackStack(backStackName)
                transaction.setTransition(FragmentTransaction.TRANSIT_FRAGMENT_OPEN)
                transaction.commit()
            }
        } catch (e: Throwable) {
            AppLogger.d("Can't navigate to $backStackName: ${e.message}")
        }
    }

    private fun navigateToHistory() {
        navigateToFragmentSafely(HistoryFragment.newInstance(), "history")
    }

    fun shareLink(url: String?) {
        val ctx = context ?: mainActivity
        ShareCompat.IntentBuilder(mainActivity).setType("text/plain")
            .setChooserTitle(ctx.getString(R.string.share_link))
            .setText(url).startChooser()
    }

    private fun navigateToSettings() {
        navigateToFragmentSafely(SettingsFragment.newInstance(), "settings")
    }

    protected open fun navigateToDetectionLogs() {
        navigateToFragmentSafely(DetectionLogsFragment.newInstance(), "detection_logs")
    }

    protected fun navigateToAdBlockSettings() {
        navigateToFragmentSafely(AdBlockSettingsFragment.newInstance(), "adblock_settings")
    }

    private fun navigateToProxies() {
        navigateToFragmentSafely(ProxiesFragment.newInstance(), "proxies")
    }

    fun navigateToHelp() {
        navigateToFragmentSafely(HelpFragment.newInstance(), "help")
    }

    private fun navigateToBookMarks() {
        navigateToFragmentSafely(BookmarksFragment.newInstance(), "bookmarks")
    }
}
