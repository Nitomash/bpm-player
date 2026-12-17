package com.nitomash.bpmplayer.ui.editor

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

data class MassBpmOpenRequest(val sessionId: String, val sequence: String)

@Singleton
class MassBpmNavigation @Inject constructor() {
    private val requests = MutableSharedFlow<MassBpmOpenRequest>(replay = 1, extraBufferCapacity = 1)
    val openRequests = requests.asSharedFlow()

    fun open(id: String) {
        requests.tryEmit(MassBpmOpenRequest(id, UUID.randomUUID().toString()))
    }
}
