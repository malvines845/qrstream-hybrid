package com.qrstream.hybrid.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.qrstream.hybrid.connection.WifiDirect
import com.qrstream.hybrid.pairing.PairingPayload
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Owns the connection so it survives rotation. Attempts never overlap. */
class ConnectionViewModel(application: Application) : AndroidViewModel(application) {
    private val _status = MutableStateFlow("Preparing…")
    val status = _status.asStateFlow()

    private var job: Job? = null
    private var target: Pair<PairingPayload, Boolean>? = null

    fun start(session: PairingPayload, host: Boolean) {
        if (target != session to host) launchAttempt(session, host)
    }

    fun retry() {
        target?.let { (session, host) -> launchAttempt(session, host) }
    }

    fun stop() {
        target = null
        job?.cancel()
    }

    private fun launchAttempt(session: PairingPayload, host: Boolean) {
        target = session to host
        val previous = job
        previous?.cancel()
        _status.value = "Preparing…"
        job = viewModelScope.launch(start = CoroutineStart.UNDISPATCHED) {
            withContext(NonCancellable) { previous?.join() }
            ensureActive()
            try {
                WifiDirect(getApplication<Application>())
                    .connect(session, host) { _status.value = it }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                ensureActive()
                _status.value = "Failed: ${e.message}. Press Retry."
            }
        }
    }
}
