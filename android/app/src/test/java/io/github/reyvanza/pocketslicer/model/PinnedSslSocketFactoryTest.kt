package io.github.reyvanza.pocketslicer.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import javax.net.ssl.SSLSocketFactory

class PinnedSslSocketFactoryTest {
    private class Recording : SSLSocketFactory() {
        var wrapped: Socket? = null
        var host: String? = null
        override fun getDefaultCipherSuites(): Array<String> = emptyArray()
        override fun getSupportedCipherSuites(): Array<String> = emptyArray()
        override fun createSocket(s: Socket, host: String, port: Int, autoClose: Boolean): Socket {
            wrapped = s
            this.host = host
            return s
        }
        override fun createSocket(host: String?, port: Int): Socket = throw UnsupportedOperationException()
        override fun createSocket(host: String?, port: Int, localHost: InetAddress?, localPort: Int): Socket = throw UnsupportedOperationException()
        override fun createSocket(host: InetAddress?, port: Int): Socket = throw UnsupportedOperationException()
        override fun createSocket(address: InetAddress?, port: Int, localAddress: InetAddress?, localPort: Int): Socket = throw UnsupportedOperationException()
    }

    private fun ip(text: String) = InetAddress.getByName(text)

    @Test fun aSocketAlreadyOnTheCheckedAddressIsKept() {
        ServerSocket(0).use { server ->
            val plain = Socket()
            plain.connect(InetSocketAddress(ip("127.0.0.1"), server.localPort), 2000)
            val recording = Recording()
            val result = PinnedSslSocketFactory(recording, listOf(ip("127.0.0.1")), 2000).createSocket(plain, "files.example", server.localPort, true)
            assertSame(plain, result)
            assertEquals("files.example", recording.host)
            plain.close()
        }
    }

    @Test fun aSocketOnAnotherAddressIsReplacedByOneOnTheCheckedAddress() {
        ServerSocket(0).use { server ->
            val other = Socket()
            other.connect(InetSocketAddress(ip("127.0.0.1"), server.localPort), 2000)
            other.soTimeout = 1234
            val recording = Recording()
            val result = PinnedSslSocketFactory(recording, listOf(ip("127.0.0.2")), 2000).createSocket(other, "files.example", server.localPort, true)
            assertNotSame(other, result)
            assertTrue(other.isClosed)
            assertEquals(ip("127.0.0.2"), result.inetAddress)
            assertEquals(1234, result.soTimeout)
            assertEquals("files.example", recording.host)
            result.close()
        }
    }

    @Test fun anUnconnectedSocketIsReplaced() {
        ServerSocket(0).use { server ->
            val result = PinnedSslSocketFactory(Recording(), listOf(ip("127.0.0.1")), 2000).createSocket(Socket(), "files.example", server.localPort, true)
            assertTrue(result.isConnected)
            assertEquals(ip("127.0.0.1"), result.inetAddress)
            result.close()
        }
    }

    @Test fun theNextCheckedAddressIsTriedWhenOneFails() {
        ServerSocket(0, 50, ip("127.0.0.1")).use { server ->
            val result = PinnedSslSocketFactory(Recording(), listOf(ip("::1"), ip("127.0.0.1")), 2000).createSocket(Socket(), "files.example", server.localPort, true)
            assertEquals(ip("127.0.0.1"), result.inetAddress)
            result.close()
        }
    }

    @Test fun allCheckedAddressesFailingIsAnIoError() {
        val closed = ServerSocket(0, 50, ip("127.0.0.1")).also { it.close() }
        try {
            PinnedSslSocketFactory(Recording(), listOf(ip("127.0.0.1")), 2000).createSocket(Socket(), "files.example", closed.localPort, true)
            fail("expected an IOException")
        } catch (e: IOException) {
            assertTrue(true)
        }
    }
}
