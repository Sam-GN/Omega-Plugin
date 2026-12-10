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
import kotlin.math.pow
import kotlin.math.sqrt
import kotlin.math.tanh

/**
 * A nylon-string or acoustic guitar with a bridge pickup, turned towards a solid-body electric
 * (2.5.0).
 *
 * The guitar only: no amp, no cabinet, no reverb. What comes out is meant to be what an electric's
 * jack gives, for the rest of the board to work on. The reasoning and the measurements are in
 * `docs/pickup-optional.md`. Five things separate the two instruments, taken in this order:
 *
 * 1. **The body.** A hollow box adds a broad hump around its air and top resonances. Two dips, BODY.
 * 2. **The pick.** On nylon nearly everything above 2 kHz is the first few hundredths of a second.
 *    The part above [SPLIT_HZ] is turned down while it is rising, PICK.
 * 3. **The steel.** A nylon string's upper harmonics die about three times faster than a steel
 *    string's, so a filter has nothing to raise. They are made here by bending the middle of the
 *    note, and held at a level that follows the *whole* note, which is the part that rings: STEEL.
 * 4. **Where the pickup is.** A coil hears the string at one point, and so cannot hear a harmonic
 *    that is still there. Relative to the bridge, which hears them all, a coil at distance `d` is
 *    the signal minus itself `2d / c` later, `c` being the speed of a wave on the string: PICKUP.
 * 5. **What the pickup is.** A coil and its cable are a second-order low-pass with a peak at the
 *    corner: VOICE places it, and TONE pulls it down as the guitar's own tone control does.
 *
 * **One delay for six strings is a compromise.** `c` differs four to one between the outer strings
 * and the strings arrive mixed, so [WAVE_SPEED] is a middle string's and the delayed copy is dulled
 * by [APERTURE_HZ], which leaves the first notch, the one that is heard, and blurs the later ones
 * that would be in the wrong place for most strings anyway.
 *
 * No latency: the undelayed signal is always the larger part of the sum.
 */
class Electric : AudioProcessor {

    override val name = "Electric"

    @Volatile
    override var enabled = false

    val pickup = Parameter.stops("Pickup", listOf("BRIDGE", "INNER", "BOTH", "OUTER", "NECK"), default = 5)
    val voice = Parameter.stops("Voice", listOf("MODERN", "VINTAGE", "SINGLE"))
    val tone = Parameter("Tone", 0f, 1f, 1f)
    val steel = Parameter("Steel", 0f, 1f, 0.5f)
    val body = Parameter("Body", 0f, 1f, 0f, ends = "SOLID" to "HOLLOW")
    val pick = Parameter("Pick", 0f, 1f, 0.4f, ends = "SOFT" to "NATURAL")

    override val parameters = listOf(pickup, voice, tone, steel, body, pick)

    private var sampleRate = DEFAULT_SAMPLE_RATE

    private val rumble = Biquad()
    private val air = Biquad()
    private val top = Biquad()
    private val quack = Biquad()
    private val split = Biquad()
    private val bandLow = Biquad()
    private val bandHigh = Biquad()
    private val madeA = Biquad()
    private val madeB = Biquad()
    private val aperture = Biquad()
    private val warmth = Biquad()
    private val resonance = Biquad()

    private var line = FloatArray(lineFrames())
    private var writeIndex = 0

    /** How much of each coil is heard, and how far behind the bridge it is in frames. Both glide. */
    private val weights = FloatArray(COILS)
    private val wantedWeights = FloatArray(COILS)
    private val delays = FloatArray(COILS)

    private var pickFast = 0f
    private var pickSlow = 0f
    private var pickGain = 1f
    private var bandEnvelope = 0f
    private var noteEnvelope = 0f

    /** The settings as heard, moving towards the knobs a step every [CHUNK] frames. */
    private var bodyNow = Float.NaN
    private var cornerNow = 0f
    private var peakNow = 0f
    private var warmthNow = 0f
    private var trimNow = 0f
    private var steelNow = 0f

