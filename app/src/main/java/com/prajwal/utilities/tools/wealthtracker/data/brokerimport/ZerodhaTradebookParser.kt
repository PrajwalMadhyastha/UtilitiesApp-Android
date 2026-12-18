package com.prajwal.utilities.tools.wealthtracker.data.brokerimport

import java.text.ParseException
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

/** One fill from a Zerodha Console tradebook CSV. [tradeDateMillis] is IST midnight of the trade day. */
data class TradebookRow(
    val symbol: String,
    val isin: String,
    val tradeDateMillis: Long,
    val exchange: String?,
    val segment: String?,
    val tradeType: String, // TransactionType.BUY / SELL
    val quantity: Double,
    val price: Double,
    val executionTime: String?,
    /** 1-based line in the file, header included. */
    val lineNumber: Int = 0
)

/**
 * One non-blank data line of a tradebook file: either read into [row], or skipped with
 * [skipReason], which names the field(s) that failed but never their values.
 * [raw] holds the trimmed text of [ZerodhaTradebookParser.RAW_COLUMNS] ("" when missing).
 */
data class TradebookLine(
    val lineNumber: Int,
    val raw: Map<String, String>,
    val row: TradebookRow?,
    val skipReason: String?
)

data class TradebookParseResult(
    val rows: List<TradebookRow>,
    val lines: List<TradebookLine>
) {
    val skippedLines: List<TradebookLine> get() = lines.filter { it.row == null }
}

class TradebookFormatException(message: String) : Exception(message)

/**
 * Parses a tradebook CSV exported from Zerodha Console (Reports → Tradebook, Equity or MF segment).
 *
 * Header (as exported): symbol,isin,trade_date,exchange,segment,series,trade_type,auction,
 * quantity,price,trade_id,order_id,order_execution_time
 *
 * Columns are located by name. trade_id / order_id are ignored on purpose: they may be repeated
 * or scrubbed. The trade day is taken from order_execution_time (ISO) because trade_date uses a
 * two-digit year (dd/MM/yy) that is easy to misread.
 */
object ZerodhaTradebookParser {

    val IST: TimeZone = TimeZone.getTimeZone("Asia/Kolkata")

    /** The columns kept as text on every [TradebookLine], for the import details export. */
    val RAW_COLUMNS = listOf(
        "symbol", "isin", "trade_type", "quantity", "price", "order_execution_time", "trade_date"
    )

    private val REQUIRED = listOf("symbol", "isin", "trade_type", "quantity", "price")

    // Tried in order for trade_date when order_execution_time is missing.
    private val TRADE_DATE_PATTERNS = listOf("dd/MM/yy", "dd/MM/yyyy", "yyyy-MM-dd", "dd-MM-yyyy")

    fun parse(csv: String): TradebookParseResult {
        val lines = csv.removePrefix("﻿").lines()
        val headerIndex = lines.indexOfFirst { it.isNotBlank() }
        if (headerIndex < 0) throw TradebookFormatException("The file is empty")

        val header = splitCsvLine(lines[headerIndex]).map { it.trim().lowercase(Locale.ROOT) }
        val col = header.withIndex().associate { (i, name) -> name to i }

        val missing = REQUIRED.filter { it !in col } +
            if ("order_execution_time" !in col && "trade_date" !in col) listOf("trade_date") else emptyList()
        if (missing.isNotEmpty()) {
            throw TradebookFormatException("Not a Zerodha tradebook CSV (missing: ${missing.joinToString()})")
        }

        val rows = mutableListOf<TradebookRow>()
        val parsedLines = mutableListOf<TradebookLine>()

        for ((index, line) in lines.withIndex()) {
            if (index <= headerIndex) continue
            val lineNumber = index + 1
            val fields = splitCsvLine(line)
            // Console pads exports with rows of bare commas — ignore those silently.
            if (fields.all { it.isBlank() }) continue

            fun field(name: String): String? =
                col[name]?.let { fields.getOrNull(it) }?.trim()?.takeIf { it.isNotEmpty() }

            val symbol = field("symbol")
            val isin = field("isin")?.uppercase(Locale.ROOT)
            val type = when (field("trade_type")?.lowercase(Locale.ROOT)) {
                "buy" -> "BUY"
                "sell" -> "SELL"
                else -> null
            }
            val qty = field("quantity")?.replace(",", "")?.toDoubleOrNull()
            val price = field("price")?.replace(",", "")?.toDoubleOrNull()
            val executionTime = field("order_execution_time")
            val dateMillis = parseExecutionDate(executionTime) ?: parseTradeDate(field("trade_date"))

            val raw = RAW_COLUMNS.associateWith { field(it).orEmpty() }

            // Name every field that failed, never its value: the owner can pass the reason on.
            val problems = buildList {
                if (symbol == null) add("symbol missing")
                if (isin == null) add("ISIN missing")
                if (type == null) add("trade type not buy/sell")
                if (qty == null || qty <= 0.0) add("quantity not a positive number")
                if (price == null) add("price not a number") else if (price < 0.0) add("price negative")
                if (dateMillis == null) add("date not readable (execution time and trade date)")
            }
            if (symbol == null || isin == null || type == null || qty == null || price == null ||
                dateMillis == null || problems.isNotEmpty()
            ) {
                parsedLines += TradebookLine(lineNumber, raw, null, problems.joinToString("; "))
                continue
            }

            val row = TradebookRow(
                symbol = symbol,
                isin = isin,
                tradeDateMillis = dateMillis,
                exchange = field("exchange"),
                segment = field("segment"),
                tradeType = type,
                quantity = qty,
                price = price,
                executionTime = executionTime,
                lineNumber = lineNumber
            )
            rows += row
            parsedLines += TradebookLine(lineNumber, raw, row, null)
        }
        return TradebookParseResult(rows, parsedLines)
    }

    /** "2025-04-02T09:30:06" → IST midnight of 2025-04-02. */
    private fun parseExecutionDate(value: String?): Long? {
        if (value == null || value.length < 10) return null
        return parseStrict(value.substring(0, 10), "yyyy-MM-dd")
    }

    private fun parseTradeDate(value: String?): Long? {
        if (value == null) return null
        for (pattern in TRADE_DATE_PATTERNS) {
            // Length must match exactly, otherwise "dd/MM/yyyy" would read "02/04/25" as the year 25 AD.
            if (value.length != pattern.length) continue
            parseStrict(value, pattern)?.let { return it }
        }
        return null
    }

    private fun parseStrict(value: String, pattern: String): Long? = try {
        SimpleDateFormat(pattern, Locale.US).apply {
            timeZone = IST
            isLenient = false
        }.parse(value)?.time
    } catch (_: ParseException) {
        null
    }

    /** Splits one CSV line, honouring double-quoted fields with "" escapes. */
    internal fun splitCsvLine(line: String): List<String> {
        val out = mutableListOf<String>()
        val sb = StringBuilder()
        var inQuotes = false
        var i = 0
        while (i < line.length) {
            val c = line[i]
            when {
                inQuotes && c == '"' && i + 1 < line.length && line[i + 1] == '"' -> {
                    sb.append('"'); i++
                }
                c == '"' -> inQuotes = !inQuotes
                c == ',' && !inQuotes -> {
                    out += sb.toString(); sb.clear()
                }
                c == '\r' && !inQuotes -> Unit
                else -> sb.append(c)
            }
            i++
        }
        out += sb.toString()
        return out
    }
}
