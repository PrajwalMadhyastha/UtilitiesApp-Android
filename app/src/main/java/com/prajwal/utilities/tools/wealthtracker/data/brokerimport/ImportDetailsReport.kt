package com.prajwal.utilities.tools.wealthtracker.data.brokerimport

import com.prajwal.utilities.tools.wealthtracker.data.brokerimport.TradebookImportPlanner.fillKey
import java.math.BigDecimal
import java.math.RoundingMode
import java.text.SimpleDateFormat
import java.util.Locale
import kotlin.math.abs

/** A picked tradebook file: its display name and everything the parser read from it. */
data class TradebookFile(val name: String, val parsed: TradebookParseResult)

enum class LineOutcome(val label: String) {
    NEW_TRADE("imported as new"),
    ALREADY_IN_APP("already in app"),
    MERGED("merged (same fill in another file)"),
    REPEATED_COPY("left out (repeated block)"),
    SKIPPED("skipped"),
    NOT_IMPORTED("not imported")
}

/** What the import does with one line of one picked file. */
data class LineDetail(
    val fileName: String,
    val lineNumber: Int,
    val raw: Map<String, String>,
    val tradeDayMillis: Long?,
    val holdingName: String?,
    val outcome: LineOutcome,
    val detail: String
)

/**
 * Explains, line by line, what a [TradebookImportPlan] does with the picked files, so the owner
 * can see why a trade didn't land without sharing the files. Pure: the ViewModel writes [toCsv]
 * wherever the owner saves it.
 */
object ImportDetailsReport {

    /** Shown when a line can't be traced; tests assert it never happens. */
    const val NOT_TRACED = "not found in plan (please report)"

    private const val UNITS_TOLERANCE = 1e-6

    val CSV_HEADER = listOf(
        "file", "line", "symbol", "isin", "trade_type", "quantity", "price",
        "order_execution_time", "trade_date", "parsed_trade_day", "holding", "outcome", "detail"
    )

