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
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

class SendViewModel(application: Application) : AndroidViewModel(application) {
    private val _files = MutableStateFlow<List<SelectedFile>>(emptyList())
    val files = _files.asStateFlow()

    private val _failedCount = MutableStateFlow(0)
    val failedCount = _failedCount.asStateFlow()

    private val _session = MutableStateFlow(ConnectionService.hostSession)
    val session = _session.asStateFlow()

    fun createSession() {
        val selected = _files.value
        if (selected.isEmpty()) return
        val sizes = selected.mapNotNull { it.sizeBytes }
        val total = if (sizes.size == selected.size) sizes.sum() else null
        _session.value = PairingPayload.create(Build.MODEL, selected.size, total)
    }

    fun clearSession() {
        _session.value = null
    }

    fun add(uris: List<Uri>) {
        viewModelScope.launch {
            val resolver = getApplication<Application>().contentResolver
            val read = uris.mapNotNull { resolver.readSelectedFile(it) }
            _failedCount.value = uris.size - read.size
            _files.update { old -> (old + read).distinctBy { it.uri } }
            clearSession()
        }
    }

    fun remove(file: SelectedFile) {
        _files.update { it - file }
    }
}
