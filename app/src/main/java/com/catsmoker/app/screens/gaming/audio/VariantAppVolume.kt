package com.catsmoker.app.screens.gaming.audio

import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Play has no privileged audio path, so the capability is settled before the first read. */
internal class VariantAppVolume @Inject constructor() {
    private val _capability = MutableStateFlow<Boolean?>(false)
    val capability: StateFlow<Boolean?> = _capability.asStateFlow()

    suspend fun run(uid: Int, expected: Int? = null, requested: Int? = null) =
        AppVolumeReply(AppVolumeStatus.UNSUPPORTED)
}
