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
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Plays the guitar back at another pitch, as it is being played (2.5.0).
 *
 * [Octave] counts a note's cycles and makes a square wave at half the rate. This makes nothing: it
 * reads the guitar itself, faster or slower than it was written, so what comes out is the instrument
 * transposed, and it takes any interval rather than one.
 *
 * ### The jump
 *
 * Reading slower than the input arrives falls behind it, and reading faster runs into it, so every
 * so often the read head has to jump: forwards over some audio when shifting down, back over some
 * again when shifting up. Jumping a fixed distance — the two crossfading heads of a cheap shifter —
 * lands anywhere in the wave, and the crossfade between two copies out of step is the warble those
 * are known for. This one jumps by a whole number of the note's own cycles, so the wave on the far
 * side is the wave on this one, and a short crossfade covers what differs.
 *
 * How long a cycle is comes from [Search]: the distance at which the newest input most resembles
 * itself. A single note has an exact answer. A chord has only a best one, so chords are rougher.
 *
 * ### What it costs in delay
 *
 * Shifting down, the head jumps as soon as it is one jump behind, and lands right behind the input.
 * The delay therefore swings between nothing and one jump — a cycle of the note, or as many as make
 * [SHORTEST_JUMP_MS] — and averages half of it. Shifting up is the same with the room the crossfade
 * needs on top. It cannot be avoided in any design: nobody can repeat a cycle before hearing it.
 *
 * ### The deadline
 *
 * The search is nearly all the arithmetic and none of it is done at the jump. It advances by a fixed
 * amount every [factor] frames whatever is being played, so no block costs more than another, and the
 * jump only reads the last answer, a few milliseconds old.
 *
 * At SHIFT 0 and FINE 0 the buffer is not touched, so a slot switched to this is transparent until a
 * knob is turned.
 */
class PitchShift : AudioProcessor {

    override val name = "Pitch Shift"

    @Volatile
    override var enabled = false

    val shift = Parameter("Shift", -24f, 12f, 0f, "st", step = 1f)
    val fine = Parameter("Fine", -50f, 50f, 0f, "ct")

    /** Rolls the top off the shifted sound only; fully up it is not there at all. */
    val tone = Parameter("Tone", 500f, TONE_OPEN, TONE_OPEN, "Hz", skew = 2f)

    /** Shifted against dry, equal power: they are different notes, so they do not add in step. */
    val mix = Parameter("Mix", 0f, 1f, 1f)

    override val parameters = listOf(shift, fine, tone, mix)

    private var sampleRate = DEFAULT_SAMPLE_RATE

    /** A power of two, so every index is wrapped by [mask] as an integer. See `Chorus.read`. */
    private var line = FloatArray(0)

    /**
     * The same audio with the top taken out, read instead of [line] by a shift up past [GUARD_FROM].
     *
     * A large shift up moves the top of the input past what the rate can hold, and it would fold back
     * down as whistles. Both are always written: re-tuning one filter as the knob moved put a step of
     * 0.29 into the line, so this one never moves, and the way from one line to the other is a fade.
     */
    private var guarded = FloatArray(0)
    private var guarding = false
    private var oldGuarding = false
    private var mask = 0
    private var write = 0

    private var search = Search(DEFAULT_SAMPLE_RATE)

    /** How many frames behind the newest input each head reads. [old] only sounds during a fade. */
    private var head = NEAREST
    private var old = NEAREST
    private var fadeLeft = 0
    private var fadeLength = 1
    private var fadeLikeness = 1f

    /** 0 at SHIFT 0, 1 otherwise, and a ramp between, since the two are not at the same delay. */
    private var engaged = 0f

    private val toneFilter = Biquad()
    private var designedTone = Float.NaN

    private val guardA = Biquad()
    private val guardB = Biquad()

    init {
        build()
    }

    override fun prepare(sampleRate: Float, maxBlockFrames: Int) {
        if (sampleRate == this.sampleRate) return
        this.sampleRate = sampleRate
        build()
    }

