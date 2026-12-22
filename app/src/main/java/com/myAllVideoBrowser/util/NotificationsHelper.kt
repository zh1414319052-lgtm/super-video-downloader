package com.myAllVideoBrowser.util

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import com.myAllVideoBrowser.R
import com.myAllVideoBrowser.ui.main.home.MainActivity
import com.myAllVideoBrowser.util.downloaders.NotificationReceiver
import com.myAllVideoBrowser.util.downloaders.generic_downloader.models.VideoTaskItem
import com.myAllVideoBrowser.util.downloaders.generic_downloader.models.VideoTaskState
import com.myAllVideoBrowser.util.downloaders.youtubedl_downloader.YoutubeDlDownloaderWorker
import java.io.File
import javax.inject.Singleton

@Singleton
class NotificationsHelper(private val context: Context) {
    companion object {
        const val NOTIFICATION_CHANNEL_ID = "NOTIFICATION_CHANNEL_ID_ALL_DOWNLOADER"
    }

    private val notificationManager =
        context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

    init {
        createChannel(context)
    }

    fun createNotificationBuilder(task: VideoTaskItem): Pair<Int, NotificationCompat.Builder> {
        val l10nContext = AppLanguageHelper.localizedContext(context)
        val taskPercent = if (task.percentFromBytes == 0F) task.percent else task.percentFromBytes

        val builder = NotificationCompat.Builder(
            context, NOTIFICATION_CHANNEL_ID
        ).setOnlyAlertOnce(true)

        builder.setContentTitle(File(task.fileName).name).setContentText(task.lineInfo)
            .setSmallIcon(android.R.drawable.stat_sys_download).setOngoing(false)
            .setProgress(100, taskPercent.toInt(), false).addAction(notificationActionOpen(false, l10nContext = l10nContext))

        when (task.taskState) {
            VideoTaskState.PREPARE -> {
                builder.setSubText(l10nContext.getString(R.string.download_preparing))
                    .setProgress(0, 0, true)
                builder.setOngoing(false).setSmallIcon(android.R.drawable.stat_sys_download_done)
                builder.addAction(createCancelBroadcastMessage(task.mId, l10nContext))
            }

            VideoTaskState.PENDING -> {
                builder.setSubText(l10nContext.getString(R.string.download_pending))
                    .setProgress(0, 0, true)
                builder.setOngoing(false).setSmallIcon(android.R.drawable.stat_sys_download_done)
                builder.addAction(createCancelBroadcastMessage(task.mId, l10nContext))
            }

            VideoTaskState.DOWNLOADING -> {
                builder.setSubText(l10nContext.getString(R.string.download_downloading))
                    .setProgress(100, taskPercent.toInt(), false)
                builder.setOngoing(false).setSmallIcon(android.R.drawable.stat_sys_download)
                if (task.isLive) {
                    builder.addAction(createStopAndSaveBroadcastMessage(task.mId, l10nContext))
                } else if (!task.lineInfo.contains("merging", true)) {
                    builder.addAction(createPauseBroadcastMessage(task.mId, l10nContext))
                }
                builder.addAction(createCancelBroadcastMessage(task.mId, l10nContext))
            }

            VideoTaskState.PAUSE -> {
                builder.setSubText(l10nContext.getString(R.string.download_paused))
                builder.setProgress(100, taskPercent.toInt(), false)
                builder.setOngoing(false).setSmallIcon(android.R.drawable.stat_sys_download)
                builder.addAction(createResumeBroadcastMessage(task.mId, l10nContext))
                builder.addAction(createCancelBroadcastMessage(task.mId, l10nContext))
            }

            VideoTaskState.SUCCESS -> {
                builder.clearActions()
                val actionOpenInApp = notificationActionOpen(true, l10nContext = l10nContext)
                val actionWatch = notificationActionWatch(task.fileName, l10nContext)
                val actionWatchIntent = notificationIntentWatch(task.fileName)

                builder.setContentIntent(actionWatchIntent)
                builder.setSubText(l10nContext.getString(R.string.download_success))
                    .setProgress(0, 0, false)
                builder.setOngoing(false).setSmallIcon(android.R.drawable.stat_sys_download_done)
                builder.addAction(actionOpenInApp).addAction(actionWatch)
            }

            VideoTaskState.ERROR, VideoTaskState.ENOSPC -> {
                builder.clearActions()
                val action = notificationActionOpen(true, isError = true, l10nContext = l10nContext)

                val errorText = l10nContext.getString(R.string.download_error)
                builder.setSubText(errorText)
                builder.setContentText("$errorText " + task.errorMessage)
                    .setProgress(100, taskPercent.toInt(), false)
                builder.setOngoing(false).setSmallIcon(android.R.drawable.stat_sys_download_done)
                builder.addAction(action)
                builder.addAction(createResumeBroadcastMessage(task.mId, l10nContext))
            }

            VideoTaskState.CANCELED -> {
                builder.setSubText(l10nContext.getString(R.string.download_canceled))
                builder.setProgress(0, 0, false)
                builder.setOngoing(false).setSmallIcon(android.R.drawable.stat_sys_download)
            }

            else -> {}
        }

        return Pair(task.mId.hashCode(), builder)
    }

    fun showNotification(builderPair: Pair<Int, NotificationCompat.Builder>) {
        notificationManager.notify(builderPair.first, builderPair.second.build())
    }

    fun hideNotification(id: Int) {
        notificationManager.cancel(id)
    }


