package com.qrstream.hybrid.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import com.qrstream.hybrid.connection.ConnectionService
import com.qrstream.hybrid.pairing.PairingPayload

/** UI side of the connection. ConnectionService owns the connection itself. */
class ConnectionViewModel(application: Application) : AndroidViewModel(application) {
    val state = ConnectionService.state

    fun start(session: PairingPayload, host: Boolean) {
        ConnectionService.start(getApplication<Application>(), session, host)
    }

    fun retry() {
        ConnectionService.retry(getApplication<Application>())
    }

    fun stop() {
        ConnectionService.stop()
    }
}
