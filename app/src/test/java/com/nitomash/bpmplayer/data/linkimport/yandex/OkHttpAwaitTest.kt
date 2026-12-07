package com.nitomash.bpmplayer.data.linkimport.yandex

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.asResponseBody
import okio.Buffer
import okio.Source
import okio.Timeout
import okio.buffer
import org.junit.Assert.assertTrue
import com.nitomash.bpmplayer.domain.linkimport.PublicLinkException
import org.junit.Test

class OkHttpAwaitTest {
    @Test
    fun `download http error closes response and reports access denied`() {
        var closed = false
        val source = object : Source {
            override fun read(sink: Buffer, byteCount: Long): Long = -1
            override fun timeout(): Timeout = Timeout.NONE
            override fun close() { closed = true }
        }
        val response = Response.Builder()
            .request(Request.Builder().url("https://example.test/").build())
            .protocol(Protocol.HTTP_1_1)
            .code(403)
            .message("Forbidden")
            .body(source.buffer().asResponseBody())
            .build()

        val error = runCatching { requireDownloadResponse(response) }.exceptionOrNull()

        assertTrue(error is PublicLinkException.AccessDenied)
        assertTrue(closed)
    }

    @Test
    fun `response arriving after cancellation is closed`() = runBlocking {
        val call = FakeCall()
        var closed = false
        val source = object : Source {
            override fun read(sink: Buffer, byteCount: Long): Long = -1
            override fun timeout(): Timeout = Timeout.NONE
            override fun close() { closed = true }
        }
        val response = Response.Builder()
            .request(call.request())
            .protocol(Protocol.HTTP_1_1)
            .code(200)
            .message("OK")
            .body(source.buffer().asResponseBody())
            .build()
        val pending = async(start = CoroutineStart.UNDISPATCHED) { call.awaitResponse() }

        pending.cancelAndJoin()
        call.callback.onResponse(call, response)

        assertTrue(call.isCanceled())
        assertTrue(closed)
    }

    private class FakeCall : Call {
        lateinit var callback: Callback
        private var cancelled = false
        override fun request(): Request = Request.Builder().url("https://example.test/").build()
        override fun enqueue(responseCallback: Callback) { callback = responseCallback }
        override fun execute(): Response = error("unused")
        override fun cancel() { cancelled = true }
        override fun isExecuted(): Boolean = ::callback.isInitialized
        override fun isCanceled(): Boolean = cancelled
        override fun timeout(): Timeout = Timeout.NONE
        override fun clone(): Call = FakeCall()
    }
}
