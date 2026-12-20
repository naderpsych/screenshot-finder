package com.nader.screenfinder.scan

object Tiles {
    fun ranges(height: Int, step: Int = 2400, overlap: Int = 180): List<IntRange> {
        require(height > 0 && overlap in 0 until step)
        val result = mutableListOf<IntRange>()
        var start = 0
        while (start < height) {
            val end = minOf(start + step, height)
            result.add(start until end)
            if (end == height) break
            start = end - overlap
        }
        return result
    }

    fun merge(parts: List<String>): String {
        val lines = mutableListOf<String>()
        for (part in parts) {
            val next = part.lines().map { it.trim() }.filter { it.isNotBlank() }
            val same = (minOf(12, lines.size, next.size) downTo 1)
                .firstOrNull { lines.takeLast(it) == next.take(it) } ?: 0
            lines.addAll(next.drop(same))
        }
        return lines.joinToString("\n")
    }
}
