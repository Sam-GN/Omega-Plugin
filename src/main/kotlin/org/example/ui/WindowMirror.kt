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

import org.example.broadcast.Frame
import org.example.broadcast.FrameSource
import org.example.util.Log
import java.awt.BasicStroke
import java.awt.Color
import java.awt.Component
import java.awt.Container
import java.awt.Graphics2D
import java.awt.MouseInfo
import java.awt.Point
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.awt.image.DataBufferInt
import java.io.ByteArrayOutputStream
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit
import javax.imageio.IIOImage
import javax.imageio.ImageIO
import javax.imageio.ImageWriteParam
import javax.imageio.stream.MemoryCacheImageOutputStream
import javax.swing.JComponent
import javax.swing.JFrame
import javax.swing.JPopupMenu
import javax.swing.JWindow
import javax.swing.SwingUtilities
import javax.swing.Timer
import kotlin.math.ceil
import kotlin.math.min

/**
 * The picture of the window that *Share to browser* sends: [root] — everything below the title bar —
 * painted into an image fifteen times a second and encoded as JPEG.
 *
 * Painted, not modelled. Every pedal, slot type and animation appears the day it is written and
 * looks exactly as it does in the window, because this is the window's own paint.
 *
 * - **What is in it:** [root], and every popup a control inside [root] opened — a pedal's type, FEEL,
 *   SIG — whether Swing drew it in the frame's layered pane or, reaching past the window's edge, in a
 *   window of its own. Plus a dot where the mouse is.
 * - **What is not:** the title bar and its ☰ menu (a popup whose invoker is outside [root]), every
 *   dialog, and the popped-out loop box, which are windows this never asks to paint.
 * - **Where the cost goes:** the paint is on the event thread, a few milliseconds a tick. The encoder
 *   is a thread of its own and skips a frame identical to the last one, so a still window costs a
 *   comparison rather than an encode. Neither touches the audio thread; the encoder's garbage is
 *   the only garbage, which `realtimeRatio` is there to judge.
 *
 * Two images, alternating: the event thread paints one only while the encoder is idle, and the
 * encoder compares it with the other, which holds the frame before. Nothing here knows the OS.
 */