    private fun build() {
        var size = 1
        while (size < sampleRate * LINE_MS / 1000f) size = size shl 1
        line = FloatArray(size)
        guarded = FloatArray(size)
        mask = size - 1
        search = Search(sampleRate)
        designedTone = Float.NaN
        guardA.lowPass(sampleRate, sampleRate * GUARD, BUTTERWORTH_4_QA)
        guardB.lowPass(sampleRate, sampleRate * GUARD, BUTTERWORTH_4_QB)
        reset()
    }

    override fun process(buffer: FloatArray, count: Int) {
        val semitones = shift.value + fine.value / 100f
        val shifting = semitones != 0f
        val ratio = 2f.pow(semitones / 12f)
        val up = ratio > 1f
        val guard = ratio > GUARD_FROM

        val toneHz = tone.value
        val toned = toneHz < TONE_OPEN
        if (toneHz != designedTone) {
            toneFilter.lowPass(sampleRate, toneHz, BUTTERWORTH_Q)
            designedTone = toneHz
        }
        val blend = mix.value * HALF_PI
        val wet = sin(blend)
        val dry = if (mix.value >= 1f) 0f else cos(blend)

        val fadeFrames = (sampleRate * FADE_MS / 1000f)
        val ramp = 1f / (sampleRate * ENGAGE_MS / 1000f)
        // Shifting up, the head being left keeps gaining on the input until it has faded out.
        val nearest = if (up) NEAREST + fadeFrames * (ratio - 1f) else NEAREST
        val drift = 1f - ratio

        val line = this.line
        val guarded = this.guarded
        val mask = this.mask
        val search = this.search
        val furthest = (line.size - 8).toFloat()

        for (i in 0 until count) {
            val x = buffer[i]
            write = (write + 1) and mask
            line[write] = x
            guarded[write] = guardB.process(guardA.process(x))
            search.feed(x)

            if (!shifting && engaged == 0f) {
                head = NEAREST
                fadeLeft = 0
                guarding = guard
                continue
            }

            head += drift
            if (fadeLeft == 0) {
                val jump = search.jump
                var landing = head
                if (drift > 0f && head >= nearest + jump) {
                    // Usually one jump; more when the last note was longer than this one.
                    landing = head - floor((head - nearest) / jump) * jump
                } else if (drift < 0f && head < nearest) {
                    landing = head + jump
                }
                if (landing != head || guard != guarding) {
                    old = head
                    oldGuarding = guarding
                    guarding = guard
                    head = landing
                    // Over well before the next jump is due, however fast the heads are drifting.
                    fadeLength = min(fadeFrames, FADE_SHARE * jump / abs(drift).coerceAtLeast(1e-6f)).toInt().coerceAtLeast(1)
                    fadeLeft = fadeLength
                    fadeLikeness = search.likeness
                }
            } else {
                old += drift
            }
            head = head.coerceIn(NEAREST, furthest)

            var shifted = read(if (guarding) guarded else line, mask, head)
            if (fadeLeft > 0) {
                val t = 1f - fadeLeft.toFloat() / fadeLength
                val a = t * t * (3f - 2f * t)
                val b = 1f - a
                // Holds the power level through the fade: two copies that match add in step, two
                // that do not add as strangers, and the likeness says where between this one is.
                val power = a * a + b * b + 2f * a * b * fadeLikeness
                val before = read(if (oldGuarding) guarded else line, mask, old.coerceIn(NEAREST, furthest))
                shifted = (shifted * a + before * b) / sqrt(power)
                fadeLeft--
            }
            // Run whether or not it is heard: brought in mid-note it would start from nothing.
            val rounded = toneFilter.process(shifted)
            if (toned) shifted = rounded

            engaged = if (shifting) min(1f, engaged + ramp) else (engaged - ramp).coerceAtLeast(0f)
            val effect = dry * x + wet * shifted
            buffer[i] = if (engaged == 1f) effect else x + (effect - x) * engaged
        }
    }

