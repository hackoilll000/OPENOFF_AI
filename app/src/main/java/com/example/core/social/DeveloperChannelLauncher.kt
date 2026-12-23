package com.example.core.social

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri

sealed class YouTubeLaunchResult {
    data object OpenedYouTubeApp : YouTubeLaunchResult()
    data object OpenedBrowser : YouTubeLaunchResult()
    data object Failed : YouTubeLaunchResult()
}

object DeveloperChannelLauncher {
    const val DEVELOPER_DISPLAY_NAME = "TRB Fire Ops"
    const val YOUTUBE_PACKAGE = "com.google.android.youtube"
    const val OFFICIAL_YOUTUBE_URL = "https://youtube.com/@trbfireops?si=guiDun6X6PYZ9Ri8"

    /**
     * Opens the official TRB Fire Ops YouTube channel directly in the YouTube app if available,
     * otherwise falls back cleanly to a supported HTTPS browser without claiming automatic subscription.
     */
    fun openYouTubeChannel(
        context: Context,
        channelUrl: String = OFFICIAL_YOUTUBE_URL,
        startActivityFn: (Intent) -> Unit = { context.startActivity(it) },
    ): YouTubeLaunchResult {
        val parsedUri = Uri.parse(channelUrl)
        val pm = context.packageManager

        val youtubeAppIntent = Intent(Intent.ACTION_VIEW, parsedUri).apply {
            setPackage(YOUTUBE_PACKAGE)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val canOpenYouTubeApp = runCatching {
            youtubeAppIntent.resolveActivity(pm) != null
        }.getOrDefault(false)

        if (canOpenYouTubeApp) {
            val launched = runCatching {
                startActivityFn(youtubeAppIntent)
            }.isSuccess
            if (launched) return YouTubeLaunchResult.OpenedYouTubeApp
        }

        val browserIntent = Intent(Intent.ACTION_VIEW, parsedUri).apply {
            addCategory(Intent.CATEGORY_BROWSABLE)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val canOpenBrowser = runCatching {
            browserIntent.resolveActivity(pm) != null
        }.getOrDefault(false)

        if (canOpenBrowser) {
            return try {
                startActivityFn(browserIntent)
                YouTubeLaunchResult.OpenedBrowser
            } catch (_: ActivityNotFoundException) {
                YouTubeLaunchResult.Failed
            } catch (_: Throwable) {
                YouTubeLaunchResult.Failed
            }
        }

        // Last-chance implicit ACTION_VIEW without BROWSABLE category restriction
        val genericIntent = Intent(Intent.ACTION_VIEW, parsedUri).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return if (runCatching { genericIntent.resolveActivity(pm) != null }.getOrDefault(false)) {
            if (runCatching { startActivityFn(genericIntent) }.isSuccess) {
                YouTubeLaunchResult.OpenedBrowser
            } else {
                YouTubeLaunchResult.Failed
            }
        } else {
            YouTubeLaunchResult.Failed
        }
    }
}