    private var glide = 0f
    private var chunkGlide = 0f
    private var fastUp = 0f
    private var fastDown = 0f
    private var slowUp = 0f
    private var slowDown = 0f
    private var envelopeUp = 0f
    private var envelopeDown = 0f
    private var noteUp = 0f

    init {
        design()
        reset()
    }

    override fun prepare(sampleRate: Float, maxBlockFrames: Int) {
        if (sampleRate == this.sampleRate) return
        this.sampleRate = sampleRate
        line = FloatArray(lineFrames())
        design()
        reset()
    }

    /** Everything fixed by the rate alone. */
    private fun design() {
        val rate = sampleRate
        rumble.highPass(rate, 60f, BUTTERWORTH_Q)
        quack.peaking(rate, QUACK_HZ, QUACK_DB, 0.8f)
        split.lowPass(rate, SPLIT_HZ, 0.5f)
        bandLow.highPass(rate, BAND_LOW_HZ, BUTTERWORTH_Q)
        bandHigh.lowPass(rate, BAND_HIGH_HZ, BUTTERWORTH_Q)
        madeA.highPass(rate, MADE_HZ, BUTTERWORTH_4_QA)
        madeB.highPass(rate, MADE_HZ, BUTTERWORTH_4_QB)
        aperture.lowPass(rate, APERTURE_HZ, 0.5f)
        // Less what the dulling filter delays the copy by, or every notch would land low.
        val dulled = 2f / (2f * PI.toFloat() * APERTURE_HZ)
        for (coil in 0 until COILS) delays[coil] = (2f * DISTANCES[coil] / WAVE_SPEED - dulled) * rate
        glide = 1f - coefficient(GLIDE_MS)
        chunkGlide = 1f - exp(-CHUNK * 1000f / (GLIDE_MS * rate))
        fastUp = coefficient(0.5f)
        fastDown = coefficient(40f)
        slowUp = coefficient(25f)
        slowDown = coefficient(250f)
        envelopeUp = coefficient(2f)
        envelopeDown = coefficient(60f)
        // Slower up than the pick: made brightness belongs to the note, and there is enough in the pick.
        noteUp = coefficient(15f)
    }

    override fun process(buffer: FloatArray, count: Int) {
        var from = 0
        while (from < count) {
            val to = minOf(from + CHUNK, count)
            follow(chunkGlide)
            run(buffer, from, to)
            from = to
        }
    }

    /**
     * Moves the settings [share] of the way to the knobs, re-deriving a filter only while it moves.
     * Glided because a filter re-tuned in one step leaves its memory belonging to the old one, which
     * is a click.
     */
    private fun follow(share: Float) {
        val place = pickup.stop
        val kind = voice.stop
        wantedWeights.fill(0f)
        when (place) {
            0 -> pair(0, 1f, kind)
            1 -> { wantedWeights[1] = 0.5f; wantedWeights[2] = 0.5f }
            2 -> { pair(0, 0.5f, kind); pair(2, 0.5f, kind) }
            3 -> { wantedWeights[0] = 0.5f; wantedWeights[3] = 0.5f }
            else -> pair(2, 1f, kind)
        }
        steelNow += (steel.value - steelNow) * share
        trimNow += (TRIMS[place] - trimNow) * share

        val wantedBody = body.value
        if (wantedBody != bodyNow) {
            bodyNow = approach(bodyNow, wantedBody, share, 1e-3f)
            air.peaking(sampleRate, AIR_HZ, AIR_DB * (1f - bodyNow), 1.2f)
            top.peaking(sampleRate, TOP_HZ, TOP_DB * (1f - bodyNow), 0.9f)
        }

        val wantedWarmth = WARMTHS[place]
        if (wantedWarmth != warmthNow) {
            warmthNow = approach(warmthNow, wantedWarmth, share, 1e-2f)
            warmth.lowShelf(sampleRate, WARMTH_HZ, warmthNow, 0.7f)
        }

        // The tone control is a capacitor across the coil: it takes the corner down, evenly to the
        // ear, and flattens the peak on the way.
        val turned = tone.value
        val wantedCorner = DARKEST_HZ * (CORNERS[kind] / DARKEST_HZ).pow(turned)
        val wantedPeak = DARKEST_Q + (PEAKS[kind] - DARKEST_Q) * turned
        if (wantedCorner != cornerNow || wantedPeak != peakNow) {
            cornerNow = approach(cornerNow, wantedCorner, share, 1f)
            peakNow = approach(peakNow, wantedPeak, share, 1e-3f)
            resonance.lowPass(sampleRate, cornerNow, peakNow)
        }
    }

