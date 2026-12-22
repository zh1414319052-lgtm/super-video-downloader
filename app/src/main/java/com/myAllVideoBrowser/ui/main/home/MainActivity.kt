package com.myAllVideoBrowser.ui.main.home

import android.Manifest
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.ViewGroup
import android.view.Window
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isNotEmpty
import androidx.core.view.updateLayoutParams
import androidx.core.widget.ImageViewCompat
import androidx.databinding.DataBindingUtil
import androidx.lifecycle.ViewModelProvider
import androidx.viewpager2.widget.ViewPager2
import com.myAllVideoBrowser.DLApplication
import com.myAllVideoBrowser.R
import com.myAllVideoBrowser.databinding.ActivityMainBinding
import com.myAllVideoBrowser.ui.component.adapter.MainAdapter
import com.myAllVideoBrowser.ui.main.base.BaseActivity
import com.myAllVideoBrowser.ui.main.history.HistoryViewModel
import com.myAllVideoBrowser.ui.main.progress.ProgressViewModel
import com.myAllVideoBrowser.ui.main.proxies.ProxiesViewModel
import com.myAllVideoBrowser.ui.main.settings.SettingsViewModel
import com.myAllVideoBrowser.updates.HaokeUpdateController
import com.myAllVideoBrowser.util.AppLogger
import com.myAllVideoBrowser.util.SharedPrefHelper
import com.myAllVideoBrowser.util.StyleEMotion
import com.myAllVideoBrowser.util.downloaders.generic_downloader.models.VideoTaskState
import com.myAllVideoBrowser.util.downloaders.youtubedl_downloader.YoutubeDlDownloaderWorker
import com.myAllVideoBrowser.util.fragment.FragmentFactory
import com.myAllVideoBrowser.util.get
import javax.inject.Inject

class MainActivity : BaseActivity() {

    @Inject
    lateinit var fragmentFactory: FragmentFactory

    @Inject
    lateinit var viewModelFactory: ViewModelProvider.Factory

    @Inject
    lateinit var sharedPrefHelper: SharedPrefHelper

    lateinit var mainViewModel: MainViewModel

    lateinit var progressViewModel: ProgressViewModel

    lateinit var proxiesViewModel: ProxiesViewModel

    lateinit var settingsViewModel: SettingsViewModel

    lateinit var historyViewModel: HistoryViewModel

    private lateinit var dataBinding: ActivityMainBinding

    private lateinit var mainAdapter: MainAdapter

    private var activeTabIndex: Int = 0

    private val requestPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { isGranted: Boolean ->
        if (isGranted) {
            AppLogger.d("Notification permission granted")
        } else {
            AppLogger.d("Notification permission denied")
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()

        supportRequestWindowFeature(Window.FEATURE_NO_TITLE)
        super.onCreate(savedInstanceState)

        dataBinding = DataBindingUtil.setContentView(this, R.layout.activity_main)
        dataBinding.lifecycleOwner = this

        val baseNavBottomMarginPx = (14 * resources.displayMetrics.density).toInt()
        ViewCompat.setOnApplyWindowInsetsListener(dataBinding.root) { v, insets ->
            val systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(systemBars.left, systemBars.top, systemBars.right, 0)

            // Position the floating frosted pill cleanly above gesture/nav inset without squashing it
            dataBinding.bottomBar.updateLayoutParams<ViewGroup.MarginLayoutParams> {
                bottomMargin = baseNavBottomMarginPx + systemBars.bottom
            }
            insets
        }

        mainViewModel = ViewModelProvider(this, viewModelFactory)[MainViewModel::class.java]
        progressViewModel = ViewModelProvider(this, viewModelFactory)[ProgressViewModel::class.java]
        proxiesViewModel = ViewModelProvider(this, viewModelFactory)[ProxiesViewModel::class.java]
        settingsViewModel = ViewModelProvider(this, viewModelFactory)[SettingsViewModel::class.java]
        historyViewModel = ViewModelProvider(this, viewModelFactory)[HistoryViewModel::class.java]

        val isWebViewAvailable = (application as DLApplication).isWebViewAvailable
        mainViewModel.setIsWebViewAvailable(isWebViewAvailable)
        if (!isWebViewAvailable) {
            Toast.makeText(
                this,
                R.string.webview_disabled_message,
                Toast.LENGTH_LONG
            ).show()
        }

        mainAdapter = MainAdapter(supportFragmentManager, lifecycle, fragmentFactory)

        dataBinding.viewPager.isUserInputEnabled = false
        dataBinding.viewPager.adapter = mainAdapter
        dataBinding.viewPager.registerOnPageChangeCallback(onPageChangeListener)

        setupFloatingBottomNavigation()

        dataBinding.viewModel = mainViewModel

        grantPermissions()
        proxiesViewModel.start()
        settingsViewModel.start()
        mainViewModel.start()
        progressViewModel.start()

        progressViewModel.downloadSuccessEvent.observe(this) {
            showSupportDialog()
        }

        if (intent.action == Intent.ACTION_VIEW) {
            val videoUrl = intent.dataString
            if (videoUrl != null) {
                mainViewModel.setOpenedUrl(videoUrl)
            }
        }

        if (intent.action == Intent.ACTION_SEND) {
            val sharedText = intent.getStringExtra(Intent.EXTRA_TEXT)
            if (sharedText != null) {
                mainViewModel.setOpenedText(sharedText)
            }
        }

        handleScreenOrientationSettingChange()
        handleScreenOrientationSettingsInit()

        supportFragmentManager.addOnBackStackChangedListener {
            notifyHaokeUpdateEligibility(isResumed = lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED))
        }

        onNewIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        notifyHaokeUpdateEligibility(isResumed = true)
    }

