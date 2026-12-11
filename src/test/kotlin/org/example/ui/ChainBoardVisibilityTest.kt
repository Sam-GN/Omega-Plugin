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
package org.example.ui

import org.example.dsp.FxSlot
import org.example.dsp.Gain
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The eye against a preset load. The board is never laid out here, so it has no width and
 * [ChainBoard.refreshVisibility] sets each pedal's visibility at once rather than animating it.
 *
 * Both tests failed before 2.5.1: a slot that arrived exempt — created by the load to match a
 * preset with more slots than the board, or added with + before it — stayed on screen switched off.
 */
class ChainBoardVisibilityTest {

    private fun ChainBoard.isShown(effect: org.example.dsp.AudioProcessor) =
        panelFor(effect)!!.isVisible

    /** What `Board.apply` does with a three-slot preset on a one-slot board, in that order. */
    @Test
    fun `slots a preset load creates are hidden when the preset switches them off`() {
        val gain = Gain()
        val fx1 = FxSlot(1).apply { enabled = true }
        val board = ChainBoard(listOf(gain, fx1))
        board.hideDisabled = true

        // Board.syncSlots, with the eye on.
        val fx2 = FxSlot(2)
        val fx3 = FxSlot(3)
        board.addPanel(fx2, fx1)
        board.addPanel(fx3, fx2)
        // Preset.applyTo, then the board catching up.
        fx2.enabled = false
        fx3.enabled = false
        gain.enabled = false
        board.syncFromEffects()

        assertTrue(board.isShown(fx1), "FX 1 is on and belongs on the board")
        assertFalse(board.isShown(fx2), "FX 2 is off and the eye is on")
        assertFalse(board.isShown(fx3), "FX 3 is off and the eye is on")
        assertFalse(board.isShown(gain), "Gain is off and the eye is on")
    }

    @Test
    fun `a slot added with plus stays until a preset switches it off`() {
        val fx1 = FxSlot(1).apply { enabled = true }
        val board = ChainBoard(listOf(fx1))
        board.hideDisabled = true

        val fx2 = FxSlot(2)
        board.addPanel(fx2, fx1)
        assertFalse(fx2.enabled, "a new slot starts off")
        // The + rule this must not break: what was just added does not vanish on arrival.
        board.refreshVisibility()
        assertTrue(board.isShown(fx2), "a slot just added with + is exempt from the eye")

        // A preset with two slots: nothing is added, and FX 2 is switched off by it.
        fx2.enabled = false
        board.syncFromEffects()
        assertFalse(board.isShown(fx2), "the preset switched FX 2 off, so the eye hides it")
    }
}
