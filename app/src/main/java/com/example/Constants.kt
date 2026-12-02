package com.example

/**
 * Centralized API constants initialized from BuildConfig via the Secrets Gradle Plugin (.env).
 */
object Constants {
    const val YOUTUBE_API_BASE_URL: String = "https://www.googleapis.com/youtube/v3/"

    val YOUTUBE_API_KEY: String
        get() = BuildConfig.YOUTUBE_API_KEY

    val isYouTubeApiKeyConfigured: Boolean
        get() = YOUTUBE_API_KEY.isNotBlank() && YOUTUBE_API_KEY != "MY_YOUTUBE_API_KEY"
}
