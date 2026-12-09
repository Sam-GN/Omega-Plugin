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
package org.example.broadcast

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import org.example.audio.BroadcastTap
import org.example.util.Log
import java.io.IOException
import java.io.OutputStream
import java.net.BindException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/**
 * *Share to browser*'s server: one page, its sound and a picture of the window, to this computer only.
 *
 * The one socket the program opens outside `org.example.update`, and the promise on the About dialog
 * says so. Three things keep it what the promise says it is:
 *
 * - **Bound to the loopback address and nothing else** ([bindAddress]). Never the LAN; another machine
 *   cannot reach it. `BroadcastServerTest` reads this file and fails if it ever binds anything else.
 * - **A token in every path**, so another program on the same computer cannot guess its way in, and
 *   a `Host` header check, so a web page that points a name of its own at 127.0.0.1 is refused.
 * - **Nothing that accepts input.** GET only, three paths; the page can watch and listen and do
 *   nothing else.
 *
 * Started by the ☰ switch and stopped by it or by quitting; never on its own. One viewer at a time:
 * a new connection to the sound or the picture ends the one before it.
 *
 * Pure Java — `com.sun.net.httpserver` from `jdk.httpserver` — and nothing in it knows the OS, so it is
 * the same on Windows and Linux.
 */
class BroadcastServer private constructor(
    private val server: HttpServer,
    private val pool: ExecutorService,
    private val tap: BroadcastTap,
    private val frames: FrameSource,
    private val page: ByteArray,
    val port: Int,
    private val token: String,
) {

    /** What the browser opens. */
    val url: String get() = "http://$HOST:$port/$token/"

    @Volatile
    private var running = true

    /** Bumped by each new viewer of each stream; a handler that sees it move ends. */
    private val audioViewer = AtomicInteger()
    private val screenViewer = AtomicInteger()

    private fun handle(exchange: HttpExchange) {
        try {
            val route = route(
                exchange.requestMethod,
                exchange.requestURI.rawPath,
                exchange.requestHeaders.getFirst("Host"),
                token,
                port,
            )
            when (route) {
                Route.PAGE -> sendPage(exchange)
                Route.AUDIO -> streamAudio(exchange)
                Route.SCREEN -> streamScreen(exchange)
                Route.REDIRECT -> {
                    exchange.responseHeaders.add("Location", "/$token/")
                    exchange.sendResponseHeaders(301, -1)
                }
                Route.FORBIDDEN -> exchange.sendResponseHeaders(403, -1)
                Route.NOT_FOUND -> exchange.sendResponseHeaders(404, -1)
            }
        } catch (_: IOException) {
            // The tab closed or reloaded. Nothing to report: that is how every stream here ends.
        } catch (_: InterruptedException) {
            // The switch went off: [stop] interrupts every handler.
        } catch (t: Throwable) {
            Log.error("share", "A browser request failed.", t)
        } finally {
            exchange.close()
        }
    }

    private fun sendPage(exchange: HttpExchange) {
        exchange.responseHeaders.add("Content-Type", "text/html; charset=utf-8")
        exchange.responseHeaders.add("Cache-Control", "no-store")
        exchange.sendResponseHeaders(200, page.size.toLong())
        exchange.responseBody.write(page)
    }

    /**
     * The sound, as one long response: messages of an 8-byte header — the rate, then the sample
     * count, both little-endian 32-bit — followed by that many little-endian 32-bit floats. The rate
     * travels with every message, so a stream re-opened at another rate needs no other signal.
     */
    private fun streamAudio(exchange: HttpExchange) {
        val me = audioViewer.incrementAndGet()
        exchange.responseHeaders.add("Content-Type", "application/octet-stream")
        exchange.responseHeaders.add("Cache-Control", "no-store")
        exchange.sendResponseHeaders(200, 0)
        val out = exchange.responseBody
        val samples = FloatArray(CHUNK)
        val bytes = ByteBuffer.allocate(HEADER + CHUNK * 4).order(ByteOrder.LITTLE_ENDIAN)
        // From now, not from whatever the ring still holds: the listener wants the guitar as it is.
        var position = tap.written
        var epoch = tap.epoch
        while (running && audioViewer.get() == me) {
            if (tap.epoch != epoch) {
                epoch = tap.epoch
                position = tap.written
            }
            position = tap.catchUp(position)
            val n = tap.read(position, samples, CHUNK)
            if (n == 0) {
                Thread.sleep(POLL_MILLIS)
                continue
            }
            position += n
            bytes.clear()
            bytes.putInt(tap.sampleRate)
            bytes.putInt(n)
            for (i in 0 until n) bytes.putFloat(samples[i])
            out.write(bytes.array(), 0, bytes.position())
            out.flush()
            if (n < CHUNK) Thread.sleep(POLL_MILLIS)
        }
    }

    /**
     * The picture, as MJPEG: `multipart/x-mixed-replace`, one JPEG a part, which a browser shows in
     * a plain `<img>`. A new frame is sent when the window changes; the last one again every
     * [RESEND_MILLIS] otherwise, so a quiet window still reads as a live connection.
     */
    private fun streamScreen(exchange: HttpExchange) {
        val me = screenViewer.incrementAndGet()
        exchange.responseHeaders.add("Content-Type", "multipart/x-mixed-replace; boundary=$BOUNDARY")
        exchange.responseHeaders.add("Cache-Control", "no-store")
        exchange.sendResponseHeaders(200, 0)
        val out = exchange.responseBody
        var last: Frame? = null
        while (running && screenViewer.get() == me) {
            val frame = frames.awaitFrame(last?.sequence ?: -1L, RESEND_MILLIS) ?: last
            if (frame == null) continue
            writePart(out, frame.jpeg)
            last = frame
        }
    }

    private fun writePart(out: OutputStream, jpeg: ByteArray) {
        val head = "--$BOUNDARY\r\nContent-Type: image/jpeg\r\nContent-Length: ${jpeg.size}\r\n\r\n"
        out.write(head.toByteArray(StandardCharsets.US_ASCII))
        out.write(jpeg)
        out.write(CRLF)
        out.flush()
    }

    /** Ends every stream and releases the port. Any thread. */
    fun stop() {
        running = false
        server.stop(0)
        pool.shutdownNow()
    }

    /** What a request is, decided from its parts alone, so it can be tested without a socket. */
    enum class Route { PAGE, AUDIO, SCREEN, REDIRECT, FORBIDDEN, NOT_FOUND }

    companion object {
        /** Where it binds. The loopback address: this computer only, never the network. */
        private val bindAddress: InetAddress get() = InetAddress.getLoopbackAddress()

        const val HOST = "127.0.0.1"

        /** The first port tried on a first run; afterwards, whichever worked last. */
        const val DEFAULT_PORT = 47321

        /** Ports tried after the saved one before the system is asked for any free one. */
        private const val PORT_TRIES = 20

        private const val HEADER = 8

        /** Samples a message carries at most: about 23 ms at 44.1 kHz. */
        private const val CHUNK = 1024
        private const val POLL_MILLIS = 10L
        private const val RESEND_MILLIS = 1000L
        private const val BOUNDARY = "omegaframe"
        private val CRLF = "\r\n".toByteArray(StandardCharsets.US_ASCII)

        fun route(method: String, path: String, host: String?, token: String, port: Int): Route {
            // A name other than the loopback's own is a page that pointed one of its names at this
            // computer to reach the server from a browser. The token would stop it; this is cheaper.
            if (host != "$HOST:$port" && host != "localhost:$port") return Route.FORBIDDEN
            if (method != "GET") return Route.FORBIDDEN
            return when (path) {
                "/$token" -> Route.REDIRECT
                "/$token/" -> Route.PAGE
                "/$token/audio" -> Route.AUDIO
                "/$token/screen" -> Route.SCREEN
                else -> Route.NOT_FOUND
            }
        }

        /**
         * Starts the server on [preferredPort], or the next free one after it, or any free one. The
         * page is the bundled `broadcast/page.html` with [background] — `#rrggbb` — written into it,
         * so the tab matches the window behind the picture.
         */
        fun start(
            tap: BroadcastTap,
            frames: FrameSource,
            preferredPort: Int,
            token: String,
            background: String,
        ): BroadcastServer {
            val page = pageText(background).toByteArray(StandardCharsets.UTF_8)
            val server = bind(preferredPort)
            val counter = AtomicInteger()
            // A thread a viewer: each stream is one long response. Daemon, so a server somebody forgot
            // to stop never holds the process open.
            val pool = Executors.newCachedThreadPool { work ->
                Thread(work, "omega-share-${counter.incrementAndGet()}").apply { isDaemon = true }
            }
            server.executor = pool
            val started = BroadcastServer(server, pool, tap, frames, page, server.address.port, token)
            server.createContext("/") { started.handle(it) }
            server.start()
            Log.info("share", "Sharing to browser on 127.0.0.1:${started.port}.")
            return started
        }

        private fun bind(preferred: Int): HttpServer {
            val first = preferred.coerceIn(1024, 65535 - PORT_TRIES)
            for (port in first until first + PORT_TRIES) {
                try {
                    return HttpServer.create(InetSocketAddress(bindAddress, port), 0)
                } catch (_: BindException) {
                    // Taken by something else; the next one.
                }
            }
            return HttpServer.create(InetSocketAddress(bindAddress, 0), 0)
        }

        private fun pageText(background: String): String {
            val stream = BroadcastServer::class.java.getResourceAsStream("/broadcast/page.html")
                ?: error("broadcast/page.html is missing from the jar")
            val text = stream.use { String(it.readBytes(), StandardCharsets.UTF_8) }
            return text.replace("__BACKGROUND__", background)
        }
    }
}

/** One encoded picture of the window, numbered so a reader can wait for the next. */
class Frame(val sequence: Long, val jpeg: ByteArray)

/** Where the server gets its pictures: the window mirror, on the UI side. */
fun interface FrameSource {
    /**
     * The newest frame if it is newer than [after], waiting up to [timeoutMillis] for one; null if
     * none came. Never called on the event thread.
     */
    fun awaitFrame(after: Long, timeoutMillis: Long): Frame?
}
