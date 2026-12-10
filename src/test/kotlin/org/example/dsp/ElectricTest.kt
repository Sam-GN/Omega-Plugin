package org.example.dsp

import org.example.Allocation
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.log10
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ElectricTest {

    private val rates = listOf(44_100f, 48_000f, 96_000f)

    private fun sine(hz: Double, rate: Float, frames: Int, amplitude: Double = 0.2) =
        FloatArray(frames) { (amplitude * sin(2.0 * PI * hz * it / rate)).toFloat() }

    /** A plucked note whose harmonics fall as one over the square and die faster the higher they are. */
    private fun pluck(hz: Double, rate: Float, frames: Int) = FloatArray(frames) { i ->
        val t = i / rate
        var v = 0.0
        for (h in 1..10) v += sin(2.0 * PI * hz * h * t) * exp(-t * 1.5 * h) / (h * h)
        (0.3 * v).toFloat()
    }

    private fun run(module: AudioProcessor, input: FloatArray, rate: Float, block: Int = 64): FloatArray {
        module.prepare(rate, block)
        module.reset()
        val out = input.copyOf()
        val piece = FloatArray(block)
        var at = 0
        while (at < out.size) {
            val n = minOf(block, out.size - at)
            System.arraycopy(out, at, piece, 0, n)
            module.process(piece, n)
            System.arraycopy(piece, 0, out, at, n)
            at += n
        }
        return out
    }

    /** Amplitude of the part at [hz] over the back half. */
    private fun level(buffer: FloatArray, hz: Double, rate: Float): Double {
        var re = 0.0
        var im = 0.0
        val from = buffer.size / 2
        for (i in from until buffer.size) {
            re += buffer[i] * cos(2.0 * PI * hz * i / rate)
            im += buffer[i] * sin(2.0 * PI * hz * i / rate)
        }
        return 2.0 * hypot(re, im) / (buffer.size - from)
    }

    private fun rms(buffer: FloatArray): Double = sqrt(buffer.sumOf { it.toDouble() * it } / buffer.size)

    private fun db(ratio: Double) = 20.0 * log10(ratio)

    private fun electric(place: Int, kind: Int = 1) = Electric().apply {
        pickup.value = place.toFloat()
        voice.value = kind.toFloat()
    }

    /** One coil and nothing made: what is left is filters, so a sine measures the response. */
    private fun response(place: Int, hz: Double, rate: Float): Double {
        val module = electric(place, kind = 3).apply { steel.value = 0f; body.value = 1f; pick.value = 1f }
        return level(run(module, sine(hz, rate, rate.toInt()), rate), hz, rate) / 0.2
    }

    @Test
    fun `a coil cannot hear a harmonic that is still where it sits`() {
        // The neck coil is 156 mm from the bridge and a wave takes 2d/c to go there and back, so it
        // is deaf at c/2d, about 1090 Hz, and hears best at half that. At any device rate.
        val deaf = Electric.WAVE_SPEED / (2.0 * Electric.DISTANCES[3])
        assertEquals(1090.0, deaf, 1.0)
        for (rate in rates) {
            val drop = db(response(5, deaf, rate) / response(5, deaf / 2, rate))
            assertTrue(drop < -12.0, "only $drop dB at $rate Hz")
            // The notch is there and not merely somewhere near: a fifth either side is louder.
            assertTrue(response(5, deaf, rate) < response(5, deaf * 1.25, rate), "above, at $rate Hz")
            assertTrue(response(5, deaf, rate) < response(5, deaf * 0.8, rate), "below, at $rate Hz")
            // The bridge coil is a quarter as far out, so its first notch is over 4 kHz.
            assertTrue(db(response(1, deaf, rate) / response(1, deaf / 2, rate)) > 0.0, "bridge at $rate Hz")
        }
    }

    @Test
    fun `it sounds the same at every device rate`() {
        for (hz in listOf(110.0, 440.0, 1500.0, 3000.0)) {
            val at = rates.map { db(response(3, hz, it)) }
            assertTrue(at.max() - at.min() < 1.0, "$hz Hz gives $at")
        }
    }

    @Test
    fun `steel puts harmonics where the string had none left, and they ring with the note`() {
        // Three harmonics of 330 Hz: nothing in the input is above 1 kHz.
        val rate = 48_000f
        val input = FloatArray(96_000) { i ->
            val t = i / rate
            (0.3 * exp(-t * 2.0) * (1..3).sumOf { h -> sin(2.0 * PI * 330.0 * h * t) / h }).toFloat()
        }
        fun ninth(amount: Float, from: Int): Double {
            val out = run(Electric().apply { steel.value = amount }, input, rate)
            return level(out.copyOfRange(from, from + 19_200), 2970.0, rate)
        }
        val early = ninth(1f, 0)
        // What reads with STEEL down is the measurement's own leakage from the decaying note.
        assertTrue(early > 50 * ninth(0f, 0), "made $early against ${ninth(0f, 0)}")
        // The note falls 20 log10(e^2) = 17.4 dB a second, and what is made from it must keep pace.
        assertEquals(-17.4, db(ninth(1f, 48_000) / early), 1.5)
    }

    @Test
    fun `pick turns down the click and leaves the note behind it`() {
        val rate = 48_000f
        // A steady 3 kHz tone that starts at once: all attack, then none.
        val input = FloatArray(48_000)
        sine(3000.0, rate, 43_200).copyInto(input, 4800)
        fun part(amount: Float, from: Int, to: Int) =
            rms(run(Electric().apply { steel.value = 0f; pick.value = amount }, input, rate).copyOfRange(from, to))
        assertTrue(db(part(0f, 4800, 5300) / part(1f, 4800, 5300)) < -4.0)
        assertEquals(0.0, db(part(0f, 38_000, 48_000) / part(1f, 38_000, 48_000)), 0.2)
    }

    @Test
    fun `tone takes the top off and leaves the bottom`() {
        val rate = 48_000f
        fun at(hz: Double, turned: Float) =
            level(run(Electric().apply { tone.value = turned; steel.value = 0f }, sine(hz, rate, 48_000), rate), hz, rate)
        assertTrue(db(at(3000.0, 0f) / at(3000.0, 1f)) < -20.0)
        assertEquals(0.0, db(at(150.0, 0f) / at(150.0, 1f)), 1.0)
    }

    @Test
    fun `the five positions are about as loud as each other`() {
        val levels = (1..5).map { place ->
            db(rms(listOf(110.0, 196.0, 330.0).flatMap { hz ->
                run(electric(place), pluck(hz, 48_000f, 24_000), 48_000f).asList()
            }.toFloatArray()))
        }
        assertTrue(levels.max() - levels.min() < 4.0, "levels $levels")
    }

    @Test
    fun `silence stays silent and a stopped note dies away`() {
        assertTrue(run(Electric(), FloatArray(48_000), 48_000f).all { it == 0f })
        val input = FloatArray(96_000)
        sine(196.0, 48_000f, 24_000, 0.8).copyInto(input)
        val out = run(Electric().apply { steel.value = 1f }, input, 48_000f)
        assertTrue(out.drop(72_000).all { abs(it) < 1e-4f })
    }

    @Test
    fun `it never leaves full scale`() {
        for (place in 1..5) for (kind in 1..3) for (hz in listOf(82.0, 550.0, 1700.0, 4000.0)) {
            val module = electric(place, kind).apply { steel.value = 1f; pick.value = 1f; body.value = 1f }
            val square = FloatArray(24_000) { if (sin(2.0 * PI * hz * it / 48_000) >= 0) 1f else -1f }
            assertTrue(run(module, square, 48_000f).all { it.isFinite() && abs(it) <= 1f }, "$place $kind $hz")
        }
    }

    @Test
    fun `turning any knob while it plays does not click`() {
        val input = sine(110.0, 48_000f, 48_000, 0.4)
        fun worst(move: (Electric) -> Unit): Float {
            val module = electric(1).apply { steel.value = 0f }
            module.prepare(48_000f, 64)
            module.reset()
            val block = FloatArray(64)
            var last = 0f
            var worst = 0f
            for (b in 0 until 700) {
                System.arraycopy(input, b * 64, block, 0, 64)
                if (b == 351) move(module)
                module.process(block, 64)
                for (v in block) { if (b > 300) worst = maxOf(worst, abs(v - last)); last = v }
            }
            return worst
        }
        // 110 Hz at 0.4 moves 0.006 a sample; a switch made in one step would move by tenths.
        assertTrue(worst { it.pickup.value = 5f } < 0.03f, "pickup ${worst { it.pickup.value = 5f }}")
        assertTrue(worst { it.voice.value = 3f } < 0.03f, "voice ${worst { it.voice.value = 3f }}")
        assertTrue(worst { it.tone.value = 0f } < 0.03f, "tone ${worst { it.tone.value = 0f }}")
        assertTrue(worst { it.body.value = 1f } < 0.03f, "body ${worst { it.body.value = 1f }}")
    }

    @Test
    fun `the size of the block does not change the sound`() {
        val input = pluck(196.0, 48_000f, 48_000)
        val expected = run(Electric(), input, 48_000f, 64)
        for (block in listOf(1, 37, 1000)) assertContentEquals(expected, run(Electric(), input, 48_000f, block))
    }

    @Test
    fun `it keeps sounding, however long it runs and whatever the rate`() {
        for (rate in rates + 192_000f) for (place in listOf(1, 5)) {
            val out = run(electric(place), sine(440.0, rate, rate.toInt() * 20), rate, 256)
            assertTrue(out.takeLast(1000).maxOf { abs(it) } > 0.05f, "position $place at $rate Hz")
        }
    }

    @Test
    fun `the selectors read as places, and a preset's number finds them`() {
        val module = Electric()
        assertEquals("NECK", module.pickup.formatted())
        assertEquals(listOf("BRIDGE", "INNER", "BOTH", "OUTER", "NECK"), module.pickup.stops)
        assertEquals(listOf("MODERN", "VINTAGE", "SINGLE"), module.voice.stops)
        module.pickup.value = 2.4f
        assertEquals("INNER", module.pickup.formatted())
        // The far ends of the knob are the first and last places.
        module.pickup.position = 0f
        assertEquals(0, module.pickup.stop)
        module.pickup.position = 1f
        assertEquals(4, module.pickup.stop)
        assertTrue("Electric" in FxSlot.typeNames)
    }

    @Test
    fun `it allocates nothing while it runs`() {
        val module = Electric()
        val block = FloatArray(64) { 0.5f * sin(it * 0.1f) }
        repeat(2000) { module.process(block, 64) }
        val before = Allocation.currentThreadBytes()
        repeat(20_000) { b ->
            module.pickup.value = 1f + b / 100 % 5
            module.tone.value = b / 50 % 2f
            for (i in block.indices) block[i] = 0.5f * sin(i * 0.1f)
            module.process(block, 64)
        }
        assertTrue(Allocation.currentThreadBytes() - before < 64_000)
    }
}