    override fun onPause() {
        notifyHaokeUpdateEligibility(isResumed = false)
        super.onPause()
    }

    override fun onStop() {
        notifyHaokeUpdateEligibility(isResumed = false)
        super.onStop()
    }

    private fun notifyHaokeUpdateEligibility(isResumed: Boolean) {
        HaokeUpdateController.onForegroundHomeStateChanged(
            activity = this,
            isEligible = isResumed && isHomeSettledWithoutOverlays(),
            isResumed = isResumed
        )
    }

    private fun setupFloatingBottomNavigation() {
        val tabs = listOf(
            dataBinding.navTabBrowser,
            dataBinding.navTabProgress,
            dataBinding.navTabVideo
        )
        tabs.forEachIndexed { index, tabView ->
            StyleEMotion.attachFrostPressFeedback(tabView)
            tabView.setOnClickListener {
                onBottomTabClicked(index)
            }
        }

        dataBinding.bottomNavItemsRow.addOnLayoutChangeListener { row, _, _, _, _, _, _, _, _ ->
            val slotWidth = row.width / 3
            if (slotWidth > 0 && dataBinding.bottomNavIndicator.width != slotWidth) {
                dataBinding.bottomNavIndicator.updateLayoutParams<ViewGroup.LayoutParams> {
                    width = slotWidth
                }
                dataBinding.bottomNavIndicator.translationX = (activeTabIndex * slotWidth).toFloat()
            }
        }

        updateFloatingNavVisualState(0, animate = false)
    }

    private fun onBottomTabClicked(targetPosition: Int) {
        val isBrowser = mainViewModel.currentItem.get() == 0
        val goingToBrowser = targetPosition == 0

        if (goingToBrowser && !mainViewModel.isWebViewAvailable.get()) {
            Toast.makeText(
                this,
                R.string.browser_unavailable_message,
                Toast.LENGTH_SHORT
            ).show()
            return
        }

        if (dataBinding.viewPager.currentItem != targetPosition) {
            dataBinding.viewPager.currentItem = targetPosition
        }
        updateFloatingNavVisualState(targetPosition, animate = true)

        if (isBrowser && goingToBrowser && mainViewModel.isBrowserCurrent.get()) {
            mainViewModel.openNavDrawerEvent.call()
        }
    }

    private fun updateFloatingNavVisualState(selectedIndex: Int, animate: Boolean) {
        val clamped = selectedIndex.coerceIn(0, 2)
        activeTabIndex = clamped

        val activeColor = ContextCompat.getColor(this, R.color.style_e_on_primary)
        val inactiveColor = ContextCompat.getColor(this, R.color.style_e_text_secondary)

        val icons: List<ImageView> = listOf(
            dataBinding.ivNavBrowser,
            dataBinding.ivNavProgress,
            dataBinding.ivNavVideo
        )
        val labels: List<TextView> = listOf(
            dataBinding.tvNavBrowser,
            dataBinding.tvNavProgress,
            dataBinding.tvNavVideo
        )
        val containers = listOf(
            dataBinding.navTabBrowser,
            dataBinding.navTabProgress,
            dataBinding.navTabVideo
        )

        for (i in 0..2) {
            val isSelected = i == clamped
            val tintColor = if (isSelected) activeColor else inactiveColor
            ImageViewCompat.setImageTintList(icons[i], ColorStateList.valueOf(tintColor))
            labels[i].setTextColor(tintColor)
            labels[i].setTypeface(null, if (isSelected) Typeface.BOLD else Typeface.NORMAL)
            containers[i].isSelected = isSelected
        }

        val rowWidth = dataBinding.bottomNavItemsRow.width
        if (rowWidth > 0) {
            val slotWidth = rowWidth / 3f
            StyleEMotion.animateIndicatorTo(
                dataBinding.bottomNavIndicator,
                clamped * slotWidth,
                animate = animate
            )
        }
    }

    fun isHomeSettledWithoutOverlays(): Boolean {
        val noBackStack = supportFragmentManager.backStackEntryCount == 0
        val noOverlayChild = dataBinding.fragmentContainerView.childCount == 0
        return activeTabIndex == 0 && noBackStack && noOverlayChild && !isFinishing && !isDestroyed
    }

