package com.audiobookdownloader

import android.content.Context
import android.media.MediaPlayer

internal typealias ServicePlaybackEngine = MediaPlayer

@Suppress("UNUSED_PARAMETER")
internal fun newPlaybackEngine(context: Context) = MediaPlayer()
