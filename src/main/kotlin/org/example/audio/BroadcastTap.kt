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
package org.example.audio

import org.example.dsp.DEFAULT_SAMPLE_RATE

/**
 * What *Share to browser* sends: the finished sound, copied off the audio thread into a ring.
 *
 * The same shape as the tuner's ring. The audio thread calls [feed] once a block, at the very end
 * of `AudioEngine.renderBlock` — the buffer as it goes to the device, master, after-lanes and click
 * all in it — and that is one copy and one volatile store, and nothing at all while [enabled] is
 * off. The broadcast server's thread calls [read] with a position of its own, every few
 * milliseconds, and sends what it got.
 *
 * Not in `org.example.broadcast`, which holds the server: the engine reaches this class from the
 * callback, and the callback's package should not lead into one that opens sockets. Nothing here
 * knows a browser exists.
 */
class BroadcastTap {

    /** Whether [feed] copies anything. One volatile store from the UI, like a pedal's switch. */
    @Volatile
    var enabled: Boolean = false

    /**
     * About six seconds at 44.1 kHz, three at 96. The reader takes what is there every ten
     * milliseconds, so this only has to outlast a stalled reader long enough not to matter; one
     * that falls further behind than [SLACK] skips ahead rather than send stale audio.
     */
    private val ring = FloatArray(RING_SIZE)

    /** Samples ever written. Written by the audio thread alone; read as a whole by [read]. */
    @Volatile
    var written: Long = 0L
        private set

    /** The rate the samples were written at: what the stream was last prepared for. */
    @Volatile
    var sampleRate: Int = DEFAULT_SAMPLE_RATE.toInt()
        private set

    /**
     * Changes whenever [sampleRate] does. A reader seeing a new epoch skips to the newest sample,
     * so no sample of one rate is ever sent labelled with another.
     */
    @Volatile
    var epoch: Int = 0
        private set

    /** On the opening thread, with the rate the device granted. Allocates nothing. */
    fun prepare(rate: Int) {
        if (rate != sampleRate) {
            sampleRate = rate
            epoch++
        }
    }

    /** The audio thread: [frames] of the finished output into the ring. Nothing else happens here. */
    fun feed(output: FloatArray, frames: Int) {
        if (!enabled) return
        val r = ring
        val mask = r.size - 1
        val w = written
        val start = (w and mask.toLong()).toInt()
        for (i in 0 until frames) r[(start + i) and mask] = output[i]
        written = w + frames
    }

    /**
     * Copies up to [max] samples from position [from] into [into], and returns how many. Any thread
     * but the audio thread. A [from] that has fallen more than [SLACK] behind is the caller's to
     * fix with [catchUp]; this copies what it is asked for.
     */
    fun read(from: Long, into: FloatArray, max: Int): Int {
        val end = written
        val n = minOf((end - from).coerceAtLeast(0L), max.toLong(), into.size.toLong()).toInt()
        val r = ring
        val mask = r.size - 1
        for (i in 0 until n) into[i] = r[((from + i) and mask.toLong()).toInt()]
        return n
    }

    /**
     * Where a reader at [position] should read from next: where it is, or — when it has fallen so far
     * behind that the writer is about to overtake it — close to the newest sample.
     */
    fun catchUp(position: Long): Long {
        val end = written
        return if (end - position > SLACK || position > end) end - RESTART_BEHIND.coerceAtMost(end) else position
    }

    /**
     * Runs [feed] so it is compiled before the stream starts, then forgets what it wrote. On the
     * opening thread, from the engine's warm-up: the switch is pressed while the stream runs.
     */
    fun warmUp(output: FloatArray, frames: Int, blocks: Int) {
        val was = enabled
        val before = written
        enabled = true
        try {
            repeat(blocks) { feed(output, frames) }
        } finally {
            enabled = was
            written = before
        }
    }

    companion object {
        /** Power of two, so the index is a mask. 1 MB. */
        const val RING_SIZE = 1 shl 18

        /** Half the ring: a reader this far behind is about to be overwritten. */
        const val SLACK = (RING_SIZE / 2).toLong()

        /** Where a reader that fell behind starts again: a few milliseconds back from the newest. */
        const val RESTART_BEHIND = 512L
    }
}
