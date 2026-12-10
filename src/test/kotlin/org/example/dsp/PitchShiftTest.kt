/*
 * Omega-Plugin: a realtime guitar effects processor.
 * Copyright (C) 2026  Sam Ganji <sam.ganji.n@gmail.com>
 *
 * SPDX-License-Identifier: GPL-3.0-or-later
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see <https://www.gnu.org/licenses/>.
 */
package org.example.dsp

import org.example.Allocation
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PitchShiftTest {

    /** A string: [partials] harmonics falling off as 1/k, none of them starting together. */
    private fun note(hz: Double, rate: Float, seconds: Double, partials: Int = 8) =
        FloatArray((rate * seconds).toInt()) { i ->
            var sum = 0.0
            for (k in 1..partials) sum += 0.3 / k * sin(2.0 * PI * hz * k * i / rate + 0.7 * k * k)
            sum.toFloat()
        }

    private fun run(shifter: PitchShift, input: FloatArray, rate: Float, block: Int = 64): FloatArray {
        shifter.prepare(rate, block)
        shifter.reset()
        val out = input.copyOf()
        val piece = FloatArray(block)
        var at = 0
        while (at < out.size) {
            val n = minOf(block, out.size - at)
            System.arraycopy(out, at, piece, 0, n)
            shifter.process(piece, n)
            System.arraycopy(piece, 0, out, at, n)
            at += n
        }
        return out
    }

    /** Amplitude of the part at [hz] over the last second, through a Hann window. */
    private fun level(buffer: FloatArray, hz: Double, rate: Float): Double {
        val n = rate.toInt()
        val from = buffer.size - n
        var re = 0.0
        var im = 0.0
        for (i in 0 until n) {
            val w = 1.0 - cos(2.0 * PI * i / n)
            re += w * buffer[from + i] * cos(2.0 * PI * hz * i / rate)
            im += w * buffer[from + i] * sin(2.0 * PI * hz * i / rate)
        }
        return 2.0 * hypot(re, im) / n
    }

    @Test
    fun `at its defaults it is exact passthrough`() {
        val input = note(110.0, 44_100f, 0.2)
        assertContentEquals(input, run(PitchShift(), input, 44_100f))
    }

    @Test
    fun `every note lands where equal temperament puts it, and nothing is left where it was`() {
        for (rate in listOf(44_100f, 48_000f, 96_000f)) {
            for (open in listOf(61.74, 82.41, 110.0, 196.0, 329.63)) {
                for (semitones in listOf(-24, -12, -7, -1, 5, 12)) {
                    val out = run(PitchShift().apply { shift.value = semitones.toFloat() }, note(open, rate, 2.0), rate)
                    val wanted = open * 2.0.pow(semitones / 12.0)
                    val what = "$open Hz by $semitones at $rate"
                    assertEquals(0.3, level(out, wanted, rate), 0.01, "$what: the fundamental")
                    // Ten cents out and the one-second window would already see it fall away on the
                    // higher notes; what is left must be where it should be and nowhere else.
                    val total = sqrt(out.takeLast(rate.toInt()).sumOf { (it * it).toDouble() } / rate)
                    val partials = sqrt((1..8).sumOf { level(out, wanted * it, rate).pow(2) } / 2)
                    assertEquals(partials, total, total * 0.01, "$what: energy off the note")
                }
            }
        }
    }

    @Test
    fun `fine is cents`() {
        val out = run(PitchShift().apply { fine.value = 50f }, note(440.0, 48_000f, 2.0, 1), 48_000f)
        assertEquals(0.3, level(out, 440.0 * 2.0.pow(0.5 / 12), 48_000f), 0.01)
        assertTrue(level(out, 440.0, 48_000f) < 0.01)
    }

    @Test
    fun `the jumps do not click`() {
        // A 110 Hz sine an octave down steps by at most 2 pi 55 / 48000 of its level a sample.
        val input = FloatArray(96_000) { (0.5 * sin(2.0 * PI * 110 * it / 48_000)).toFloat() }
        val out = run(PitchShift().apply { shift.value = -12f }, input, 48_000f)
        val steepest = 0.5 * 2 * PI * 55 / 48_000
        for (i in 10_000 until out.size) {
            assertTrue(abs(out[i] - out[i - 1]) < steepest * 1.5, "stepped ${abs(out[i] - out[i - 1])} at $i")
        }
    }

    @Test
    fun `a new note is heard within a jump of being played`() {
        // The longest jump is 25 ms, and nothing may make the player wait longer than one and a fade.
        for (semitones in listOf(-24f, -12f, -2f, 2f, 12f)) {
            for (offset in 0 until 20) {
                val start = 24_000 + offset * 61
                val input = FloatArray(36_000)
                note(82.41, 48_000f, 0.2).copyInto(input, start)
                val out = run(PitchShift().apply { shift.value = semitones }, input, 48_000f)
                val heard = (start until out.size).first { abs(out[it]) > 0.1f }
                assertTrue(heard - start < 0.030 * 48_000, "$semitones st: ${(heard - start) / 48.0} ms")
            }
        }
    }

    @Test
    fun `turning it on, across zero and off again never steps`() {
        val shifter = PitchShift()
        shifter.prepare(48_000f, 64)
        shifter.reset()
        val block = FloatArray(64)
        var last = 0f
        var worst = 0f
        val moves = mapOf(200 to -12f, 400 to -11f, 600 to 7f, 800 to 0f, 1000 to 12f, 1200 to -24f, 1400 to 0f)
        for (b in 0 until 1600) {
            moves[b]?.let { shifter.shift.value = it }
            for (i in block.indices) block[i] = (0.5 * sin(2.0 * PI * 110 * (b * 64 + i) / 48_000)).toFloat()
            shifter.process(block, 64)
            for (v in block) { worst = maxOf(worst, abs(v - last)); last = v }
        }
        // An octave up, the sine itself steps 0.0144.
        assertTrue(worst < 0.03f, "worst step $worst")
        // And back at zero it is a wire again, to the bit.
        val input = note(82.41, 48_000f, 0.1)
        val out = input.copyOf()
        shifter.process(out, out.size)
        assertContentEquals(input, out)
    }

    @Test
    fun `it survives chords, noise, silence and full scale`() {
        val random = java.util.Random(7)
        val input = FloatArray(48_000 * 6) { i ->
            when (i / 48_000) {
                0 -> random.nextFloat() * 2f - 1f
                1 -> 0f
                2 -> if (i / 200 % 2 == 0) 1f else -1f
                3 -> random.nextFloat() * 1e-7f
                4 -> ((1..6).sumOf { sin(2.0 * PI * 82.41 * (1 + it * 0.26) * i / 48_000) } / 6).toFloat()
                else -> 0f
            }
        }
        for (semitones in listOf(-24f, -5f, 3f, 12f)) {
            for (block in listOf(16, 37, 1000)) {
                val out = run(PitchShift().apply { shift.value = semitones }, input, 48_000f, block)
                // The curve between samples overshoots a square edge, and a fade between unlike
                // copies holds power rather than peak, so this is a bound on sanity, not full scale.
                assertTrue(out.all { it.isFinite() && abs(it) < 2.5f }, "$semitones st, blocks of $block")
                assertTrue(out.takeLast(24_000).all { abs(it) < 1e-6f }, "silence in, silence out")
            }
        }
    }

    @Test
    fun `it does not depend on how the audio is cut into blocks`() {
        val input = note(110.0, 48_000f, 0.5)
        val small = run(PitchShift().apply { shift.value = -5f }, input, 48_000f, 16)
        val large = run(PitchShift().apply { shift.value = -5f }, input, 48_000f, 480)
        assertContentEquals(small, large)
    }

    @Test
    fun `the shift knob holds whole semitones and says so`() {
        val shift = PitchShift().shift
        shift.value = -11.6f
        assertEquals(-12f, shift.value)
        assertEquals("-12 st", shift.formatted())
        shift.position = 0.5f
        assertEquals(-6f, shift.value)
    }

    @Test
    fun `it allocates nothing while it runs`() {
        val shifter = PitchShift().apply { shift.value = 12f; tone.value = 4000f; mix.value = 0.7f }
        val block = FloatArray(64) { 0.5f * sin(it * 0.1f) }
        repeat(2000) { shifter.process(block, 64) }
        val before = Allocation.currentThreadBytes()
        repeat(20_000) {
            for (i in block.indices) block[i] = 0.5f * sin(i * 0.1f)
            shifter.process(block, 64)
        }
        assertTrue(Allocation.currentThreadBytes() - before < 64_000)
    }
}
