package com.myAllVideoBrowser.ui.main.video

import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import androidx.core.net.toFile
import androidx.core.net.toUri
import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.viewModelScope
import com.myAllVideoBrowser.data.local.model.LocalVideo
import com.myAllVideoBrowser.data.repository.PlaybackStateRepository
import com.myAllVideoBrowser.ui.main.base.BaseViewModel
import com.myAllVideoBrowser.util.ContextUtils
import com.myAllVideoBrowser.util.FfmpegProcessor
import com.myAllVideoBrowser.util.FileUtil
import com.myAllVideoBrowser.util.PrivateVaultManager
import com.myAllVideoBrowser.util.SharedPrefHelper
import com.myAllVideoBrowser.util.SingleLiveEvent
import io.reactivex.rxjava3.core.Observable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File
import javax.inject.Inject
import kotlin.time.Duration.Companion.milliseconds

enum class VideoSortOrder(val key: String) {
    NEWEST("NEWEST"),
    NAME("NAME"),
    SIZE("SIZE");

    companion object {
        fun fromKey(key: String?): VideoSortOrder {
            return entries.firstOrNull { it.key.equals(key, ignoreCase = true) } ?: NEWEST
        }
    }
}

enum class VideoFilterType {
    ALL, VIDEO, AUDIO, PRIVATE
}

