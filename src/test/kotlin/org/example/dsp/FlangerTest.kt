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
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class FlangerTest {

    private fun sine(hz: Double, rate: Float, frames: Int, amplitude: Double = 1.0) =
        FloatArray(frames) { (amplitude * sin(2.0 * PI * hz * it / rate)).toFloat() }

    private fun run(flanger: Flanger, buffer: FloatArray, rate: Float, block: Int = 64): FloatArray {
        flanger.prepare(rate, block)
        flanger.reset()
        val out = buffer.copyOf()
        val piece = FloatArray(block)
        var at = 0
        while (at < out.size) {
            val n = minOf(block, out.size - at)
            System.arraycopy(out, at, piece, 0, n)
            flanger.process(piece, n)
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

    @Test
    fun `zero mix is exact passthrough`() {
        val input = sine(440.0, 44_100f, 4410)
        assertContentEquals(input, run(Flanger().apply { mix.value = 0f }, input, 44_100f))
    }

    @Test
    fun `held still, it cancels where half a cycle fits the delay and passes where a whole one does`() {
        // Depth zero leaves the shortest delay, half a millisecond. Two equal copies that far apart
        // cancel at 1 / (2 x 0.5 ms) = 1 kHz and reinforce at 2 kHz, at any device rate.
        for (rate in listOf(44_100f, 48_000f, 96_000f)) {
            val still = { Flanger().apply { depth.value = 0f; feedback.value = 0f; mix.value = 0.5f } }
            val frames = rate.toInt()
            val notch = level(run(still(), sine(1000.0, rate, frames, 0.5), rate), 1000.0, rate)
            val peak = level(run(still(), sine(2000.0, rate, frames, 0.5), rate), 2000.0, rate)
            assertTrue(notch < 0.01, "1 kHz should cancel at $rate Hz, was $notch")
            assertEquals(0.5, peak, 0.01, "2 kHz should pass at $rate Hz")
        }
    }

    @Test
    fun `the sign of the feedback swaps the resonances and the gaps between them`() {
        // Fully wet, the copy at 2 kHz comes round in step, so it builds to 1/(1-f) with positive
        // feedback and 1/(1+f) with negative, each then scaled by sqrt(1-f^2).
        val f = 0.6
        val scale = sqrt(1 - f * f)
        fun at2k(sign: Int): Double {
            val flanger = Flanger().apply { depth.value = 0f; mix.value = 1f; feedback.value = (sign * f).toFloat() }
            return level(run(flanger, sine(2000.0, 48_000f, 48_000, 0.1), 48_000f), 2000.0, 48_000f)
        }
        assertEquals(0.1 * scale / (1 - f), at2k(1), 0.003)
        assertEquals(0.1 * scale / (1 + f), at2k(-1), 0.003)
    }

    @Test
    fun `it never leaves full scale, whatever the feedback meets`() {
        for (fb in listOf(-0.9f, 0.9f)) for (hz in listOf(110.0, 1000.0, 2000.0)) for (deep in listOf(0f, 1f)) {
            val flanger = Flanger().apply {
                feedback.value = fb; depth.value = deep; mix.value = 1f; rate.value = 0.05f
            }
            val out = run(flanger, sine(hz, 48_000f, 96_000), 48_000f)
            assertTrue(out.all { it.isFinite() && abs(it) <= 1f }, "$hz Hz, feedback $fb, depth $deep")
        }
    }

    @Test
    fun `at full feedback it still dies away when the playing stops`() {
        val input = FloatArray(96_000)
        sine(220.0, 48_000f, 24_000).copyInto(input)
        val out = run(Flanger().apply { feedback.value = 0.9f; mix.value = 1f; depth.value = 1f }, input, 48_000f)
        // 8 ms round the loop at 0.9 is -60 dB in 66 trips, about half a second; give it one.
        assertTrue(out.drop(72_000).all { abs(it) < 1e-3f })
    }

    @Test
    fun `moving the depth glides rather than steps`() {
        val flanger = Flanger().apply { depth.value = 0f; feedback.value = 0f; mix.value = 1f }
        flanger.prepare(48_000f, 64)
        flanger.reset()
        val input = sine(100.0, 48_000f, 48_000)
        var last = 0f
        var worst = 0f
        val block = FloatArray(64)
        for (b in 0 until 700) {
            System.arraycopy(input, b * 64, block, 0, 64)
            if (b == 350) flanger.depth.value = 1f
            flanger.process(block, 64)
            for (v in block) { worst = maxOf(worst, abs(v - last)); last = v }
        }
        // 100 Hz at full scale steps 0.013 a sample; a jump of 7.5 ms would step by most of 1.
        assertTrue(worst < 0.05f, "worst step $worst")
    }

    @Test
    fun `the read head never runs off the line, however long it runs`() {
        for (rate in listOf(44_100f, 48_000f, 96_000f, 192_000f)) {
            val flanger = Flanger().apply { depth.value = 0f; feedback.value = 0f }
            val still = run(flanger, sine(220.0, rate, rate.toInt() * 20, 0.3), rate, 256)
            assertTrue(still.takeLast(1000).maxOf { abs(it) } > 0.1f, "still sounding at $rate Hz")
            val swept = run(Flanger().apply { depth.value = 1f; rate(this) }, sine(220.0, rate, rate.toInt() * 20, 0.3), rate, 256)
            assertTrue(swept.takeLast(rate.toInt()).maxOf { abs(it) } > 0.1f, "still sounding at $rate Hz")
        }
    }

    private fun rate(flanger: Flanger) { flanger.rate.value = 5f }

    @Test
    fun `it allocates nothing while it runs`() {
        val flanger = Flanger().apply { feedback.value = 0.9f }
        val block = FloatArray(64) { 0.9f * sin(it * 0.3f) }
        repeat(2000) { flanger.process(block, 64) }
        val before = Allocation.currentThreadBytes()
        repeat(20_000) { flanger.process(block, 64) }
        assertTrue(Allocation.currentThreadBytes() - before < 64_000)
    }
}
