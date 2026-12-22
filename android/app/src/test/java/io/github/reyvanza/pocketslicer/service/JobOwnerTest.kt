package io.github.reyvanza.pocketslicer.service

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class JobOwnerTest {
    private val dead = mutableSetOf<String>()
    private val owner = JobOwner<String> { it !in dead }

    @Test fun aJobWhoseScreenIsStillThereIsNotGivenToAnotherScreen() {
        owner.started("first")
        assertFalse(owner.claim("second"))
        assertFalse(owner.claim("third"))
        assertTrue(owner.claim("first"))
    }

    @Test fun aJobWhoseProcessDiedGoesToTheFirstScreenThatAsks() {
        owner.started("first")
        dead += "first"
        assertTrue(owner.claim("second"))
        assertFalse(owner.claim("third"))
        assertTrue(owner.claim("second"))
    }

    @Test fun aJobWhoseScreenLeftGoesToTheNextScreenThatAsks() {
        owner.started("first")
        owner.left("other")
        assertFalse(owner.claim("second"))
        owner.left("first")
        assertTrue(owner.claim("second"))
        owner.left("second")
        assertTrue(owner.claim("third"))
    }

    @Test fun aJobStartedByNobodyKnownCanBeTaken() {
        owner.started(null)
        assertTrue(owner.claim("second"))
        assertFalse(owner.claim("third"))
    }

    @Test fun theOwnerIsForgottenWhenTheJobEnds() {
        owner.started("first")
        owner.ended()
        assertTrue(owner.claim("second"))
    }
}
