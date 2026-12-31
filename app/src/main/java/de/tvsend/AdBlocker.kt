package de.tvsend

import java.io.BufferedReader

class AdBlocker(private val hosts: Set<String>) {
    fun blocks(host: String): Boolean {
        var h = host.lowercase().trimEnd('.')
        while (h.contains('.')) {
            if (h in hosts) return true
            h = h.substringAfter('.')
        }
        return false
    }

    companion object {
        fun load(reader: BufferedReader) = AdBlocker(
            reader.useLines { lines -> lines.filter { it.isNotEmpty() && it[0] != '#' }.toHashSet() },
        )
    }
}
