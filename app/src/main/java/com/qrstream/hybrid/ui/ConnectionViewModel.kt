package com.qrstream.hybrid.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import com.qrstream.hybrid.connection.ConnectionRequest
import com.qrstream.hybrid.connection.ConnectionService

/** UI side of the connection. ConnectionService owns the connection itself. */
class ConnectionViewModel(application: Application) : AndroidViewModel(application) {
    val state = ConnectionService.state

    fun start(request: ConnectionRequest) {
        ConnectionService.start(getApplication<Application>(), request)
    }

    fun retry() {
        ConnectionService.retry(getApplication<Application>())
    }

    fun stop() {
        ConnectionService.stop()
    }
}
