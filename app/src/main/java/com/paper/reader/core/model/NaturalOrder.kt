package com.paper.reader.core.model

import java.math.BigInteger
import java.text.Collator
import java.util.Locale

/**
 * Locale-aware natural string comparator (e.g. "Ch 1", "Ch 2", "Ch 10")
 * and canonical server item ordering matching 03-server-integration.md §3.
 */
object NaturalOrder {
    private val collator: Collator
        get() = Collator.getInstance(Locale.getDefault()).apply {
            strength = Collator.SECONDARY
        }

    val stringComparator: Comparator<String> = Comparator { a, b -> compareStrings(a, b) }

    fun compareStrings(a: String, b: String): Int {
        if (a == b) return 0
        var i = 0
        var j = 0
        val n = a.length
        val m = b.length
        val col = collator

        while (i < n && j < m) {
            val aDigit = a[i].isDigit()
            val bDigit = b[j].isDigit()

            if (aDigit && bDigit) {
                val aStart = i
                while (i < n && a[i].isDigit()) i++
                val bStart = j
                while (j < m && b[j].isDigit()) j++

                val numA = BigInteger(a.substring(aStart, i))
                val numB = BigInteger(b.substring(bStart, j))
                val cmp = numA.compareTo(numB)
                if (cmp != 0) return cmp
                // If numeric values match (e.g. "01" vs "1"), shorter length first for stability
                val lenCmp = (i - aStart).compareTo(j - bStart)
                if (lenCmp != 0) return lenCmp
            } else if (aDigit != bDigit) {
                return col.compare(a.substring(i, i + 1), b.substring(j, j + 1))
            } else {
                val aStart = i
                while (i < n && !a[i].isDigit()) i++
                val bStart = j
                while (j < m && !b[j].isDigit()) j++

                val cmp = col.compare(a.substring(aStart, i), b.substring(bStart, j))
                if (cmp != 0) return cmp
            }
        }
        return (n - i).compareTo(m - j)
    }

    /**
     * Sort server items by:
     * 1. `volume`, with null BEFORE any number.
     * 2. `number`, with null AFTER numbered entries.
     * 3. Locale-aware natural `rel_path` order.
     */
    val serverItemComparator: Comparator<ServerItemModel> = Comparator { a, b ->
        val volCmp = compareNullableDouble(a.volume, b.volume, nullsFirst = true)
        if (volCmp != 0) return@Comparator volCmp

        val numCmp = compareNullableDouble(a.number, b.number, nullsFirst = false)
        if (numCmp != 0) return@Comparator numCmp

        compareStrings(a.relPath, b.relPath)
    }

    private fun compareNullableDouble(a: Double?, b: Double?, nullsFirst: Boolean): Int {
        if (a == null && b == null) return 0
        if (a == null) return if (nullsFirst) -1 else 1
        if (b == null) return if (nullsFirst) 1 else -1
        return a.compareTo(b)
    }
}