    /**
     * The line [distance] frames behind the newest sample, by a cubic through the four around it. A
     * straight line between two would dull the top as the fraction moves, which at these speeds is a
     * flutter.
     */
    private fun read(line: FloatArray, mask: Int, distance: Float): Float {
        val whole = distance.toInt()
        // Measured backwards in time, so the fraction runs from the newer sample to the older.
        val f = distance - whole
        val at = write - whole
        val y0 = line[(at + 1) and mask]
        val y1 = line[at and mask]
        val y2 = line[(at - 1) and mask]
        val y3 = line[(at - 2) and mask]
        val c1 = 0.5f * (y2 - y0)
        val c2 = y0 - 2.5f * y1 + 2f * y2 - 0.5f * y3
        val c3 = 0.5f * (y3 - y0) + 1.5f * (y1 - y2)
        return ((c3 * f + c2) * f + c1) * f + y1
    }

    override fun reset() {
        line.fill(0f)
        guarded.fill(0f)
        guarding = false
        write = 0
        head = NEAREST
        old = NEAREST
        fadeLeft = 0
        engaged = if (shift.value != 0f || fine.value != 0f) 1f else 0f
        toneFilter.reset()
        guardA.reset()
        guardB.reset()
        search.reset()
    }

    /**
     * Finds how far back the newest input repeats itself, a little at a time.
     *
     * Two passes. The first compares a window of a low-passed copy, thinned to about 8 kHz, with
     * itself at every distance from [SHORTEST_JUMP_MS] to [LONGEST_JUMP_MS], and takes the nearest one
     * that is about as good as the best, because a nearer one is less delay. The second settles the
     * last few samples of it at the full rate, since being one sample out at every jump is a buzz.
     *
     * Every figure is the correlation over the root of both powers, so it reads the same however hard
     * the string was hit, and is 1 for a perfect repeat.
     */
    private class Search(sampleRate: Float) {
        private val factor = (sampleRate / COARSE_HZ).toInt().coerceAtLeast(1)
        private val coarseRate = sampleRate / factor
        private val shortest = (coarseRate * SHORTEST_JUMP_MS / 1000f).toInt()
        private val longest = (coarseRate * LONGEST_JUMP_MS / 1000f).toInt()
        private val window = (coarseRate * WINDOW_MS / 1000f).toInt()

        private val filter = Biquad()
        private val coarse = FloatArray(powerOfTwo(window + longest + 2 * SLACK))
        private val coarseMask = coarse.size - 1
        private val fineLine = FloatArray(powerOfTwo(factor * (window + longest + 2 * SLACK)))
        private val fineMask = fineLine.size - 1

        private val likenesses = FloatArray(longest - shortest + 1)

        /** The fine window is the same length in time and the same number of steps at any rate. */
        private val stride = factor.coerceAtLeast(2) / 2
        private val fineTerms = window
        private val around = factor + 1
        private val fineLikenesses = FloatArray(2 * around + 1)

        private var fineWrite = 0
        private var coarseWrite = 0
        private var untilNext = factor

        private var step = 0
        private var coarseAnchor = 0
        private var fineAnchor = 0
        private var middle = 0

        /** The answer: how many frames to jump. */
        var jump = 0f
            private set

        /** How alike the two sides of that jump are, 0 to 1. */
        var likeness = 0f
            private set

        init {
            filter.lowPass(sampleRate, LISTEN_HZ, BUTTERWORTH_Q)
            reset()
        }

        fun feed(x: Float) {
            fineWrite = (fineWrite + 1) and fineMask
            fineLine[fineWrite] = x
            val low = filter.process(x)
            if (--untilNext > 0) return
            untilNext = factor
            coarseWrite = (coarseWrite + 1) and coarseMask
            coarse[coarseWrite] = low
            advance()
        }

        private fun advance() {
            if (step == 0) {
                coarseAnchor = coarseWrite
                fineAnchor = fineWrite
            }
            val lags = likenesses.size
            if (step < lags) {
                var n = 0
                while (n < LAGS_A_STEP && step < lags) {
                    likenesses[step] = alike(coarse, coarseMask, coarseAnchor, shortest + step, window, 1)
                    step++
                    n++
                }
                if (step == lags) middle = pick() * factor
                return
            }
            val k = step - lags
            fineLikenesses[k] = alike(fineLine, fineMask, fineAnchor, middle - around + k, fineTerms, stride)
            step++
            if (k == fineLikenesses.size - 1) {
                settle()
                step = 0
            }
        }

