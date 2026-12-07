package com.nitomash.bpmplayer.data.linkimport.remote

import com.nitomash.bpmplayer.domain.linkimport.RemoteDownload
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Response
import java.io.OutputStream
import java.io.IOException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

class OkHttpRemoteDownload(
    private val response: Response,
) : RemoteDownload {

    override val contentLength: Long? get() = response.body?.contentLength().takeIf { it != -1L }
    override val mimeType: String? get() = response.body?.contentType()?.toString()

    override suspend fun copyTo(
        output: OutputStream,
        onBytesCopied: suspend (downloadedBytes: Long) -> Unit,
    ) {
        suspendCancellableCoroutine { continuation ->
            val copying = CoroutineScope(continuation.context + Dispatchers.IO).launch {
                try {
                    val body = response.body ?: throw IOException("Empty download body")
                    body.byteStream().use { input ->
                        val buffer = ByteArray(64 * 1024)
                        var total = 0L
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val read = input.read(buffer)
                            if (read <= 0) break
                            output.write(buffer, 0, read)
                            total += read
                            onBytesCopied(total)
                        }
                        output.flush()
                    }
                    if (continuation.isActive) continuation.resume(Unit)
                } catch (error: Throwable) {
                    if (continuation.isActive) continuation.resumeWithException(error)
                }
            }
            continuation.invokeOnCancellation {
                close()
                copying.cancel()
            }
        }
    }

    override fun close() {
        runCatching { response.close() }
    }
}