    /** One pickup: both its coils, or the one nearer its end of the string when it is a single. */
    private fun pair(first: Int, share: Float, kind: Int) {
        if (kind == SINGLE) {
            wantedWeights[if (first == 0) 0 else first + 1] = share
        } else {
            wantedWeights[first] = share / 2f
            wantedWeights[first + 1] = share / 2f
        }
    }

    private fun approach(now: Float, wanted: Float, share: Float, near: Float): Float =
        if (now.isNaN() || abs(wanted - now) < near) wanted else now + (wanted - now) * share

    private fun run(buffer: FloatArray, from: Int, to: Int) {
        val line = this.line
        val size = line.size
        val weights = this.weights
        val wanted = this.wantedWeights
        val delays = this.delays
        val soft = 1f - pick.value
        val made = steelNow * STEEL_GAIN
        val trim = trimNow
        val glide = this.glide
        var w = writeIndex

        for (i in from until to) {
            val x = quack.process(top.process(air.process(rumble.process(buffer[i]))))

            // The pick: the upper part alone, turned down by how fast it is rising against itself.
            val low = split.process(x)
            val high = x - low
            val size1 = abs(high)
            pickFast = size1 + (if (size1 > pickFast) fastUp else fastDown) * (pickFast - size1)
            pickSlow = size1 + (if (size1 > pickSlow) slowUp else slowDown) * (pickSlow - size1)
            val rising = ((pickFast - pickSlow) / (pickSlow + FLOOR) - SETTLED).coerceIn(0f, 1f)
            pickGain += (1f - soft * rising - pickGain) * glide
            var y = low + high * pickGain

            // The steel: the middle of the note at a constant size, bent, and given the note's size.
            val middle = bandHigh.process(bandLow.process(x))
            val middleSize = abs(middle)
            val noteSize = abs(x)
            bandEnvelope = middleSize + (if (middleSize > bandEnvelope) envelopeUp else envelopeDown) *
                (bandEnvelope - middleSize)
            noteEnvelope = noteSize + (if (noteSize > noteEnvelope) noteUp else envelopeDown) *
                (noteEnvelope - noteSize)
            // A middle far quieter than the note is not blown up to meet it: that would be its noise.
            val u = DRIVE * middle / (bandEnvelope + NOTE_SHARE * noteEnvelope + FLOOR) + LEAN
            val bent = u / sqrt(1f + u * u) - LEAN_REST
            y += madeB.process(madeA.process(bent * noteEnvelope)) * made

            // The pickup: each coil hears the string less its reflection off the bridge.
            line[w] = aperture.process(y)
            var reflected = 0f
            for (coil in 0 until COILS) {
                val share = weights[coil] + (wanted[coil] - weights[coil]) * glide
                weights[coil] = share
                // Whole sample and fraction first, then an integer wrap; see `Chorus.read` (2.1.2).
                val back = w - delays[coil]
                var i0 = floor(back).toInt()
                val fraction = back - i0
                if (i0 < 0) i0 += size
                val i1 = if (i0 + 1 >= size) 0 else i0 + 1
                reflected += (line[i0] + (line[i1] - line[i0]) * fraction) * share
            }
            w = if (w + 1 >= size) 0 else w + 1

            val sensed = warmth.process(y - reflected * REFLECTION)
            buffer[i] = limit(resonance.process(sensed) * trim)
        }
        writeIndex = w
    }