        /** The nearest peak that is nearly as good as the best one anywhere. */
        private fun pick(): Int {
            val all = likenesses
            var best = 0
            for (i in all.indices) if (all[i] > all[best]) best = i
            val enough = all[best] - NEARLY
            for (i in 1 until best) {
                if (all[i] >= enough && all[i] >= all[i - 1] && all[i] >= all[i + 1]) return shortest + i
            }
            return shortest + best
        }

        private fun settle() {
            val all = fineLikenesses
            var best = 0
            for (i in all.indices) if (all[i] > all[best]) best = i
            var offset = 0f
            if (best > 0 && best < all.size - 1) {
                // The top of the parabola through the peak and its neighbours.
                val bend = all[best - 1] - 2f * all[best] + all[best + 1]
                if (bend < -1e-9f) offset = (0.5f * (all[best - 1] - all[best + 1]) / bend).coerceIn(-0.5f, 0.5f)
            }
            // Silence resembles nothing, and the last note's answer is a better guess than none.
            if (all[best] <= 0f) {
                likeness = 0f
                return
            }
            jump = middle - around + best + offset
            likeness = all[best].coerceAtMost(1f)
        }

        private fun alike(from: FloatArray, mask: Int, anchor: Int, lag: Int, terms: Int, stride: Int): Float {
            var product = 0f
            var powerA = 0f
            var powerB = 0f
            var at = anchor
            for (n in 0 until terms) {
                val a = from[at and mask]
                val b = from[(at - lag) and mask]
                product += a * b
                powerA += a * a
                powerB += b * b
                at -= stride
            }
            val power = powerA * powerB
            return if (power > QUIET) product / sqrt(power) else 0f
        }

        fun reset() {
            coarse.fill(0f)
            fineLine.fill(0f)
            likenesses.fill(0f)
            fineLikenesses.fill(0f)
            filter.reset()
            fineWrite = 0
            coarseWrite = 0
            untilNext = factor
            step = 0
            jump = (shortest * factor).toFloat()
            likeness = 0f
        }

        private fun powerOfTwo(atLeast: Int): Int {
            var size = 1
            while (size < atLeast) size = size shl 1
            return size
        }
    }

    private companion object {
        const val HALF_PI = (PI / 2.0).toFloat()
        const val BUTTERWORTH_Q = 0.7071f
        const val BUTTERWORTH_4_QA = 0.5412f
        const val BUTTERWORTH_4_QB = 1.3066f

        /** As near the newest sample as the cubic, which reads one ahead of itself, can come. */
        const val NEAREST = 2f

        /** Room for the longest jump, the fade it ends in and the drift during it. */
        const val LINE_MS = 80f

        const val FADE_MS = 5f

        /** Of the time between two jumps. */
        const val FADE_SHARE = 0.5f

        const val ENGAGE_MS = 10f

        const val TONE_OPEN = 12_000f

        /** Of the sample rate: what an octave up, the furthest there is, leaves room for. */
        const val GUARD = 0.2f

        /** Five semitones. Under that, what folds back was above 18 kHz and lands above 16. */
        const val GUARD_FROM = 1.34f

        /**
         * Below this a high note would be jumping all the time; it jumps several cycles instead.
         * Above the longest there is nothing to find: it is a cycle of 40 Hz, under a seven-string.
         */
        const val SHORTEST_JUMP_MS = 6f
        const val LONGEST_JUMP_MS = 25f
        const val WINDOW_MS = 15f

        const val COARSE_HZ = 8_000f

        /** The search listens to the fundamental and the first few harmonics, not to the pick. */
        const val LISTEN_HZ = 1_500f

        /** A whole search is about 60 steps of an eighth of a millisecond. */
        const val LAGS_A_STEP = 4

        const val NEARLY = 0.05f
        const val SLACK = 64

        /** Product of two powers, so this is a signal around -120 dB. */
        const val QUIET = 1e-20f
    }
}
