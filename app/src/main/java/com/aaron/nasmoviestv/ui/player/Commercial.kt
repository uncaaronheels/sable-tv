package com.aaron.nasmoviestv.ui.player

internal data class Commercial(val from: Long, val until: Long)

internal fun commercialRanges(lines: Sequence<String>): List<Commercial> =
    lines.take(2048).mapNotNull { line ->
        val p = line.trim().split(Regex("\\s+"))
        if (p.size < 3 || p[2] !in listOf("0", "3")) return@mapNotNull null
        val start = p[0].toDoubleOrNull() ?: return@mapNotNull null
        val end = p[1].toDoubleOrNull() ?: return@mapNotNull null
        if (start !in 0.0..86400.0 || end - start !in 0.5..1200.0) return@mapNotNull null
        Commercial((start * 1000).toLong(), (end * 1000).toLong())
    }.sortedBy { it.from }.toList()
