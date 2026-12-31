package com.qrstream.hybrid.ui

import android.app.Application
import android.net.Uri
import android.os.Build
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.qrstream.hybrid.connection.ConnectionService
import com.qrstream.hybrid.pairing.PairingPayload
import com.qrstream.hybrid.transfer.SelectedFile
import com.qrstream.hybrid.transfer.readSelectedFile
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

class SendViewModel(application: Application) : AndroidViewModel(application) {
    private val _files = MutableStateFlow<List<SelectedFile>>(emptyList())
    val files = _files.asStateFlow()

    private val _failedCount = MutableStateFlow(0)
    val failedCount = _failedCount.asStateFlow()

    private val _session = MutableStateFlow(ConnectionService.hostSession)
    val session = _session.asStateFlow()

    init {
        // A QR code stays on screen only while its session is open.
        ConnectionService.openSession.onEach {
            if (_session.value?.sessionId != ConnectionService.openSession.value) {
                _session.value = null
            }
        }.launchIn(viewModelScope)
    }

    fun createSession() {
        val selected = _files.value
        if (selected.isEmpty()) return
        val sizes = selected.mapNotNull { it.sizeBytes }
        val total = if (sizes.size == selected.size) sizes.sum() else null
        val created = PairingPayload.create(Build.MODEL, selected.size, total)
        ConnectionService.open(created.sessionId) // This button press allows hosting.
        _session.value = created
    }

    /** Ends the session for good and shows the file list again. */
    fun cancelSession() {
        ConnectionService.stop()
        _session.value = null
    }

    fun add(uris: List<Uri>) {
        viewModelScope.launch {
            val resolver = getApplication<Application>().contentResolver
            val read = uris.mapNotNull { resolver.readSelectedFile(it) }
            _failedCount.value = uris.size - read.size
            _files.update { old -> (old + read).distinctBy { it.uri } }
            _session.value = null
        }
    }

    fun remove(file: SelectedFile) {
        _files.update { it - file }
    }
}