class WindowMirror(
    private val frame: JFrame,
    private val root: JComponent,
) : FrameSource {

    private val images = arrayOfNulls<BufferedImage>(2)
    private var next = 0

    /** True from a submission until the encoder has finished with it. */
    @Volatile
    private var busy = false

    private val inbox = ArrayBlockingQueue<Int>(1)
    private val timer = Timer(TICK_MILLIS) { tick() }

    @Volatile
    private var running = false
    private var encoder: Thread? = null

    private val frameLock = Object()
    private var latest: Frame? = null
    private var sequence = 0L

    /** On the event thread. */
    fun start() {
        if (running) return
        running = true
        encoder = Thread({ encodeLoop() }, "omega-share-encoder").apply {
            isDaemon = true
            priority = Thread.NORM_PRIORITY
            start()
        }
        timer.start()
    }

    /** On the event thread. */
    fun stop() {
        running = false
        timer.stop()
        encoder?.interrupt()
        encoder = null
    }

    override fun awaitFrame(after: Long, timeoutMillis: Long): Frame? {
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMillis)
        synchronized(frameLock) {
            while (true) {
                val f = latest
                if (f != null && f.sequence > after) return f
                val left = deadline - System.nanoTime()
                if (left <= 0) return null
                TimeUnit.NANOSECONDS.timedWait(frameLock, left)
            }
        }
    }

    private fun tick() {
        if (!running || busy || !root.isShowing) return
        val w = root.width
        val h = root.height
        if (w <= 0 || h <= 0) return
        // The screen's own scale keeps HiDPI text sharp, capped at a width a meeting can carry: Meet
        // sends little more than 1080p, and a larger image is encoding work for nothing.
        val screenScale = frame.graphicsConfiguration?.defaultTransform?.scaleX ?: 1.0
        val scale = min(screenScale, MAX_WIDTH.toDouble() / w)
        val pw = ceil(w * scale).toInt().coerceAtLeast(1)
        val ph = ceil(h * scale).toInt().coerceAtLeast(1)
        val index = next
        var image = images[index]
        if (image == null || image.width != pw || image.height != ph) {
            image = BufferedImage(pw, ph, BufferedImage.TYPE_INT_RGB)
            images[index] = image
        }
        val g = image.createGraphics()
        try {
            g.color = Theme.BACKGROUND
            g.fillRect(0, 0, pw, ph)
            g.scale(scale, scale)
            paintWindow(g)
            paintPointer(g)
        } catch (t: Throwable) {
            // A paint that fails here must not take the event thread's timer down with it.
            Log.error("share", "The window could not be painted for the browser.", t)
            return
        } finally {
            g.dispose()
        }
        next = 1 - index
        busy = true
        inbox.offer(index)
    }

    /** [root] and its popups, in [root]'s coordinates, through the layered pane so popups are in it. */
    private fun paintWindow(g: Graphics2D) {
        val layered = frame.layeredPane
        val origin = SwingUtilities.convertPoint(root, 0, 0, layered)
        g.clipRect(0, 0, root.width, root.height)
        g.translate(-origin.x, -origin.y)
        // Back to front: in a layered pane index 0 is the topmost.
        for (i in layered.componentCount - 1 downTo 0) {
            val c = layered.getComponent(i)
            if (!c.isVisible || !belongs(c)) continue
            val cg = g.create(c.x, c.y, c.width, c.height)
            try {
                c.paint(cg)
            } finally {
                cg.dispose()
            }
        }
        g.translate(origin.x, origin.y)
        // Popups too wide or tall for the window are windows of their own, owned by the frame.
        val rootOnScreen = root.locationOnScreen
        for (owned in frame.ownedWindows) {
            if (owned !is JWindow || !owned.isShowing || !belongs(owned.contentPane)) continue
            val at = owned.locationOnScreen
            val cg = g.create(at.x - rootOnScreen.x, at.y - rootOnScreen.y, owned.width, owned.height)
            try {
                owned.rootPane.paint(cg)
            } finally {
                cg.dispose()
            }
        }
    }

    /**
     * Whether a layer or a popup window is part of the picture: anything that holds no popup menu
     * (the content, a tooltip), and a popup menu only if a control inside [root] opened it. The ☰
     * menu and its submenus were opened from the title bar, and so are left out.
     */
    private fun belongs(c: Component): Boolean {
        val menu = findPopup(c) ?: return true
        val invoker = menu.invoker ?: return false
        return SwingUtilities.isDescendingFrom(invoker, root)
    }

    private fun findPopup(c: Component): JPopupMenu? {
        if (c is JPopupMenu) return c
        if (c is Container) {
            for (child in c.components) findPopup(child)?.let { return it }
        }
        return null
    }

    /** A dot where the mouse is, so viewers see what the player reaches for. */
    private fun paintPointer(g: Graphics2D) {
        val info = MouseInfo.getPointerInfo() ?: return
        val p = Point(info.location)
        SwingUtilities.convertPointFromScreen(p, root)
        if (p.x < 0 || p.y < 0 || p.x >= root.width || p.y >= root.height) return
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
        g.color = POINTER_HALO
        g.fillOval(p.x - HALO, p.y - HALO, HALO * 2, HALO * 2)
        g.color = Theme.ACCENT
        g.fillOval(p.x - DOT, p.y - DOT, DOT * 2, DOT * 2)
        g.color = Theme.TEXT
        g.stroke = BasicStroke(1.2f)
        g.drawOval(p.x - DOT, p.y - DOT, DOT * 2, DOT * 2)
    }

    private fun encodeLoop() {
        val writer = ImageIO.getImageWritersByFormatName("jpg").next()
        val param = writer.defaultWriteParam.apply {
            compressionMode = ImageWriteParam.MODE_EXPLICIT
            compressionQuality = QUALITY
        }
        val bytes = ByteArrayOutputStream(256 * 1024)
        try {
            while (running) {
                val index = inbox.poll(500, TimeUnit.MILLISECONDS) ?: continue
                try {
                    val image = images[index] ?: continue
                    val before = images[1 - index]
                    if (before != null && same(image, before) && latest != null) continue
                    bytes.reset()
                    MemoryCacheImageOutputStream(bytes).use { out ->
                        writer.output = out
                        writer.write(null, IIOImage(image, null, null), param)
                    }
                    publish(bytes.toByteArray())
                } finally {
                    busy = false
                }
            }
        } catch (_: InterruptedException) {
            // Stopped.
        } catch (t: Throwable) {
            Log.error("share", "The window picture could not be encoded.", t)
        } finally {
            writer.dispose()
            busy = false
        }
    }

    private fun same(a: BufferedImage, b: BufferedImage): Boolean {
        if (a.width != b.width || a.height != b.height) return false
        val x = (a.raster.dataBuffer as DataBufferInt).data
        val y = (b.raster.dataBuffer as DataBufferInt).data
        return x.contentEquals(y)
    }

    private fun publish(jpeg: ByteArray) {
        synchronized(frameLock) {
            latest = Frame(++sequence, jpeg)
            frameLock.notifyAll()
        }
    }

    private companion object {
        /** Fifteen frames a second. */
        const val TICK_MILLIS = 66
        const val MAX_WIDTH = 1920
        const val QUALITY = 0.85f
        const val DOT = 5
        const val HALO = 10
        val POINTER_HALO = Color(0xFF, 0x8A, 0x3D, 0x55)
    }
}
