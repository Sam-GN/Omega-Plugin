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

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tanh

/**
 * The signal against one copy of itself a few milliseconds late, with that delay slowly swept and
 * some of the copy fed back in (2.5.0).
 *
 * A copy `t` seconds late cancels the original at every odd multiple of `1 / 2t`, so the pair is a
 * comb: evenly spaced notches, which slide up and down the spectrum as the delay moves. That slide
 * is the whoosh. Feedback sends the copy round again and turns the gaps between the notches into
 * resonances, which is the metallic ring.
 *
 * Not a [Chorus] with the numbers changed. A chorus is two copies at 11 and 19 ms, far enough behind
 * that the ear hears players rather than a filter, and it has no feedback. This is one copy between
 * half a millisecond and eight, where the ear hears a filter and nothing else.
 *
 * **Feedback goes both ways.** Positive puts resonances at every multiple of `1 / t`; negative puts
 * them halfway between, which drops the lowest one out and sounds hollow.
 *
 * **Level.** Feedback raises the copy's power by `1 / (1 - f²)` for a broad signal, so the copy is
 * scaled by the root of the inverse and FEEDBACK changes the colour rather than the loudness. One
 * steady note sitting exactly on a resonance still gets more than that, so the copy passes a limiter
 * that is a wire below [KNEE] and never reaches 1. It is outside the loop: the loop itself is linear,
 * and stable because the feedback stops at [MAX_FEEDBACK].
 */
class Flanger : AudioProcessor {

    override val name = "Flanger"

    @Volatile
    override var enabled = false

    val rate = Parameter("Rate", 0.05f, 5f, 0.3f, "Hz", skew = 2f)
    val depth = Parameter("Depth", 0f, 1f, 0.7f)
    val feedback = Parameter("Feedback", -MAX_FEEDBACK, MAX_FEEDBACK, 0.5f)
    val mix = Parameter("Mix", 0f, 1f, 0.5f)

    override val parameters = listOf(rate, depth, feedback, mix)

    private var sampleRate = DEFAULT_SAMPLE_RATE
    private var line = FloatArray(lineFrames())
    private var writeIndex = 0
    private var phase = 0f

    /** DEPTH as heard: a jump in it is a jump in the delay, which is a click, so it glides. */
    private var currentDepth = depth.value
    private var depthSmoothing = smoothingFor(DEFAULT_SAMPLE_RATE)

    override fun prepare(sampleRate: Float, maxBlockFrames: Int) {
        if (sampleRate == this.sampleRate) return
        this.sampleRate = sampleRate
        depthSmoothing = smoothingFor(sampleRate)
        line = FloatArray(lineFrames())
        writeIndex = 0
    }

    override fun process(buffer: FloatArray, count: Int) {
        val increment = rate.value / sampleRate
        val targetDepth = depth.value
        val fb = feedback.value
        val wet = mix.value
        val dry = 1f - wet
        val level = sqrt(1f - fb * fb)
        val shortest = SHORTEST_MS * sampleRate / 1000f
        val span = (LONGEST_MS - SHORTEST_MS) * sampleRate / 1000f
        val smoothing = depthSmoothing

        val line = this.line
        val size = line.size
        var p = phase
        var w = writeIndex
        var d = currentDepth

        for (i in 0 until count) {
            d += (targetDepth - d) * smoothing
            // 0..1, squared: the notches move as one over the delay, so a plain sine would rush
            // through the short delays, where the sweep is loudest, and loiter at the long ones.
            val lfo = 0.5f + 0.5f * sin(TWO_PI * p)
            val distance = shortest + span * d * lfo * lfo

            // Whole sample and fraction first, then an integer wrap; see `Chorus.read` (2.1.2).
            val back = w - distance
            var i0 = floor(back).toInt()
            val fraction = back - i0
            if (i0 < 0) i0 += size
            val i1 = if (i0 + 1 >= size) 0 else i0 + 1
            val copy = line[i0] + (line[i1] - line[i0]) * fraction

            val x = buffer[i]
            line[w] = x + copy * fb
            w = if (w + 1 >= size) 0 else w + 1

            buffer[i] = x * dry + limit(copy * level) * wet

            p += increment
            if (p >= 1f) p -= 1f
        }

        phase = p
        writeIndex = w
        currentDepth = d
    }

    override fun reset() {
        line.fill(0f)
        writeIndex = 0
        phase = 0f
        currentDepth = depth.value
    }

    /** Exactly the input below [KNEE]; above it, bends towards 1 and never gets there. */
    private fun limit(x: Float): Float {
        val magnitude = abs(x)
        if (magnitude <= KNEE) return x
        val bent = KNEE + (1f - KNEE) * tanh((magnitude - KNEE) / (1f - KNEE))
        return if (x < 0f) -bent else bent
    }

    private fun lineFrames(): Int = (sampleRate * LINE_MS / 1000f).toInt().coerceAtLeast(4)

    private companion object {
        const val TWO_PI = (2.0 * PI).toFloat()

        /** Always more than a frame, at any rate a device runs, so the read never meets the write. */
        const val SHORTEST_MS = 0.5f
        const val LONGEST_MS = 8f
        const val LINE_MS = 10f

        /** Short of 1, where the loop would never die away. */
        const val MAX_FEEDBACK = 0.9f

        const val KNEE = 0.8f

        const val SMOOTHING_SECONDS = 0.02f

        fun smoothingFor(sampleRate: Float): Float = 1f - exp(-1f / (sampleRate * SMOOTHING_SECONDS))
    }
}
