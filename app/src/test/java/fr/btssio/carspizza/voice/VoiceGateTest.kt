package fr.btssio.carspizza.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceGateTest {
    private fun chunk(value: Byte) = ByteArray(4) { value }

    @Test fun silenceSendsNothing() {
        val gate = VoiceGate()
        repeat(30) {
            val result = gate.process(chunk(0), 4, 0f)
            assertTrue(result.chunks.isEmpty())
            assertFalse(result.streamEnded)
        }
    }

    @Test fun speechStartsWithPreRoll() {
        val gate = VoiceGate(preRollChunks = 2)
        gate.process(chunk(1), 4, 0f)
        gate.process(chunk(2), 4, 0f)
        gate.process(chunk(3), 4, 0f)
        val result = gate.process(chunk(9), 4, 0.5f)
        assertEquals(listOf<Byte>(2, 3, 9), result.chunks.map { it[0] })
    }

    @Test fun streamEndsAfterHangover() {
        val gate = VoiceGate(hangoverChunks = 3)
        gate.process(chunk(9), 4, 0.5f)
        assertFalse(gate.process(chunk(0), 4, 0f).streamEnded)
        assertFalse(gate.process(chunk(0), 4, 0f).streamEnded)
        val last = gate.process(chunk(0), 4, 0f)
        assertTrue(last.streamEnded)
        assertEquals(1, last.chunks.size)
        assertTrue(gate.process(chunk(0), 4, 0f).chunks.isEmpty())
    }

    @Test fun keepsACopyOfTheBuffer() {
        val gate = VoiceGate()
        val buffer = chunk(7)
        val result = gate.process(buffer, 4, 0.5f)
        buffer.fill(0)
        assertEquals(7.toByte(), result.chunks.first()[0])
    }
}
