// SPDX-License-Identifier: GPL-3.0-or-later
package org.roma.desktop.nostr

import com.bitchat.android.geohash.Geohash
import java.io.InputStream
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Desktop port of Bitchat's RelayDirectory: the relays nearest to a geohash's center, from the same
 * pinned georelays list the phones ship (nostr_relays.csv, copied by prepare.py), so a location channel
 * reaches the same relays as Android and iOS. The phones also refresh the list daily from GitHub; desktop
 * uses the pinned copy until a release updates it.
 */
class RelayDirectory(private val relays: List<Relay>) {
    data class Relay(val url: String, val latitude: Double, val longitude: Double)

    val size: Int get() = relays.size

    fun closest(geohash: String, count: Int = 5): List<String> {
        if (relays.isEmpty()) return emptyList()
        val (lat, lon) = runCatching { Geohash.decodeToCenter(geohash) }.getOrNull() ?: return emptyList()
        return relays.sortedBy { distanceMeters(lat, lon, it.latitude, it.longitude) }.take(count.coerceAtLeast(0)).map { it.url }
    }

    companion object {
        /** Defaults the phones connect to for DMs, besides each channel's nearest relays. */
        val DEFAULT_RELAYS = listOf("wss://relay.damus.io", "wss://relay.primal.net", "wss://offchain.pub", "wss://nostr21.com")

        fun bundled(): RelayDirectory =
            RelayDirectory::class.java.getResourceAsStream("/nostr_relays.csv")?.use(::parse) ?: RelayDirectory(emptyList())

        /** Same rules as upstream parseCsv: header skipped, bad lines ignored, bare hosts become wss://. */
        fun parse(input: InputStream): RelayDirectory = RelayDirectory(input.bufferedReader().lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("Relay URL", ignoreCase = true) }
            .mapNotNull { line ->
                val parts = line.split(",").map { it.trim() }
                if (parts.size < 3 || parts[0].isEmpty()) return@mapNotNull null
                val lat = parts[1].toDoubleOrNull() ?: return@mapNotNull null
                val lon = parts[2].toDoubleOrNull() ?: return@mapNotNull null
                Relay(if ("://" in parts[0]) parts[0] else "wss://${parts[0]}", lat, lon)
            }.toList())

        private fun distanceMeters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
            val dLat = Math.toRadians(lat2 - lat1)
            val dLon = Math.toRadians(lon2 - lon1)
            val a = sin(dLat / 2).pow(2.0) + cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) * sin(dLon / 2).pow(2.0)
            return 6_371_000.0 * 2 * atan2(sqrt(a), sqrt(1 - a))
        }
    }
}
