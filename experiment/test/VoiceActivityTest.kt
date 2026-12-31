package id.surya.smartteleprompter.audio

import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.*
import org.junit.Test

class VoiceActivityTest {
    private val gate = VoiceActivity()
    private fun feed(level: Int, frames: Int, rate: Int = 16000, channels: Int = 1) {
        val data = ByteBuffer.allocate(rate / 100 * 2 * channels + 2).order(ByteOrder.LITTLE_ENDIAN)
        data.putShort(0)
        repeat(rate / 100) { sample ->
            repeat(channels) { data.putShort((if (sample % 32 < 16) level else -level).toShort()) }
        }
        data.position(2)
        repeat(frames) { gate.observe(data, rate, channels) }
        assertEquals(2, data.position())
    }

    @Test fun silenceAndClicksHoldWhileSpeechAndPausesDriveTheClock() {
        feed(0, 80)
        feed(2000, 2)
        feed(0, 60)
        assertEquals(0L, gate.elapsedMs)
        feed(1500, 100)
        assertTrue(gate.speaking)
        assertTrue(gate.elapsedMs in 900L..1000L)
        feed(0, 40)
        assertFalse(gate.speaking)
        val stopped = gate.elapsedMs
        feed(0, 100)
        assertEquals(stopped, gate.elapsedMs)
        feed(1500, 100, 48000, 2)
        assertTrue(gate.elapsedMs - stopped in 900L..1000L)
    }

    @Test fun quietSpeechDependsOnSensitivity() {
        gate.sensitivity = 1
        feed(260, 60)
        assertFalse(gate.speaking)
        gate.sensitivity = 3
        feed(260, 60)
        assertTrue(gate.speaking)
    }
}