    private fun notificationActionOpen(
        isFinished: Boolean,
        isError: Boolean = false,
        l10nContext: Context = AppLanguageHelper.localizedContext(context)
    ): NotificationCompat.Action {
        val intent = Intent(
            context, MainActivity::class.java
        )

        intent.putExtra(YoutubeDlDownloaderWorker.IS_FINISHED_DOWNLOAD_ACTION_KEY, isFinished)
        intent.putExtra(YoutubeDlDownloaderWorker.IS_FINISHED_DOWNLOAD_ACTION_ERROR_KEY, isError)


        val pendingIntent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            PendingIntent.getActivity(
                context, if (isFinished) 0 else 2, intent, PendingIntent.FLAG_MUTABLE
            )
        } else {
            PendingIntent.getActivity(
                context, if (isFinished) 0 else 2, intent, PendingIntent.FLAG_UPDATE_CURRENT
            )
        }
        return NotificationCompat.Action(
            android.R.drawable.stat_sys_download_done,
            l10nContext.getString(R.string.download_open_in_app),
            pendingIntent
        )
    }

    private fun notificationActionWatch(
        filename: String,
        l10nContext: Context = AppLanguageHelper.localizedContext(context)
    ): NotificationCompat.Action {
        return NotificationCompat.Action(
            android.R.drawable.stat_sys_download_done,
            l10nContext.getString(R.string.download_watch_in_app),
            notificationIntentWatch(filename)
        )
    }

    private fun notificationIntentWatch(filename: String): PendingIntent {
        val filenameFixed = File(filename).name
        val intent = Intent(
            context, MainActivity::class.java
        )
        intent.putExtra(YoutubeDlDownloaderWorker.IS_FINISHED_DOWNLOAD_ACTION_KEY, true)
            .putExtra(YoutubeDlDownloaderWorker.DOWNLOAD_FILENAME_KEY, filenameFixed)

        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            PendingIntent.getActivity(
                context, 777, intent, PendingIntent.FLAG_MUTABLE
            )
        } else {
            PendingIntent.getActivity(
                context, 777, intent, PendingIntent.FLAG_UPDATE_CURRENT
            )
        }
    }

    private fun createCancelBroadcastMessage(
        taskId: String,
        l10nContext: Context = AppLanguageHelper.localizedContext(context)
    ): NotificationCompat.Action {
        val intent = Intent(context, NotificationReceiver::class.java)
        intent.putExtra(NotificationReceiver.TASK_ID, taskId)
        intent.action = NotificationReceiver.ACTION_CANCEL

        return NotificationCompat.Action(
            android.R.drawable.stat_sys_download_done,
            l10nContext.getString(R.string.progress_menu_cancel),
            createActionIntent(intent, taskId.hashCode())
        )
    }

    private fun createStopAndSaveBroadcastMessage(
        taskId: String,
        l10nContext: Context = AppLanguageHelper.localizedContext(context)
    ): NotificationCompat.Action {
        val intent = Intent(context, NotificationReceiver::class.java)
        intent.putExtra(NotificationReceiver.TASK_ID, taskId)
        intent.action = NotificationReceiver.ACTION_STOP_AND_SAVE

        return NotificationCompat.Action(
            android.R.drawable.stat_sys_download_done,
            l10nContext.getString(R.string.progress_menu_stop_and_save),
            createActionIntent(intent, taskId.hashCode())!!
        )
    }

    private fun createPauseBroadcastMessage(
        taskId: String,
        l10nContext: Context = AppLanguageHelper.localizedContext(context)
    ): NotificationCompat.Action {
        val intent = Intent(context, NotificationReceiver::class.java)
        intent.putExtra(NotificationReceiver.TASK_ID, taskId)
        intent.action = NotificationReceiver.ACTION_PAUSE

        return NotificationCompat.Action(
            android.R.drawable.stat_sys_download_done,
            l10nContext.getString(R.string.progress_menu_pause),
            createActionIntent(intent, taskId.hashCode())!!
        )
    }

    private fun createResumeBroadcastMessage(
        taskId: String,
        l10nContext: Context = AppLanguageHelper.localizedContext(context)
    ): NotificationCompat.Action {
        val intent = Intent(context, NotificationReceiver::class.java)
        intent.putExtra(NotificationReceiver.TASK_ID, taskId)
        intent.action = NotificationReceiver.ACTION_RESUME

        return NotificationCompat.Action(
            android.R.drawable.stat_sys_download_done,
            l10nContext.getString(R.string.progress_menu_resume),
            createActionIntent(intent, taskId.hashCode())!!
        )
    }

    private fun createActionIntent(actionIntent: Intent, requestCode: Int): PendingIntent? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            PendingIntent.getBroadcast(
                context, requestCode, actionIntent, PendingIntent.FLAG_MUTABLE
            )
        } else {
            PendingIntent.getBroadcast(
                context, requestCode, actionIntent, PendingIntent.FLAG_UPDATE_CURRENT
            )
        }
    }

    private fun createChannel(appContext: Context) {
        // Make a channel if necessary
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val l10nContext = AppLanguageHelper.localizedContext(appContext)
            val name = l10nContext.getString(R.string.app_name)
            val importance = NotificationManager.IMPORTANCE_HIGH
            val channel = NotificationChannel(NOTIFICATION_CHANNEL_ID, name, importance)
            channel.setSound(null, null)

            channel.description =
                l10nContext.getString(R.string.app_download_channel_description)
            // Add the channel
            notificationManager.createNotificationChannel(channel)
        }
    }
}