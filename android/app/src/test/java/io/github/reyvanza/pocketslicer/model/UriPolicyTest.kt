package io.github.reyvanza.pocketslicer.model

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UriPolicyTest {
    @Test fun onlyContentAddressesAreOpened() {
        assertTrue(UriPolicy.isOpenableScheme("content"))
        assertTrue(UriPolicy.isOpenableScheme("CONTENT"))
        for (other in listOf("file", "http", "https", "android.resource", "intent", "", null)) {
            assertFalse(other.toString(), UriPolicy.isOpenableScheme(other))
        }
    }
}
