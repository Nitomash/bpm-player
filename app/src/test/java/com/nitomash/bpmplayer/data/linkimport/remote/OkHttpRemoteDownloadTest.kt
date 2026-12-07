package com.nitomash.bpmplayer.data.linkimport.remote

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.asResponseBody
import okio.Buffer
import okio.Source
import okio.Timeout
import okio.buffer
import org.junit.Assert.assertTrue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertArrayEquals
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class OkHttpRemoteDownloadTest {
    @Test
    fun `copy returns all bytes and reports progress`() = runBlocking {
        val bytes = ByteArray(100_000) { (it % 251).toByte() }
        val response = response(Buffer().write(bytes).asResponseBody())
        val output = ByteArrayOutputStream()
        val progress = mutableListOf<Long>()

        OkHttpRemoteDownload(response).copyTo(output) { progress += it }

        assertArrayEquals(bytes, output.toByteArray())
        assertEquals(bytes.size.toLong(), progress.last())
    }

    @Test
    fun `read failure is propagated to caller`() = runBlocking {
        val source = object : Source {
            override fun read(sink: Buffer, byteCount: Long): Long = throw IOException("read failed")
            override fun timeout(): Timeout = Timeout.NONE
            override fun close() = Unit
        }

        val error = runCatching {
            OkHttpRemoteDownload(response(source.buffer().asResponseBody())).copyTo(ByteArrayOutputStream()) {}
        }.exceptionOrNull()

        assertTrue(error is IOException)
    }

    @Test
    fun `cancellation closes a blocked response and finishes copying`() = runBlocking {
        val entered = CountDownLatch(1)
        val closed = CountDownLatch(1)
        val source = object : Source {
            override fun read(sink: Buffer, byteCount: Long): Long {
                entered.countDown()
                closed.await()
                return -1
            }

            override fun timeout(): Timeout = Timeout.NONE
            override fun close() { closed.countDown() }
        }
        val response = response(source.buffer().asResponseBody())
        val copying = async { OkHttpRemoteDownload(response).copyTo(ByteArrayOutputStream()) {} }

        assertTrue(withContext(Dispatchers.IO) { entered.await(2, TimeUnit.SECONDS) })
        withTimeout(2_000) { copying.cancelAndJoin() }
        assertTrue(closed.await(2, TimeUnit.SECONDS))
    }

    private fun response(body: okhttp3.ResponseBody): Response = Response.Builder()
        .request(Request.Builder().url("https://example.test/file").build())
        .protocol(Protocol.HTTP_1_1)
        .code(200)
        .message("OK")
        .body(body)
        .build()
}
