package io.github.reyvanza.pocketslicer.model

import io.github.reyvanza.pocketslicer.R
import io.github.reyvanza.pocketslicer.text.Texts
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import javax.net.ssl.SSLSocketFactory

class PinnedSslSocketFactory(
    private val delegate: SSLSocketFactory,
    private val pinned: List<InetAddress>,
    private val connectTimeoutMs: Int,
) : SSLSocketFactory() {
    init {
        require(pinned.isNotEmpty()) { "No pinned address" }
    }

    override fun getDefaultCipherSuites(): Array<String> = delegate.defaultCipherSuites

    override fun getSupportedCipherSuites(): Array<String> = delegate.supportedCipherSuites

    override fun createSocket(s: Socket, host: String, port: Int, autoClose: Boolean): Socket {
        val peer = s.inetAddress
        val base = if (s.isConnected && peer != null && pinned.contains(peer)) {
            s
        } else {
            val timeout = s.soTimeout
            runCatching { s.close() }
            connectPinned(port).also { it.soTimeout = timeout }
        }
        return delegate.createSocket(base, host, port, autoClose)
    }

    override fun createSocket(host: String, port: Int): Socket = createSocket(connectPinned(port), host, port, true)

    override fun createSocket(host: String, port: Int, localHost: InetAddress?, localPort: Int): Socket = createSocket(host, port)

    override fun createSocket(host: InetAddress, port: Int): Socket = createSocket(connectPinned(port), host.hostName, port, true)

    override fun createSocket(address: InetAddress, port: Int, localAddress: InetAddress?, localPort: Int): Socket = createSocket(address, port)

    private fun connectPinned(port: Int): Socket {
        var failure: IOException? = null
        for (address in pinned) {
            val socket = Socket()
            try {
                socket.connect(InetSocketAddress(address, port), connectTimeoutMs)
                return socket
            } catch (e: IOException) {
                runCatching { socket.close() }
                failure = e
            }
        }
        throw failure ?: IOException(Texts.of(R.string.download_no_connection))
    }
}
