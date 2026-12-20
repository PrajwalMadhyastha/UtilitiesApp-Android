package com.prajwal.utilities.tools.wealthtracker.data.history

import java.io.File

/**
 * Price histories cached as small text files (`epochMillis,close` per line) in the app's cache folder.
 * They can always be fetched again, so losing them (a cleared cache) only costs a refetch.
 */
class PriceHistoryCache(private val dir: File, private val maxAgeMs: Long = 20L * 60 * 60 * 1000) {

    private fun fileFor(key: String) = File(dir, key.replace(Regex("[^A-Za-z0-9._-]"), "_") + ".csv")

    /** The cached series if it is younger than [maxAgeMs] (or any age when [allowStale]), else null. */
    fun read(key: String, nowMillis: Long = System.currentTimeMillis(), allowStale: Boolean = false): PriceSeries? {
        val file = fileFor(key)
        if (!file.exists()) return null
        if (!allowStale && nowMillis - file.lastModified() > maxAgeMs) return null
        return runCatching {
            PriceSeries.of(
                file.readLines().mapNotNull { line ->
                    val parts = line.split(',')
                    if (parts.size != 2) return@mapNotNull null
                    val t = parts[0].toLongOrNull() ?: return@mapNotNull null
                    val c = parts[1].toDoubleOrNull() ?: return@mapNotNull null
                    t to c
                }
            )
        }.getOrNull()?.takeUnless { it.isEmpty }
    }

    fun write(key: String, series: PriceSeries) {
        runCatching {
            dir.mkdirs()
            val tmp = File(dir, fileFor(key).name + ".tmp")
            tmp.bufferedWriter().use { w ->
                for (i in series.dates.indices) {
                    w.append(series.dates[i].toString()).append(',').append(series.closes[i].toString()).append('\n')
                }
            }
            tmp.renameTo(fileFor(key))
        }
    }
}