    override fun reset() {
        rumble.reset()
        air.reset()
        top.reset()
        quack.reset()
        split.reset()
        bandLow.reset()
        bandHigh.reset()
        madeA.reset()
        madeB.reset()
        aperture.reset()
        warmth.reset()
        resonance.reset()
        line.fill(0f)
        writeIndex = 0
        pickFast = 0f
        pickSlow = 0f
        pickGain = 1f
        bandEnvelope = 0f
        noteEnvelope = 0f
        // Straight to the knobs: there is nothing sounding for a glide to protect.
        bodyNow = Float.NaN
        warmthNow = Float.NaN
        cornerNow = Float.NaN
        peakNow = Float.NaN
        follow(1f)
        steelNow = steel.value
        trimNow = TRIMS[pickup.stop]
        wantedWeights.copyInto(weights)
    }

    /** Exactly the input below [KNEE]; above it, bends towards 1 and never gets there. */
    private fun limit(x: Float): Float {
        val magnitude = abs(x)
        if (magnitude <= KNEE) return x
        val bent = KNEE + (1f - KNEE) * tanh((magnitude - KNEE) / (1f - KNEE))
        return if (x < 0f) -bent else bent
    }

    private fun lineFrames(): Int = (sampleRate * LINE_MS / 1000f).toInt() + 4

    private fun coefficient(milliseconds: Float): Float = exp(-1000f / (milliseconds * sampleRate))

    companion object {
        private const val COILS = 4
        private const val SINGLE = 2

        /**
         * The coils' distances from the bridge in metres: bridge pickup, then neck pickup, on a
         * 24-fret guitar of the usual 648 mm scale.
         */
        internal val DISTANCES = floatArrayOf(0.036f, 0.054f, 0.138f, 0.156f)

        /** Metres a second on a middle string: twice the scale times its open frequency. */
        internal const val WAVE_SPEED = 340f

        /** How much of the reflection is heard; a coil is wide, so the notches are not bottomless. */
        private const val REFLECTION = 0.85f
        private const val APERTURE_HZ = 4000f

        /** By position. What the one shared delay takes too much of from the low strings. */
        private val WARMTHS = floatArrayOf(9f, 8f, 7f, 7f, 6f)
        private const val WARMTH_HZ = 170f

        /** By position: level-matched, so PICKUP changes the colour and not the loudness. */
        private val TRIMS = floatArrayOf(1.9f, 1.26f, 1.33f, 1.35f, 1f)

        /** By voice: where the pickup's resonance is and how tall. */
        private val CORNERS = floatArrayOf(3400f, 4000f, 5500f)
        private val PEAKS = floatArrayOf(1.8f, 1.5f, 2f)
        private const val DARKEST_HZ = 600f
        private const val DARKEST_Q = 0.8f

        private const val AIR_HZ = 110f
        private const val AIR_DB = -3f
        private const val TOP_HZ = 210f
        private const val TOP_DB = -4f

        /** The hard middle a pickup under the saddle has and a magnetic one does not. */
        private const val QUACK_HZ = 1800f
        private const val QUACK_DB = -3f

        private const val SPLIT_HZ = 2000f

        /** How far the quick follower sits above the slow one on a held note, which is not an attack. */
        private const val SETTLED = 0.25f

        private const val BAND_LOW_HZ = 400f
        private const val BAND_HIGH_HZ = 1800f
        private const val MADE_HZ = 2800f
        private const val DRIVE = 2.5f
        private const val LEAN = 0.4f
        private val LEAN_REST = LEAN / sqrt(1f + LEAN * LEAN)
        private const val NOTE_SHARE = 0.05f
        private const val STEEL_GAIN = 4f

        private const val GLIDE_MS = 5f
        private const val CHUNK = 32
        private const val LINE_MS = 2f
        private const val KNEE = 0.8f
        private const val FLOOR = 1e-4f

        private const val BUTTERWORTH_Q = 0.7071f
        private const val BUTTERWORTH_4_QA = 0.5412f
        private const val BUTTERWORTH_4_QB = 1.3066f
    }
}
