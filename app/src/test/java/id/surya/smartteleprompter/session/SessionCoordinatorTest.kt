package id.surya.smartteleprompter.session

import org.junit.Assert.*
import org.junit.Test

class SessionCoordinatorTest {
    private val session = SessionCoordinator()
    private val id = requireNotNull(session.start())

    @Test fun onlyAnExplicitStopAfterStartCanCapture() {
        assertFalse(session.canCapture(id))
        session.started(id)
        assertFalse(session.canCapture(id))
        session.stop(id)
        assertTrue(session.canCapture(id))
        assertFalse(session.canCapture(id + 1))
        session.finish(id, true, true)
        assertFalse(session.canCapture(id))
    }

    @Test fun duplicateStartIsRejected() {
        assertNull(session.start())
        assertTrue(session.started(id))
    }

    @Test fun cancelBeforeStartRequestsOneStopAndAwaitsCleanup() {
        assertTrue(session.stop(id))
        assertFalse(session.canCapture(id))
        assertFalse(session.started(id))
        assertFalse(session.stop(id))
        assertNull(session.start())
        assertEquals(Result.Cancelled, session.finish(id, true, true))
        assertNotNull(session.start())
    }

    @Test fun lateEventsCannotChangeNewTake() {
        session.started(id)
        assertTrue(session.stop(id))
        assertEquals(Result.Completed, session.finish(id, true, true))
        val next = requireNotNull(session.start())
        assertFalse(session.canCapture(id))
        assertFalse(session.started(id))
        assertNull(session.finish(id, false, false))
        assertTrue(session.started(next))
    }

    @Test fun missingAudioFailsValidation() {
        session.started(id)
        session.stop(id)
        assertEquals(Result.Failed, session.finish(id, true, false))
    }

    @Test fun pauseBeforeDiskReturnsInvalidatesPreparation() {
        assertTrue(session.canPrepare(id))
        assertTrue(session.stop(id))
        assertFalse(session.canPrepare(id))
        assertEquals(Result.Cancelled, session.finish(id, false, false))
        val next = requireNotNull(session.start())
        assertFalse(session.canPrepare(id))
        assertTrue(session.canPrepare(next))
    }

    @Test fun rotationBlocksReplacementUntilPreviousOwnerFinishes() {
        val old = SessionCoordinator.process
        val take = requireNotNull(old.start())
        assertTrue(old.started(take))
        assertTrue(old.stop(take))
        val replacement = SessionCoordinator.process
        assertNull(replacement.start())
        assertEquals(Result.Completed, old.finish(take, true, true))
        val next = requireNotNull(replacement.start())
        assertFalse(old.stop(take))
        assertTrue(replacement.canPrepare(next))
        replacement.finish(next, false, false)
    }
}
