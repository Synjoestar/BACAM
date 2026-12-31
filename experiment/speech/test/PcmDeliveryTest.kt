package id.surya.smartteleprompter.speech

import id.surya.smartteleprompter.audio.AudioTap
import java.nio.ByteBuffer
import org.junit.Assert.*
import org.junit.Test

class PcmDeliveryTest {
    private val tap = AudioTap(16000, 1)
    private val delivery = PcmDelivery()
    private fun offer(slots: Int, value: Byte) {
        tap.offer(ByteBuffer.wrap(ByteArray(320 * slots) { value }))
    }

    @Test fun drainAfterPrefetchAndRemainingQueueExactlyOnce() {
        offer(1, 1)
        val first = delivery.poll(tap)!!
        offer(10, 2)
        delivery.prefetch(tap)
        offer(1, 3)
        assertNull(delivery.poll(tap, ending = true))
        assertTrue(delivery.ack(first.id, tap))
        for (value in 2..3) {
            val packet = delivery.poll(tap, ending = true)!!
            assertEquals(value.toByte(), packet.bytes.first())
            assertTrue(delivery.ack(packet.id, tap))
        }
        val end = delivery.poll(tap, ending = true)!!
        assertTrue(end.end)
        assertTrue(end.bytes.isEmpty())
        assertTrue(delivery.ack(end.id, tap))
        assertNull(delivery.poll(tap, ending = true))
    }

    @Test fun noFinalForEmptyOrInvalidatedStream() {
        assertNull(delivery.poll(tap, ending = true))
        offer(1, 1)
        val first = delivery.poll(tap)!!
        assertTrue(delivery.ack(first.id, tap))
        tap.flush()
        assertNull(delivery.poll(tap, ending = true))
    }

    @Test fun ageIncludesPrefetchWaitAndSurvivesFinalDrain() {
        offer(1, 1)
        val first = delivery.poll(tap)!!
        offer(1, 2)
        delivery.prefetch(tap)
        val afterCopy = System.nanoTime()
        assertTrue(delivery.ack(first.id, tap))
        val packet = delivery.poll(tap)!!
        assertTrue(packet.fresh(afterCopy))
        assertFalse(packet.fresh(afterCopy + 501_000_000L))
        assertTrue(delivery.ack(packet.id, tap))
        val end = delivery.poll(tap, ending = true)!!
        assertFalse(end.fresh(afterCopy + 501_000_000L))
        tap.flush()
        assertFalse(delivery.ack(end.id, tap))
    }

    @Test fun stageOnePacketWhileWaitingWithoutSendingIt() {
        offer(1, 1)
        val first = delivery.poll(tap)!!
        offer(10, 2)
        delivery.prefetch(tap)
        offer(30, 3)
        delivery.prefetch(tap)
        assertEquals(30L, tap.queue.queuedSlots)
        assertNull(delivery.poll(tap))
        assertTrue(delivery.ack(first.id, tap))
        val second = delivery.poll(tap)!!
        assertEquals(first.id + 1, second.id)
        assertArrayEquals(ByteArray(3200) { 2 }, second.bytes)
        assertTrue(delivery.ack(second.id, tap))
        assertArrayEquals(ByteArray(3200) { 3 }, delivery.poll(tap)!!.bytes)
    }

    @Test fun neverSendStagedDataAfterDiscontinuity() {
        offer(1, 1)
        val first = delivery.poll(tap)!!
        offer(1, 2)
        delivery.prefetch(tap)
        tap.flush()
        assertFalse(delivery.ack(first.id, tap))
        offer(1, 3)
        val next = delivery.poll(tap)!!
        assertTrue(next.reset)
        assertArrayEquals(ByteArray(320) { 3 }, next.bytes)
    }

    @Test fun oneOutstandingPacketAndNoDuplicateAcknowledgment() {
        offer(30, 1)
        val first = delivery.poll(tap)!!
        assertEquals(3200, first.bytes.size)
        assertNull(delivery.poll(tap))
        assertFalse(delivery.ack(first.id + 1, tap))
        assertNull(delivery.poll(tap))
        assertTrue(delivery.ack(first.id, tap))
        val second = delivery.poll(tap)!!
        assertFalse(second.reset)
        assertFalse(delivery.ack(first.id, tap))
        assertTrue(delivery.ack(second.id, tap))
    }

    @Test fun overflowRejectsLateResultAndRestartsWithFreshBytes() {
        offer(1, 1)
        val first = delivery.poll(tap)!!
        offer(30, 2)
        offer(1, 3)
        assertFalse(delivery.ack(first.id, tap))
        assertNull(delivery.poll(tap))
        offer(1, 4)
        val fresh = delivery.poll(tap)!!
        assertTrue(fresh.reset)
        assertArrayEquals(ByteArray(320) { 4 }, fresh.bytes)
    }

    @Test fun flushAndReplacementInvalidateOutstandingData() {
        offer(2, 1)
        val first = delivery.poll(tap)!!
        tap.flush()
        assertFalse(delivery.ack(first.id, tap))
        offer(1, 5)
        val second = delivery.poll(tap)!!
        assertTrue(second.reset)
        val replacement = AudioTap(8000, 2)
        assertFalse(delivery.ack(second.id, replacement))
        replacement.offer(ByteBuffer.allocate(320))
        val packet = delivery.poll(replacement)!!
        assertTrue(packet.reset)
        assertEquals(8000, packet.rate)
        assertEquals(2, packet.channels)
    }
}
