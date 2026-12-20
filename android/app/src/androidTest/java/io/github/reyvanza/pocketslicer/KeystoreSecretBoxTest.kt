package io.github.reyvanza.pocketslicer

import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.reyvanza.pocketslicer.printer.KeystoreSecretBox
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class KeystoreSecretBoxTest {
    private val box = KeystoreSecretBox("pocketslicer-test-key")

    @Test
    fun sealedTextOpensAgainAndHidesTheOriginal() {
        val sealed = box.seal("my-moonraker-key")
        assertFalse(sealed.contains("my-moonraker-key"))
        assertEquals("my-moonraker-key", box.open(sealed))
    }

    @Test
    fun eachSealUsesADifferentNonce() {
        assertFalse(box.seal("same") == box.seal("same"))
    }

    @Test
    fun damagedOrForeignTextDoesNotOpen() {
        val sealed = box.seal("abc")
        assertNull(box.open(sealed.dropLast(4) + "AAAA"))
        assertNull(box.open("plain text"))
        assertNull(box.open("v1:only-one-part"))
    }
}
