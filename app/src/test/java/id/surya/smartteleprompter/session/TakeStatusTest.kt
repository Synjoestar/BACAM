package id.surya.smartteleprompter.session

import org.junit.Assert.*
import org.junit.Test

class TakeStatusTest {
    private val status = TakeStatus()

    @Test fun retriesAndTakesCannotReplaceAPendingOperation() {
        status.begin()
        assertTrue(status.pending)
        assertFalse(status.begin())
        status.complete("saved")
        assertFalse(status.pending)
        assertTrue(status.begin())
    }

    @Test fun initialBindUsesRecoveryMessage() {
        val updates = mutableListOf<String>()
        assertTrue(status.attach("unverified takes") { updates.add(it) })
        assertEquals(listOf("unverified takes"), updates)
    }

    @Test fun replacementWaitsForValidationAndReceivesResult() {
        status.begin()
        val updates = mutableListOf<String>()
        val listener: (String) -> Unit = { updates.add(it) }
        assertFalse(status.attach("ready", listener))
        status.complete("review")
        assertEquals(listOf("review"), updates)
        status.detach(listener)
    }

    @Test fun resultSurvivesRebindButNotNextTake() {
        status.begin()
        status.complete("saved")
        val updates = mutableListOf<String>()
        val listener: (String) -> Unit = { updates.add(it) }
        assertTrue(status.attach("ready", listener))
        assertEquals(listOf("saved"), updates)
        status.detach(listener)
        status.begin()
        assertFalse(status.attach("ready", listener))
        assertEquals(listOf("saved"), updates)
    }

    @Test fun noDestroyedScreenReceivesLateCompletion() {
        val old: (String) -> Unit = { fail("Destroyed owner received result") }
        status.begin()
        status.attach("ready", old)
        status.detach(old)
        status.complete("review")
        val updates = mutableListOf<String>()
        assertTrue(status.attach("ready") { updates.add(it) })
        assertEquals(listOf("review"), updates)
    }

    @Test fun previousOwnerCannotDetachReplacement() {
        val old: (String) -> Unit = { fail("Destroyed owner received result") }
        status.begin()
        status.attach("ready", old)
        val updates = mutableListOf<String>()
        status.attach("ready") { updates.add(it) }
        status.detach(old)
        status.complete("review")
        assertEquals(listOf("review"), updates)
    }
}
