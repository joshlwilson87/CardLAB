package com.cardlab.android

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel

class StudioSession : ViewModel() {
    var editor by mutableStateOf<StudioEditorState?>(null)

    var canvaReturnRequested by mutableStateOf(false)

    fun open(seed: Playlist?) {
        editor = seed?.let { StudioEditorState(StudioTemplates.create(it.title, it.artwork, it.id)) }
    }
}
