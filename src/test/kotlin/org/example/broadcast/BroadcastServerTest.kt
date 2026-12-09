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

import org.example.broadcast.BroadcastServer.Route
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * What the share's server answers, decided without opening a socket: the tests here open none, as
 * none of the suite does. Where it binds is held by `NoNetworkOutsideUpdaterTest`.
 */
class BroadcastServerTest {

    private val token = "0123456789abcdef0123456789abcdef"
    private val port = 47321
    private val host = "127.0.0.1:$port"

    private fun route(path: String, method: String = "GET", host: String? = this.host) =
        BroadcastServer.route(method, path, host, token, port)

    @Test
    fun `the three paths behind the token are the page, the sound and the picture`() {
        assertEquals(Route.PAGE, route("/$token/"))
        assertEquals(Route.AUDIO, route("/$token/audio"))
        assertEquals(Route.SCREEN, route("/$token/screen"))
        assertEquals(Route.REDIRECT, route("/$token"))
    }

    @Test
    fun `without the token there is nothing`() {
        assertEquals(Route.NOT_FOUND, route("/"))
        assertEquals(Route.NOT_FOUND, route("/audio"))
        assertEquals(Route.NOT_FOUND, route("/screen"))
        assertEquals(Route.NOT_FOUND, route("/0123456789abcdef0123456789abcdee/audio"))
        assertEquals(Route.NOT_FOUND, route("/$token/../audio"))
    }

    @Test
    fun `the page can only read - nothing is accepted`() {
        for (method in listOf("POST", "PUT", "DELETE", "PATCH", "OPTIONS")) {
            assertEquals(Route.FORBIDDEN, route("/$token/", method), method)
            assertEquals(Route.FORBIDDEN, route("/$token/audio", method), method)
        }
    }

    @Test
    fun `a request naming another host is refused, even with the token`() {
        // A web page that points one of its own names at 127.0.0.1 arrives with that name here.
        assertEquals(Route.FORBIDDEN, route("/$token/", host = "evil.example:$port"))
        assertEquals(Route.FORBIDDEN, route("/$token/audio", host = "127.0.0.1:80"))
        assertEquals(Route.FORBIDDEN, route("/$token/audio", host = null))
        assertEquals(Route.PAGE, route("/$token/", host = "localhost:$port"))
    }

    @Test
    fun `the bundled page is there and takes the window's background`() {
        val page = assertNotNull(
            BroadcastServer::class.java.getResourceAsStream("/broadcast/page.html"),
            "broadcast/page.html is in the resources",
        ).use { String(it.readBytes(), Charsets.UTF_8) }
        assertTrue(page.contains("__BACKGROUND__"), "the page has the placeholder the server fills")
        // Relative addresses, so the token in the page's own path is the one every request carries.
        assertTrue(page.contains("fetch('audio'"), "the sound is fetched relative to the page")
        assertTrue(page.contains("src=\"screen\""), "the picture is loaded relative to the page")
        assertTrue(page.contains("Mute tab"), "the page tells the player to mute the tab")
    }
}
