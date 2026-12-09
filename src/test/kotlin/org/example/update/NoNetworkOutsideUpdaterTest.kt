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
package org.example.update

import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.readText
import kotlin.streams.asSequence
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The promise on the About dialog, checked mechanically: nothing outside two packages opens a
 * socket — `org.example.update`, which reaches GitHub on the two update presses, and, since 2.4.0,
 * `org.example.broadcast`, which listens on the loopback address only while Share to browser is on.
 * Crude — it greps source for the names of the JDK's network types — and that is the point. Nobody
 * adds a quiet fetch without this turning red and a reviewer asking why.
 *
 * `java.net.URI` is allowed everywhere: parsing an address opens nothing, and the About dialog's
 * link hands one to the desktop's browser.
 */
class NoNetworkOutsideUpdaterTest {

    private val forbidden = listOf(
        "java.net.http",
        "HttpURLConnection",
        "HttpsURLConnection",
        "URLConnection",
        "openConnection",
        "openStream(",
        "java.net.Socket",
        "ServerSocket",
        "SocketChannel",
        "DatagramSocket",
        "com.sun.net.httpserver",
        "HttpServer",
        "InetSocketAddress",
    )

    private val allowed = listOf("/org/example/update/", "/org/example/broadcast/")

    @Test
    fun `only the update and share packages name a network type`() {
        val root = Path.of("src/main/kotlin")
        assertTrue(Files.isDirectory(root), "run from the project directory: $root")
        val offenders = Files.walk(root).use { paths ->
            paths.asSequence()
                .filter { it.toString().endsWith(".kt") }
                .filter { file -> allowed.none { file.toString().replace('\\', '/').contains(it) } }
                .flatMap { file ->
                    val text = file.readText()
                    forbidden.filter { text.contains(it) }.map { "$file mentions $it" }
                }
                .toList()
        }
        assertEquals(emptyList(), offenders)
    }

    @Test
    fun `inside the package, only GitHubSource opens one`() {
        assertEquals(emptyList(), openersIn("src/main/kotlin/org/example/update", "GitHubSource.kt"))
    }

    @Test
    fun `inside the share package, only BroadcastServer opens one`() {
        assertEquals(emptyList(), openersIn("src/main/kotlin/org/example/broadcast", "BroadcastServer.kt"))
    }

    /**
     * The share's server listens on this computer and nowhere else. Every address it binds is built
     * from `bindAddress`, and `bindAddress` is the loopback; nothing names a wildcard or a network
     * interface. Read from the source, because the test must not open a socket either.
     */
    @Test
    fun `the share server binds the loopback address only`() {
        val text = Path.of("src/main/kotlin/org/example/broadcast/BroadcastServer.kt").readText()
        assertTrue(
            text.contains("private val bindAddress: InetAddress get() = InetAddress.getLoopbackAddress()"),
            "bindAddress must be the loopback address",
        )
        val binds = Regex("""InetSocketAddress\(([^,)]*)""").findAll(text).map { it.groupValues[1].trim() }.toList()
        assertTrue(binds.isNotEmpty(), "the server binds somewhere")
        assertEquals(listOf("bindAddress"), binds.distinct(), "every bind goes through bindAddress")
        for (wider in listOf("0.0.0.0", "getLocalHost", "anyLocalAddress", "getByName", "NetworkInterface")) {
            assertTrue(!text.contains(wider), "BroadcastServer mentions $wider")
        }
    }

    private fun openersIn(folder: String, opener: String): List<String> =
        Files.list(Path.of(folder)).use { paths ->
            paths.asSequence()
                .filter { it.fileName.toString() != opener && it.toString().endsWith(".kt") }
                .filter { file -> val text = file.readText(); forbidden.any { text.contains(it) } }
                .map { it.toString() }
                .toList()
        }
}
