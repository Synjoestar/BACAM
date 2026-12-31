package id.surya.smartteleprompter.audio

import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.*

class AudioTest {
    @Test fun passthroughAndWrap() {
        val tap = AudioTap(8000, 1)
        val bytes = ByteArray(804) { it.toByte() }
        val input = ByteBuffer.allocateDirect(bytes.size).put(bytes)
        input.limit(802).position(2)
        repeat(40) {
            assertSame(input, tap.offer(input))
            assertEquals(2, input.position())
            val copy = ByteBuffer.allocate(800)
            while (tap.queue.read { data, _ -> copy.put(data) }) {}
            assertArrayEquals(bytes.copyOfRange(2,802), copy.array())
        }
    }

    @Test(timeout = 2000) fun stalledWorkerAndFlush() {
        val tap = AudioTap(8000, 1)
        val full = ByteBuffer.allocate(4800)
        tap.offer(full)
        tap.queue.read { held, epoch ->
            repeat(1000) { tap.offer(full) }
            assertEquals(epoch + 1000, tap.queue.generation)
            tap.flush()
            tap.offer(ByteBuffer.allocate(2))
            assertEquals(0, held.get().toInt())
        }
        assertFalse(tap.queue.read { _, _ -> fail() })
        tap.offer(ByteBuffer.wrap(byteArrayOf(7,0)))
        assertTrue(tap.queue.read { data, epoch ->
            assertEquals(tap.queue.generation, epoch)
            assertEquals(7, data.get().toInt())
        })
        tap.offer(full)
        tap.reset()
        assertFalse(tap.queue.read { _, _ -> fail() })
    }

    @Test fun incompleteFrameInvalidatesPendingData() {
        val tap = AudioTap(48000, 2)
        tap.offer(ByteBuffer.allocate(4))
        tap.offer(ByteBuffer.allocate(2))
        assertFalse(tap.queue.read { _, _ -> fail() })
    }

    @Test fun resamplingBuildsOnlyReachablePhases() {
        for ((rate, expected) in listOf(8000 to 2, 44100 to 160, 48000 to 1, 8001 to 320)) {
            val converter = PcmConverter(rate, 1) {}
            converter.accept(ByteBuffer.allocate(rate * 2))
            converter.finish()
            assertEquals("rate=$rate", expected, converter.filterCount)
        }
    }

    @Test fun thirtySecondsStereo() {
        for (rate in listOf(8000,16000,44100,48000)) {
            var count = 0
            val converter = PcmConverter(rate, 2) {
                if (count in 200..479799) assertEquals(0.5f, it, 0.001f)
                count++
            }
            val chunk = ByteBuffer.allocate(4*317).order(ByteOrder.nativeOrder())
            repeat(317) { chunk.putShort(32767).putShort(1) }
            var left = rate*30
            while (left > 0) {
                val frames = min(left,317)
                chunk.clear().limit(frames*4)
                converter.accept(chunk)
                left -= frames
            }
            converter.finish()
            assertEquals(480000,count)
        }
    }

    @Test(timeout = 5000) fun heldSlotSurvivesConcurrentReset() {
        val tap = AudioTap(8000, 1)
        val entered = java.util.concurrent.CountDownLatch(1)
        val release = java.util.concurrent.CountDownLatch(1)
        tap.offer(ByteBuffer.wrap(ByteArray(160) { 42 }))
        val reader = java.util.concurrent.FutureTask<Boolean> {
            tap.queue.read { data, epoch ->
                entered.countDown()
                release.await()
                assertTrue(epoch < tap.queue.generation)
                assertArrayEquals(ByteArray(160) { 42 }, ByteArray(160).also { data.get(it) })
            }
        }
        Thread(reader).apply { isDaemon = true }.start()
        try {
            entered.await()
            tap.reset()
            tap.offer(ByteBuffer.allocate(4640))
            tap.offer(ByteBuffer.allocate(160))
            assertEquals(2L, tap.queue.generation)
        } finally {
            release.countDown()
        }
        assertTrue(reader.get())
        assertFalse(tap.queue.read { _, _ -> fail() })
    }
    @Test fun rejectsAliasing() {
        fun energy(hz: Int): Double {
            var sum = 0.0
            val converter = PcmConverter(48000,1) { sum += it*it }
            val data = ByteBuffer.allocate(96000).order(ByteOrder.nativeOrder())
            repeat(48000) { data.putShort((30000*sin(2*PI*hz*it/48000)).toInt().toShort()) }
            data.flip()
            converter.accept(data)
            converter.finish()
            return sum
        }
        assertTrue(energy(1000) > 6000)
        assertTrue(energy(12000) < 1)
    }
}



