package io.github.reyvanza.pocketslicer.model

import io.github.reyvanza.pocketslicer.model.UriPolicy.Incoming
import org.junit.Assert.assertEquals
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

    @Test fun aViewedFileIsOpened() {
        assertEquals(Incoming.VIEWED_FILE, UriPolicy.incoming(VIEW, "model/obj", null, false))
        assertEquals(Incoming.VIEWED_FILE, UriPolicy.incoming(VIEW, "text/plain", "https://a.example/x.stl", false))
        assertEquals(Incoming.VIEWED_FILE, UriPolicy.incoming(VIEW, null, null, false))
    }

    @Test fun aSharedFileIsOpened() {
        assertEquals(Incoming.SHARED_FILE, UriPolicy.incoming(SEND, "application/octet-stream", null, true))
        assertEquals(Incoming.SHARED_FILE, UriPolicy.incoming(SEND, "model/obj", "cube.obj", true))
        assertEquals(Incoming.SHARED_FILE, UriPolicy.incoming(SEND, null, null, true))
        assertEquals(Incoming.SHARED_FILE, UriPolicy.incoming(SEND, "model/stl", null, false))
    }

    @Test fun sharedTextIsALink() {
        assertEquals(Incoming.LINK, UriPolicy.incoming(SEND, "text/plain", "https://a.example/x.stl", false))
        assertEquals(Incoming.LINK, UriPolicy.incoming(SEND, "TEXT/PLAIN", "see https://a.example/x.stl", true))
        assertEquals(Incoming.LINK, UriPolicy.incoming(SEND, "text/plain", null, false))
        assertEquals(Incoming.LINK, UriPolicy.incoming(SEND, "text/plain", "  ", false))
        assertEquals(Incoming.LINK, UriPolicy.incoming(SEND, "text/plain", "cube.obj", false))
    }

    @Test fun aTextFileSharedWithoutTextIsOpenedAsAFile() {
        assertEquals(Incoming.SHARED_FILE, UriPolicy.incoming(SEND, "text/plain", null, true))
        assertEquals(Incoming.SHARED_FILE, UriPolicy.incoming(SEND, "text/plain", " \n", true))
        assertEquals(Incoming.SHARED_FILE, UriPolicy.incoming(SEND, "text/x-obj", "", true))
        // Some apps put the file's name or a caption in the text.
        assertEquals(Incoming.SHARED_FILE, UriPolicy.incoming(SEND, "text/plain", "cube.obj", true))
        assertEquals(Incoming.SHARED_FILE, UriPolicy.incoming(SEND, "text/plain", "Sent from my phone", true))
        // With a link in the text, the link is what was shared (a browser attaches a picture of the page).
        assertEquals(Incoming.LINK, UriPolicy.incoming(SEND, "text/plain", "Cube https://a.example/cube.obj", true))
    }

    @Test fun otherActionsDoNothing() {
        for (action in listOf(null, "", "android.intent.action.MAIN", "android.intent.action.SEND_MULTIPLE", "android.intent.action.EDIT")) {
            assertEquals(action.toString(), Incoming.NOTHING, UriPolicy.incoming(action, "text/plain", "https://a.example/x.stl", true))
        }
    }

    private companion object {
        const val VIEW = "android.intent.action.VIEW"
        const val SEND = "android.intent.action.SEND"
    }
}