    fun lineDetails(files: List<TradebookFile>, plan: TradebookImportPlan): List<LineDetail> {
        // Same cleaning as the planner: copied runs inside a file are left out before merging.
        val (rowFiles, repeated) = TradebookImportPlanner.withoutRepeatedBlocks(files.map { it.parsed.rows })

        // Same rule as TradebookImportPlanner.mergeFiles: for each fill, the first file with the
        // most copies supplies them; the same fill's rows in other files are merged into those.
        val countsByKey = linkedMapOf<TradebookImportPlanner.FillKey, IntArray>()
        rowFiles.forEachIndexed { fi, rows ->
            for (row in rows) countsByKey.getOrPut(row.fillKey()) { IntArray(files.size) }[fi]++
        }
        val sourceFile = countsByKey.mapValues { (_, counts) -> counts.indexOfFirst { it == counts.max() } }
        val rowsByKeyInFile = rowFiles.map { rows -> rows.groupBy { it.fillKey() } }

        val merged = TradebookImportPlanner.mergeFiles(rowFiles)
        val fillsPerTrade = merged.groupingBy { Triple(it.isin, it.tradeDateMillis, it.tradeType) }.eachCount()
        val tradesByIsin = TradebookImportPlanner.aggregate(merged)

        val planByIsin = plan.holdings.flatMap { p -> p.isins.map { it to p } }.toMap()
        val unmatchedByIsin = plan.unmatched.associateBy { it.isin }

        val out = mutableListOf<LineDetail>()
        files.forEachIndexed { fi, file ->
            val seenInFile = hashMapOf<TradebookImportPlanner.FillKey, Int>()
            val fileRows = file.parsed.rows
            val fileBlocks = repeated.filter { it.fileIndex == fi }
            var rowIndex = -1
            for (line in file.parsed.lines) {
                val row = line.row
                fun detail(holding: String?, outcome: LineOutcome, text: String) = LineDetail(
                    fileName = file.name,
                    lineNumber = line.lineNumber,
                    raw = line.raw,
                    tradeDayMillis = row?.tradeDateMillis,
                    holdingName = holding,
                    outcome = outcome,
                    detail = text
                )
                if (row == null) {
                    out += detail(null, LineOutcome.SKIPPED, line.skipReason.orEmpty())
                    continue
                }
                rowIndex++

                fileBlocks.firstOrNull { rowIndex in it.fromIndex until it.fromIndex + it.rowCount }?.let { b ->
                    val source = fileRows[b.sourceFromIndex + (rowIndex - b.fromIndex)]
                    out += detail(
                        null, LineOutcome.REPEATED_COPY,
                        "repeats line ${source.lineNumber} (lines ${b.fromLine}–${b.toLine} repeat lines " +
                            "${b.sourceFromLine}–${b.sourceToLine})"
                    )
                    continue
                }

                val key = row.fillKey()
                val occurrence = seenInFile.getOrDefault(key, 0)
                seenInFile[key] = occurrence + 1
                val source = sourceFile.getValue(key)
                if (source != fi) {
                    val sourceRows = rowsByKeyInFile[source].getValue(key)
                    val ref = sourceRows[minOf(occurrence, sourceRows.lastIndex)]
                    out += detail(null, LineOutcome.MERGED, "same fill as ${files[source].name} line ${ref.lineNumber}")
                    continue
                }

                unmatchedByIsin[row.isin]?.let { u ->
                    val why = if (u.matchingHoldings == 0) "no matching holding" else "matches ${u.matchingHoldings} holdings"
                    out += detail(null, LineOutcome.NOT_IMPORTED, why)
                    continue
                }

                val holdingPlan = planByIsin[row.isin]
                val trade = tradesByIsin[row.isin]?.firstOrNull {
                    it.type == row.tradeType && TradebookImportPlanner.istDay(it.dateMillis) ==
                        TradebookImportPlanner.istDay(row.tradeDateMillis)
                }
                if (holdingPlan == null || trade == null) {
                    out += detail(holdingPlan?.displayName(), LineOutcome.NOT_IMPORTED, NOT_TRACED)
                    continue
                }

                val fills = fillsPerTrade[Triple(row.isin, row.tradeDateMillis, row.tradeType)] ?: 1
                val combined = if (fills > 1) {
                    "combined with ${fills - 1} other fill(s) into one ${trade.type} of ${units(trade.units)} units; "
                } else ""
                fun Map<String, List<PlannedTrade>>.has() = get(row.isin).orEmpty().any {
                    it.dateMillis == trade.dateMillis && it.type == trade.type && abs(it.units - trade.units) < UNITS_TOLERANCE
                }
                out += when {
                    holdingPlan.newTradesByIsin.has() -> detail(
                        holdingPlan.displayName(), LineOutcome.NEW_TRADE,
                        "${combined}written only if the holding is ticked"
                    )
                    holdingPlan.matchedTradesByIsin.has() -> detail(
                        holdingPlan.displayName(), LineOutcome.ALREADY_IN_APP,
                        "${combined}the app already has this day's ${trade.type} of ${units(trade.units)} units"
                    )
                    else -> detail(holdingPlan.displayName(), LineOutcome.NOT_IMPORTED, NOT_TRACED)
                }
            }
        }
        return out
    }

    fun toCsv(details: List<LineDetail>): String {
        val dayFmt = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply { timeZone = ZerodhaTradebookParser.IST }
        val sb = StringBuilder()
        sb.append(CSV_HEADER.joinToString(",")).append('\n')
        for (d in details) {
            val cells = listOf(d.fileName, d.lineNumber.toString()) +
                ZerodhaTradebookParser.RAW_COLUMNS.map { d.raw[it].orEmpty() } +
                listOf(
                    d.tradeDayMillis?.let { dayFmt.format(it) }.orEmpty(),
                    d.holdingName.orEmpty(),
                    d.outcome.label,
                    d.detail
                )
            sb.append(cells.joinToString(",") { csvCell(it) }).append('\n')
        }
        return sb.toString()
    }

    internal fun csvCell(value: String): String =
        if (value.any { it == ',' || it == '"' || it == '\n' || it == '\r' } || value != value.trim()) {
            "\"" + value.replace("\"", "\"\"") + "\""
        } else value

    private fun HoldingImportPlan.displayName() = holding.name.ifBlank { symbol }

    private fun units(value: Double): String =
        BigDecimal(value).setScale(6, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString()
}
