package com.qrstream.hybrid.ui

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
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

    fun add(uris: List<Uri>) {
        viewModelScope.launch {
            val resolver = getApplication<Application>().contentResolver
            val read = uris.mapNotNull { resolver.readSelectedFile(it) }
            _failedCount.value = uris.size - read.size
            _files.update { old -> (old + read).distinctBy { it.uri } }
        }
    }

    fun remove(file: SelectedFile) {
        _files.update { it - file }
    }
}
