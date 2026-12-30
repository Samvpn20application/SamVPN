package dev.cluvex.zedsecure.platform

import dev.cluvex.zedsecure.ui.platform.TvReceiveSession
import dev.cluvex.zedsecure.ui.platform.TvSendResult
import dev.cluvex.zedsecure.ui.platform.TvTransferBackend
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** [TvTransfer] behind the common [TvTransferBackend]; [prepare] can bind a client socket to the Wi-Fi network. */
class JvmTvTransferBackend(private val prepare: (java.net.Socket) -> Unit = {}) : TvTransferBackend {
    override fun lanAddress(): String? = LanAddresses.ipv4().sortedBy { if (it.startsWith("192.168.")) 0 else if (it.startsWith("10.")) 1 else 2 }.firstOrNull()

    override fun startReceiver(onPayload: (String) -> Boolean, onFinish: (Boolean) -> Unit): TvReceiveSession? {
        val host = lanAddress() ?: return null
        val r = TvTransfer.startReceiver(host, onPayload, onFinish) ?: return null
        return TvReceiveSession(r.target.url, host, r.port, r.code, r.deadline) { r.stop() }
    }

    override suspend fun send(target: String, code: String?, payload: String): TvSendResult = withContext(Dispatchers.IO) {
        val t = TvTransfer.parse(target, code) ?: return@withContext TvSendResult.BadTarget
        when (TvTransfer.send(t, payload, prepare)) {
            TvTransfer.SendResult.Ok -> TvSendResult.Ok
            TvTransfer.SendResult.WrongCode -> TvSendResult.WrongCode
            TvTransfer.SendResult.Unreachable -> TvSendResult.Unreachable
            TvTransfer.SendResult.Timeout -> TvSendResult.Timeout
            TvTransfer.SendResult.Rejected -> TvSendResult.Rejected
            TvTransfer.SendResult.TooLarge -> TvSendResult.TooLarge
            TvTransfer.SendResult.Expired -> TvSendResult.Expired
        }
    }
}
