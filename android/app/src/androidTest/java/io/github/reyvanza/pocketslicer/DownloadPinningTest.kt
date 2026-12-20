package io.github.reyvanza.pocketslicer

import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.reyvanza.pocketslicer.model.UrlConnectionFetch
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DownloadPinningTest {
    @Test fun aRealHttpsRequestWorksThroughThePinnedConnection() {
        val reply = UrlConnectionFetch().get("https://github.com/robots.txt")
        try {
            assertEquals(200, reply.status)
        } finally {
            reply.close()
        }
    }
}