class VideoViewModel @Inject constructor(
    private val fileUtil: FileUtil,
    private val sharedPrefHelper: SharedPrefHelper,
    private val playbackStateRepository: PlaybackStateRepository,
    private val privateVaultManager: PrivateVaultManager,
) : BaseViewModel() {

    companion object {
        const val FILE_EXIST_ERROR_CODE = 1
        const val FILE_INVALID_ERROR_CODE = 2
    }

    private val _localVideos = MutableLiveData<List<LocalVideo>>(emptyList())
    val localVideos: LiveData<List<LocalVideo>> = _localVideos

    private val _isLoading = MutableLiveData(false)
    val isLoading: LiveData<Boolean> = _isLoading

    private val _sortOrder = MutableLiveData(VideoSortOrder.fromKey(sharedPrefHelper.getVideoSortMode()))
    val sortOrder: LiveData<VideoSortOrder> = _sortOrder

    private val _filterType = MutableLiveData(VideoFilterType.ALL)
    val filterType: LiveData<VideoFilterType> = _filterType

    val renameErrorEvent = SingleLiveEvent<Int>()
    val shareEvent = SingleLiveEvent<Uri>()
    val extractAudioEvent = SingleLiveEvent<Pair<Boolean, String>>()

    @Volatile
    private var allRawVideos: List<LocalVideo> = emptyList()

    @Volatile
    private var searchQuery: String = ""

    private var pollingJob: Job? = null

    override fun start() {
        if (pollingJob?.isActive == true) {
            refreshNow()
            return
        }
        pollingJob = viewModelScope.launch(Dispatchers.IO) {
            refreshListInternal()
            while (isActive) {
                delay(1500.milliseconds)
                refreshListInternal()
            }
        }
    }

    override fun stop() {
        pollingJob?.cancel()
        pollingJob = null
    }

    fun refreshNow() {
        viewModelScope.launch(Dispatchers.IO) {
            refreshListInternal()
        }
    }

    fun setSearchQuery(query: String) {
        val normalized = query.trim()
        if (searchQuery != normalized) {
            searchQuery = normalized
            applyFilterAndSort()
        }
    }

    fun getSearchQuery(): String = searchQuery

    fun setFilterType(type: VideoFilterType) {
        if (_filterType.value != type) {
            _filterType.value = type
            applyFilterAndSort()
        }
    }

    fun setSortOrder(order: VideoSortOrder) {
        if (_sortOrder.value != order) {
            _sortOrder.value = order
            sharedPrefHelper.setVideoSortMode(order.key)
            applyFilterAndSort()
        }
    }

    fun onVaultStateChanged() {
        applyFilterAndSort()
    }

    private fun refreshListInternal() {
        allRawVideos = getFilesList()
        applyFilterAndSort()
    }

    private fun applyFilterAndSort() {
        val currentSort = _sortOrder.value ?: VideoSortOrder.NEWEST
        val currentFilter = _filterType.value ?: VideoFilterType.ALL
        val query = searchQuery
        val hidePrivate = privateVaultManager.isLockEnabled() && !privateVaultManager.isUnlocked()

        var filtered = allRawVideos.asSequence()
        if (hidePrivate) {
            filtered = filtered.filter { !it.isPrivate }
        }
        filtered = when (currentFilter) {
            VideoFilterType.ALL -> filtered
            VideoFilterType.VIDEO -> filtered.filter { !it.isAudio }
            VideoFilterType.AUDIO -> filtered.filter { it.isAudio }
            VideoFilterType.PRIVATE -> filtered.filter { it.isPrivate }
        }
        if (query.isNotEmpty()) {
            filtered = filtered.filter { it.name.contains(query, ignoreCase = true) }
        }

        val sorted = when (currentSort) {
            VideoSortOrder.NEWEST -> filtered.sortedWith(
                compareByDescending<LocalVideo> { it.lastModified }
                    .thenBy { it.name.lowercase() }
            )
            VideoSortOrder.NAME -> filtered.sortedBy { it.name.lowercase() }
            VideoSortOrder.SIZE -> filtered.sortedWith(
                compareByDescending<LocalVideo> { it.sizeBytes }
                    .thenByDescending { it.lastModified }
            )
        }.toList()

        if (_localVideos.value != sorted) {
            _localVideos.postValue(sorted)
        }
    }

    private fun getFilesList(): List<LocalVideo> {
        val listVideos: MutableList<LocalVideo> = mutableListOf()
        val appContext = ContextUtils.getApplicationContext()
        val downloadsPath = try {
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS).absolutePath
        } catch (_: Throwable) {
            ""
        }
        fileUtil.listFiles.forEach { entry ->
            val fileUri = entry.value.second
            val fileSize = fileUtil.getContentLength(appContext, fileUri).coerceAtLeast(0L)
            val readableSize = FileUtil.getFileSizeReadable(fileSize.toDouble())
            val lastMod = fileUtil.getLastModified(appContext, fileUri)
            val isPrivate = try {
                val path = fileUri.path ?: ""
                path.isNotEmpty() && (downloadsPath.isEmpty() || !path.startsWith(downloadsPath))
            } catch (_: Throwable) {
                false
            }
            val isAudio = FileUtil.isAudioFileName(entry.key) ||
                FileUtil.isAudioFileName(fileUri.toString())
            val resumeRec = playbackStateRepository.getResumeRecord(fileUri.toString())
            val resumeText = if (resumeRec != null && resumeRec.positionMs > 0L) {
                val posStr = PlaybackStateRepository.formatTimeMs(resumeRec.positionMs)
                if (resumeRec.durationMs > 0L) {
                    "$posStr / ${PlaybackStateRepository.formatTimeMs(resumeRec.durationMs)}"
                } else {
                    posStr
                }
            } else {
                ""
            }
            val video = LocalVideo(
                id = entry.value.first,
                uri = fileUri,
                name = entry.key,
                isPrivate = isPrivate,
                size = readableSize,
                sizeBytes = fileSize,
                lastModified = lastMod,
                isAudio = isAudio,
                resumeProgressText = resumeText
            )
            listVideos.add(video)
        }

        return listVideos.toList()
    }

    fun extractAudioToMp3(context: Context, video: LocalVideo) {
        val appContext = context.applicationContext
        viewModelScope.launch(Dispatchers.IO) {
            _isLoading.postValue(true)
            var tempInputFile: File? = null
            var tempOutputFile: File? = null
            try {
                val inputFile = if (video.uri.scheme == "file") {
                    video.uri.toFile()
                } else {
                    tempInputFile = fileUtil.copyUriToTempFile(appContext, video.uri, video.name)
                    tempInputFile
                }

                if (inputFile == null || !inputFile.exists()) {
                    extractAudioEvent.postValue(Pair(false, ""))
                    return@launch
                }

                val baseName = File(video.name).nameWithoutExtension.ifBlank { video.name }
                val targetDir = if (video.uri.scheme == "file") {
                    inputFile.parentFile ?: fileUtil.folderDir
                } else {
                    fileUtil.folderDir
                }

                val useDirectFileOutput =
                    video.uri.scheme == "file" &&
                        fileUtil.isFileApiSupportedByUri(appContext, video.uri)

                val outputFile = if (useDirectFileOutput) {
                    FileUtil.buildUniqueFile(targetDir, baseName, "mp3")
                } else {
                    val tmpDir = File(appContext.cacheDir, "audio_extract_tmp")
                    val generatedTmp = FileUtil.buildUniqueFile(tmpDir, baseName, "mp3")
                    tempOutputFile = generatedTmp
                    generatedTmp
                }

                val ok = FfmpegProcessor.getInstance().extractAudioToMp3(inputFile, outputFile)
                if (!ok) {
                    extractAudioEvent.postValue(Pair(false, ""))
                    return@launch
                }

                if (useDirectFileOutput) {
                    fileUtil.scanFile(appContext, outputFile)
                    refreshListInternal()
                    extractAudioEvent.postValue(Pair(true, outputFile.name))
                } else {
                    val finalDest = if (Build.VERSION.SDK_INT == Build.VERSION_CODES.Q) {
                        File(
                            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                            outputFile.name
                        )
                    } else {
                        FileUtil.buildUniqueFile(targetDir, baseName, "mp3")
                    }
                    val moved = fileUtil.moveMedia(appContext, outputFile.toUri(), finalDest.toUri())
                    refreshListInternal()
                    extractAudioEvent.postValue(Pair(moved, finalDest.name))
                }
            } catch (_: Throwable) {
                extractAudioEvent.postValue(Pair(false, ""))
            } finally {
                tempInputFile?.delete()
                tempOutputFile?.let { if (it.exists()) it.delete() }
                _isLoading.postValue(false)
            }
        }
    }

    fun deleteVideo(context: Context, video: LocalVideo) {
        viewModelScope.launch(Dispatchers.IO) {
            val target = allRawVideos.find { it.uri == video.uri } ?: video
            val deleted = fileUtil.deleteMedia(context, target.uri)
            if (deleted) {
                playbackStateRepository.removeResumePosition(target.uri.toString())
                allRawVideos = allRawVideos.filterNot { it.uri == target.uri }
                applyFilterAndSort()
            } else {
                refreshListInternal()
            }
        }
    }

    fun renameVideo(context: Context, uri: Uri, newName: String) {
        val trimmed = newName.trim()
        if (trimmed.isEmpty()) {
            renameErrorEvent.postValue(FILE_INVALID_ERROR_CODE)
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            val targetName = fileUtil.buildRenameTargetName(context, uri, trimmed)
            if (targetName == null) {
                renameErrorEvent.postValue(FILE_INVALID_ERROR_CODE)
                return@launch
            }
            val exists = fileUtil.isUriExists(context, uri)
            if (!exists) {
                renameErrorEvent.postValue(FILE_INVALID_ERROR_CODE)
                return@launch
            }
            val isFileWithNameNotExists =
                fileUtil.isFileWithNameNotExists(context, uri, targetName)
            if (!isFileWithNameNotExists) {
                renameErrorEvent.postValue(FILE_EXIST_ERROR_CODE)
                return@launch
            }
            val oldResume = playbackStateRepository.getResumeRecord(uri.toString())
            val newMediaNameUri = fileUtil.renameMedia(context, uri, trimmed)
            if (newMediaNameUri != null) {
                if (oldResume != null) {
                    playbackStateRepository.removeResumePosition(uri.toString())
                    playbackStateRepository.saveResumePosition(
                        newMediaNameUri.second.toString(),
                        oldResume.positionMs,
                        oldResume.durationMs
                    )
                }
                refreshListInternal()
            } else {
                renameErrorEvent.postValue(FILE_INVALID_ERROR_CODE)
            }
        }
    }

    fun setLoading(loading: Boolean) {
        _isLoading.postValue(loading)
    }

    fun findVideoByName(downloadFilename: String?): Observable<LocalVideo> {
        return Observable.create { emitter ->
            if (downloadFilename.isNullOrBlank()) {
                emitter.onComplete()
                return@create
            }
            val videos = getFilesList()
            val targetName = File(downloadFilename).name
            val found = videos.find { it.name.contains(targetName) }
            if (found != null) {
                emitter.onNext(found)
            }
            emitter.onComplete()
        }
    }
}
