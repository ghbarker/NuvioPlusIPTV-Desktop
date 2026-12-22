package com.nuvio.app.features.trailer

data class TrailerPlaybackSource(
    val videoUrl: String,
    val audioUrl: String? = null,
    val captions: List<TrailerCaption> = emptyList(),
)

/** A separate caption track supplied with the video. URLs are short-lived. */
data class TrailerCaption(val url: String, val language: String, val label: String, val generated: Boolean)