    fun openUrlInAppTab(url: String) {
        if (url.isBlank()) return
        if (dataBinding.fragmentContainerView.isNotEmpty() && !supportFragmentManager.isStateSaved) {
            supportFragmentManager.popBackStack()
        }
        dataBinding.viewPager.currentItem = 0
        mainViewModel.setOpenedUrl(url)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.action == Intent.ACTION_VIEW) {
            val incomingUrl = intent.dataString
            if (!incomingUrl.isNullOrBlank()) {
                mainViewModel.setOpenedUrl(incomingUrl)
                dataBinding.viewPager.currentItem = 0
                return
            }
        }
        if (intent.action == Intent.ACTION_SEND) {
            val sharedText = intent.getStringExtra(Intent.EXTRA_TEXT)
            if (!sharedText.isNullOrBlank()) {
                mainViewModel.setOpenedText(sharedText)
                dataBinding.viewPager.currentItem = 0
                return
            }
        }
        if (intent.getBooleanExtra(
                YoutubeDlDownloaderWorker.IS_FINISHED_DOWNLOAD_ACTION_KEY,
                false
            )
        ) {
            if (intent.getBooleanExtra(
                    YoutubeDlDownloaderWorker.IS_FINISHED_DOWNLOAD_ACTION_ERROR_KEY,
                    false
                )
            ) {
                dataBinding.viewPager.currentItem = 1
            } else {
                dataBinding.viewPager.currentItem = 2
            }

            if (intent.hasExtra(YoutubeDlDownloaderWorker.DOWNLOAD_FILENAME_KEY)) {
                val downloadFileName =
                    intent.getStringExtra(YoutubeDlDownloaderWorker.DOWNLOAD_FILENAME_KEY)
                        .toString()

                Handler(Looper.getMainLooper()).postDelayed({
                    mainViewModel.openDownloadedVideoEvent.value = downloadFileName
                }, 1000)
            }
        } else {
            if (intent.hasExtra(YoutubeDlDownloaderWorker.IS_FINISHED_DOWNLOAD_ACTION_KEY)) {
                dataBinding.viewPager.currentItem = 1
            } else {
                if (mainViewModel.isWebViewAvailable.get()) {
                    dataBinding.viewPager.currentItem = 0
                } else {
                    dataBinding.viewPager.currentItem = 1
                }
            }
        }
    }

    private fun grantPermissions() {
        if (Build.VERSION.SDK_INT >= 33) {
            Handler(Looper.getMainLooper()).post {
                if (isFinishing || isDestroyed) {
                    return@post
                }
                if (ContextCompat.checkSelfPermission(
                        this,
                        Manifest.permission.POST_NOTIFICATIONS
                    ) != PackageManager.PERMISSION_GRANTED
                ) {
                    try {
                        requestPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                    } catch (e: Exception) {
                        AppLogger.e("Failed to launch notification permission request ${e.message}")
                    }
                }
            }
        }
    }

    private val onPageChangeListener = object : ViewPager2.OnPageChangeCallback() {
        override fun onPageScrollStateChanged(p0: Int) {
        }

        override fun onPageScrolled(p0: Int, p1: Float, p2: Int) {
        }

        override fun onPageSelected(postion: Int) {
            if (postion == 0) {
                mainViewModel.setIsBrowserCurrent(true)
            } else {
                mainViewModel.setIsBrowserCurrent(false)
            }

            updateFloatingNavVisualState(postion, animate = true)

            val childrenCount = dataBinding.fragmentContainerView.childCount
            if (childrenCount > 0 && !supportFragmentManager.isStateSaved) {
                dataBinding.fragmentContainerView.post {
                    if (!isFinishing && !isDestroyed && !supportFragmentManager.isStateSaved && dataBinding.fragmentContainerView.isNotEmpty()) {
                        supportFragmentManager.popBackStack()
                    }
                }
            }
            if (postion > 0) {
                dataBinding.viewPager.isUserInputEnabled = true
            } else {
                dataBinding.viewPager.isUserInputEnabled = false
            }

            mainViewModel.setCurrentItem(postion)
            notifyHaokeUpdateEligibility(isResumed = lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED))
        }
    }

    override fun onDestroy() {
        if (isFinishing) {
            mainViewModel.stop()
            val isNoActiveDownloadsNow = progressViewModel.progressInfos.value
                .find { it.downloadStatus == VideoTaskState.DOWNLOADING || it.downloadStatus == VideoTaskState.PREPARE || it.downloadStatus == VideoTaskState.PENDING } == null
            if (isNoActiveDownloadsNow) {
                AppLogger.d("No active downloads, shutdown local proxy worker...")
                proxiesViewModel.shutdownProxyWorker()
            }
            progressViewModel.stop()
        }
        super.onDestroy()
    }

    private fun handleScreenOrientationSettingsInit() {
        requestedOrientation = if (settingsViewModel.isLockPortrait.get()) {
            ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        } else {
            ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
    }

    private fun handleScreenOrientationSettingChange() {
        settingsViewModel.isLockPortrait.observe(this) { isLock ->
            requestedOrientation = if (isLock == true) {
                ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            } else {
                ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            }
        }
    }

    private fun showSupportDialog() {
        com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
            .setTitle(R.string.supportString)
            .setMessage(R.string.supporting_project)
            .setPositiveButton(R.string.ok) { dialog, _ ->
                dialog.dismiss()
            }
            .show()
    }
}
