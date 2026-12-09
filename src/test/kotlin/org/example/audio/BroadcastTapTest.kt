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

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class BroadcastTapTest {

    private fun block(start: Int, n: Int) = FloatArray(n) { (start + it) * 1e-6f }

    @Test
    fun `off, nothing is copied`() {
        val tap = BroadcastTap()
        tap.feed(block(0, 64), 64)
        assertEquals(0L, tap.written)
    }

    @Test
    fun `a reader gets every sample in order, in blocks of any size, across the wrap`() {
        val tap = BroadcastTap().apply { enabled = true }
        val out = FloatArray(1000)
        var fed = 0
        var position = 0L
        var expected = 0
        // Several times round the ring, read in pieces that never line up with the blocks.
        while (fed < BroadcastTap.RING_SIZE * 3) {
            tap.feed(block(fed, 37), 37)
            fed += 37
            if (fed % (37 * 11) == 0) {
                while (true) {
                    val n = tap.read(position, out, 1000)
                    if (n == 0) break
                    for (i in 0 until n) assertEquals((expected + i) * 1e-6f, out[i], "sample ${expected + i}")
                    expected += n
                    position += n
                }
            }
        }
        assertTrue(expected > BroadcastTap.RING_SIZE * 2, "the reader went round the ring")
    }

    @Test
    fun `a reader that falls behind skips to the newest rather than send stale audio`() {
        val tap = BroadcastTap().apply { enabled = true }
        repeat(BroadcastTap.RING_SIZE / 64) { tap.feed(block(it * 64, 64), 64) }
        val caughtUp = tap.catchUp(0L)
        assertEquals(tap.written - BroadcastTap.RESTART_BEHIND, caughtUp)
        // One that is keeping up stays where it is.
        assertEquals(tap.written - 100, tap.catchUp(tap.written - 100))
    }

    @Test
    fun `a rate change moves the epoch, the same rate does not`() {
        val tap = BroadcastTap()
        tap.prepare(48_000)
        val epoch = tap.epoch
        tap.prepare(48_000)
        assertEquals(epoch, tap.epoch)
        tap.prepare(96_000)
        assertNotEquals(epoch, tap.epoch)
        assertEquals(96_000, tap.sampleRate)
    }

    @Test
    fun `the warm-up leaves nothing behind`() {
        val tap = BroadcastTap()
        tap.warmUp(block(0, 64), 64, 400)
        assertEquals(0L, tap.written)
        assertEquals(false, tap.enabled)
    }

    @Test
    fun `read copies no more than asked`() {
        val tap = BroadcastTap().apply { enabled = true }
        tap.feed(block(0, 64), 64)
        val out = FloatArray(16)
        assertEquals(16, tap.read(0L, out, 100))
        assertContentEquals(block(0, 16), out)
    }
}
