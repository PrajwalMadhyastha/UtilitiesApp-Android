package com.prajwal.utilities.tools.wealthtracker.components.reports

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.prajwal.utilities.tools.wealthtracker.data.MilestoneCalculator
import com.prajwal.utilities.tools.wealthtracker.data.history.GrowthHistoryState
import com.prajwal.utilities.tools.wealthtracker.data.history.HistoryCheck
import com.prajwal.utilities.tools.wealthtracker.data.history.PortfolioHistory
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.pow

private val ValueColor = Color(0xFF10B981)
private val InvestedColor = Color(0xFF6366F1)

/** Same colours as the Diversification donut. */
private val AssetClassColors = linkedMapOf(
    "Equity" to Color(0xFF6366F1),
    "Arbitrage" to Color(0xFF8B5CF6),
    "Gold" to Color(0xFFF59E0B),
    "Debt" to Color(0xFF10B981),
    "Silver" to Color(0xFF94A3B8),
    "REITs" to Color(0xFFEC4899),
    "Retirement" to Color(0xFF06B6D4)
)

private fun colorFor(assetClass: String) = AssetClassColors[assetClass] ?: Color(0xFF64748B)

private enum class GrowthRange(val label: String, val days: Int?) {
    M1("1M", 30), M6("6M", 182), Y1("1Y", 365), Y3("3Y", 3 * 365), Y5("5Y", 5 * 365), ALL("All", null)
}

/** Signed amount: lakhs/crores from ₹1L up, exact with commas below (both honour "hide values"). */
private fun signedInr(amount: Double): String {
    val a = abs(amount)
    val text = if (a < 1_00_000) MilestoneCalculator.formatInrExact(a) else MilestoneCalculator.formatInr(a)
    return (if (amount >= 0) "+" else "-") + text
}
private fun signedPct(pct: Double) = "${if (pct >= 0) "+" else ""}${"%.1f".format(pct)}%"

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GrowthChartSection(state: GrowthHistoryState) {
    Card(modifier = Modifier.fillMaxWidth(), elevation = CardDefaults.cardElevation(2.dp)) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            when (state) {
                GrowthHistoryState.Loading -> CenteredMessage(loading = true, text = "Loading price history…")
                is GrowthHistoryState.Ready -> {
                    val history = state.history
                    if (history.isEmpty) {
                        CenteredMessage(text = "Add transactions to see how your portfolio grew.")
                    } else {
                        ReadyContent(history, state.refreshing)
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ReadyContent(history: PortfolioHistory.Result, refreshing: Boolean) {
    var range by remember { mutableStateOf(GrowthRange.ALL) }
    var byClass by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf<Int?>(null) }

    val now = history.weekly.last().dateMillis
    val source = if ((range.days ?: Int.MAX_VALUE) <= PortfolioHistory.DAILY_WINDOW_DAYS) history.daily else history.weekly
    val points = remember(source, range) {
        val from = range.days?.let { now - it * PortfolioHistory.DAY_MS } ?: Long.MIN_VALUE
        source.filter { it.dateMillis >= from }
    }
    LaunchedEffect(points) { selected = null }

    // ── Range chips and view switch ─────────────────────────────────
    Row(
        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        GrowthRange.entries.forEach { r ->
            FilterChip(selected = range == r, onClick = { range = r }, label = { Text(r.label) })
        }
    }
    SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
        listOf("Total", "By asset class").forEachIndexed { index, label ->
            SegmentedButton(
                selected = byClass == (index == 1),
                onClick = { byClass = index == 1 },
                shape = SegmentedButtonDefaults.itemShape(index = index, count = 2)
            ) { Text(label, style = MaterialTheme.typography.labelMedium) }
        }
    }

    // ── Header: the touched point, or the range summary ─────────────
    val sel = selected?.let { points.getOrNull(it) }
    if (sel != null) {
        val dateFmt = SimpleDateFormat("d MMM yyyy", Locale.getDefault())
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(dateFmt.format(Date(sel.dateMillis)), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(MilestoneCalculator.formatInr(sel.value), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            val gainPct = if (sel.invested > 0) " (${signedPct(sel.gain / sel.invested * 100)})" else ""
            Text(
                "Invested ${MilestoneCalculator.formatInr(sel.invested)} · Gain ${signedInr(sel.gain)}$gainPct",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    } else {
        val last = points.lastOrNull() ?: history.weekly.last()
        val change = PortfolioHistory.rangeChange(points)
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text("Portfolio value", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(MilestoneCalculator.formatInr(last.value), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            if (change != null) {
                val marketColor = if (change.market >= 0) ValueColor else MaterialTheme.colorScheme.error
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        "${signedInr(change.invested)} invested ·",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        "${signedInr(change.market)} market" + (change.marketPct?.let { " (${signedPct(it)})" } ?: ""),
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.SemiBold,
                        color = marketColor
                    )
                }
            }
        }
    }

    // ── Chart ───────────────────────────────────────────────────────
    if (points.size < 2) {
        CenteredMessage(text = "Not enough history in this range yet.")
    } else {
        val classes = remember(points) {
            val present = points.flatMap { it.byAssetClass.keys }.toSet()
            AssetClassColors.keys.filter { it in present } + present.filter { it !in AssetClassColors.keys }.sorted()
        }
        GrowthChart(
            points = points,
            byClass = byClass,
            classes = classes,
            selected = selected,
            onSelect = { selected = it },
            shortDates = (range.days ?: Int.MAX_VALUE) <= PortfolioHistory.DAILY_WINDOW_DAYS,
            // Short ranges zoom to their own low/high so small moves are visible. The stacked view keeps ₹0,
            // since cutting off the bottom band would make it look smaller than it is.
            zoom = !byClass && (range.days ?: Int.MAX_VALUE) <= GrowthRange.M6.days!!,
            modifier = Modifier.fillMaxWidth().height(240.dp)
        )

        // Legend
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            if (byClass) {
                classes.forEach { LegendDot(colorFor(it), it) }
            } else {
                LegendDot(ValueColor, "Value")
            }
            LegendDash(InvestedColor, "Invested")
        }
    }

    // ── Coverage notes ──────────────────────────────────────────────
    val notes = buildList {
        if (refreshing) add("Updating prices…")
        if (history.missingPriceHistory.isNotEmpty()) {
            val names = history.missingPriceHistory
            add(
                "Valued at cost (no price history): " +
                    names.take(3).joinToString() + if (names.size > 3) " +${names.size - 3} more" else ""
            )
        }
        if (history.estimatedFromGold.isNotEmpty()) {
            val names = history.estimatedFromGold
            add(
                "Estimated from the gold price (no SGB price history), ending at today's price: " +
                    names.take(3).joinToString() + if (names.size > 3) " +${names.size - 3} more" else ""
            )
        }
        if (history.retirementFromSnapshots) add("PF/NPS past values come from your saved snapshots.")
        if (history.retirementAtCost) add("PF/NPS shown at cost before today (no snapshots).")
    }
    notes.forEach {
        Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }

    if (history.findings.isNotEmpty()) {
        GrowthCheckCard(history.findings)
    }
}

/** Lists holdings whose rebuilt history doesn't line up, so a wrong-looking chart can be traced to its cause. */
@Composable
private fun GrowthCheckCard(findings: List<HistoryCheck.Finding>) {
    val dateFmt = remember { SimpleDateFormat("d MMM yyyy", Locale.getDefault()) }
    fun price(v: Double) = MilestoneCalculator.formatInrExact(v, showDecimals = true)
    fun units(v: Double) = "%.3f".format(v).trimEnd('0').trimEnd('.')
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.6f))
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                "Growth check: ${findings.size} thing${if (findings.size == 1) "" else "s"} may make past values wrong",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onErrorContainer
            )
            findings.forEach { f ->
                val date = f.dateMillis?.let { dateFmt.format(Date(it)) }
                val text = when (f.kind) {
                    HistoryCheck.Kind.UNITS_MISMATCH ->
                        "${f.holdingName}: its trades add up to ${units(f.before)} units, but the holding shows ${units(f.after)}."
                    HistoryCheck.Kind.PRICE_JUMP ->
                        "${f.holdingName}: value jumps ×${"%.2f".format(f.ratio)} on $date (price " +
                            "${price(f.before)} → ${price(f.after)}) and its trades don't explain it. Usually a bonus or " +
                            "split is missing from its ledger or dated weeks away: add it as a ₹0 BUY on that date. " +
                            "If it's already there, the price source's split data is off."
                    HistoryCheck.Kind.LIVE_GAP ->
                        "${f.holdingName}: rebuilt value for yesterday is ${MilestoneCalculator.formatInr(f.before)}, " +
                            "but today's live value is ${MilestoneCalculator.formatInr(f.after)} (×${"%.2f".format(f.ratio)})."
                }
                Text("• $text", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onErrorContainer)
            }
        }
    }
}

@Composable
private fun GrowthChart(
    points: List<PortfolioHistory.Point>,
    byClass: Boolean,
    classes: List<String>,
    selected: Int?,
    onSelect: (Int?) -> Unit,
    shortDates: Boolean,
    zoom: Boolean,
    modifier: Modifier = Modifier
) {
    val textMeasurer = rememberTextMeasurer()
    val labelStyle = TextStyle(fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    val gridColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)
    val markerColor = MaterialTheme.colorScheme.onSurface
    val surface = MaterialTheme.colorScheme.surface
    val dateFmt = remember(shortDates) { SimpleDateFormat(if (shortDates) "d MMM" else "MMM yy", Locale.getDefault()) }

    val t0 = points.first().dateMillis
    val t1 = points.last().dateMillis
    val span = (t1 - t0).coerceAtLeast(1L).toFloat()

    // Stacked cumulative values per class (bottom → top), only needed for the class view.
    val stacks = remember(points, classes) {
        val cum = DoubleArray(points.size)
        classes.map { c ->
            DoubleArray(points.size) { k ->
                cum[k] += points[k].byAssetClass[c]?.value ?: 0.0
                cum[k]
            }
        }
    }
    val dataMax = points.maxOf { maxOf(it.value, it.invested) }
    val axis = if (zoom) niceRange(points.minOf { minOf(it.value, it.invested) }, dataMax)
    else niceScale(dataMax).let { (top, steps) -> AxisRange(0.0, top, steps) }
    val yMin = axis.min
    val yMax = axis.max
    val ticks = axis.steps
    val yLabels = (0..ticks).map { MilestoneCalculator.formatInr(yMin + (yMax - yMin) * it / ticks) }

    // Pointer → nearest point index
    // [left, width] of the plot area, written while drawing and read by the gesture handlers
    val plot = remember { floatArrayOf(0f, 1f) }
    fun indexAt(x: Float): Int {
        val t = t0 + ((x - plot[0]) / plot[1]).coerceIn(0f, 1f) * span
        var best = 0
        var bestDist = Float.MAX_VALUE
        points.forEachIndexed { i, p ->
            val d = abs(p.dateMillis - t)
            if (d < bestDist) { bestDist = d; best = i }
        }
        return best
    }

    Canvas(
        modifier = modifier
            .pointerInput(points) {
                detectTapGestures(onPress = { offset ->
                    onSelect(indexAt(offset.x))
                    tryAwaitRelease()
                    onSelect(null)
                })
            }
            .pointerInput(points) {
                detectHorizontalDragGestures(
                    onDragStart = { onSelect(indexAt(it.x)) },
                    onDragEnd = { onSelect(null) },
                    onDragCancel = { onSelect(null) },
                    onHorizontalDrag = { change, _ -> onSelect(indexAt(change.position.x)) }
                )
            }
    ) {
        val yLabelLayouts = yLabels.map { textMeasurer.measure(it, labelStyle) }
        val gutter = (yLabelLayouts.maxOf { it.size.width } + 8.dp.toPx())
        val bottomGutter = 18.dp.toPx()
        val top = 6.dp.toPx()
        val left = gutter
        val width = size.width - left
        val height = size.height - bottomGutter - top
        plot[0] = left
        plot[1] = width

        fun xOf(t: Long) = left + (t - t0) / span * width
        fun yOf(v: Double) = top + height - ((v - yMin) / (yMax - yMin)).toFloat().coerceIn(0f, 1f) * height

        // Grid and y labels
        for (i in 0..ticks) {
            val y = top + height - height * i / ticks
            drawLine(gridColor, Offset(left, y), Offset(size.width, y), strokeWidth = 1f)
            val layout = yLabelLayouts[i]
            drawText(layout, topLeft = Offset(gutter - 6.dp.toPx() - layout.size.width, y - layout.size.height / 2f))
        }

        // X labels: four evenly spaced dates
        val xTicks = 4
        for (i in 0 until xTicks) {
            val t = t0 + ((t1 - t0) * i / (xTicks - 1).toDouble()).toLong()
            val layout = textMeasurer.measure(dateFmt.format(Date(t)), labelStyle)
            val x = (xOf(t) - layout.size.width / 2f).coerceIn(left, size.width - layout.size.width)
            drawText(layout, topLeft = Offset(x, top + height + 4.dp.toPx()))
        }

        if (byClass) {
            // Stacked bands, bottom to top
            stacks.forEachIndexed { ci, upper ->
                val lower = if (ci == 0) null else stacks[ci - 1]
                val band = Path().apply {
                    points.indices.forEach { k ->
                        val x = xOf(points[k].dateMillis)
                        val y = yOf(upper[k])
                        if (k == 0) moveTo(x, y) else lineTo(x, y)
                    }
                    for (k in points.indices.reversed()) {
                        lineTo(xOf(points[k].dateMillis), lower?.let { yOf(it[k]) } ?: (top + height))
                    }
                    close()
                }
                drawPath(band, colorFor(classes[ci]).copy(alpha = 0.75f))
            }
        } else {
            // Value: filled area + line
            val line = Path()
            points.forEachIndexed { k, p ->
                val x = xOf(p.dateMillis)
                val y = yOf(p.value)
                if (k == 0) line.moveTo(x, y) else line.lineTo(x, y)
            }
            val area = Path().apply {
                moveTo(xOf(t0), top + height)
                points.forEach { p -> lineTo(xOf(p.dateMillis), yOf(p.value)) }
                lineTo(xOf(t1), top + height)
                close()
            }
            drawPath(area, Brush.verticalGradient(listOf(ValueColor.copy(alpha = 0.30f), ValueColor.copy(alpha = 0.02f)), startY = top, endY = top + height))
            drawPath(line, ValueColor, style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round))
        }

        // Invested: stepped, dashed
        val invested = Path()
        points.forEachIndexed { k, p ->
            val x = xOf(p.dateMillis)
            val y = yOf(p.invested)
            if (k == 0) invested.moveTo(x, y) else {
                invested.lineTo(x, yOf(points[k - 1].invested))
                invested.lineTo(x, y)
            }
        }
        drawPath(
            invested,
            InvestedColor,
            style = Stroke(width = 1.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 6f)))
        )

        // Touch marker
        selected?.let { points.getOrNull(it) }?.let { p ->
            val x = xOf(p.dateMillis)
            drawLine(markerColor.copy(alpha = 0.5f), Offset(x, top), Offset(x, top + height), strokeWidth = 1.dp.toPx())
            val vy = yOf(p.value)
            drawCircle(surface, radius = 5.dp.toPx(), center = Offset(x, vy))
            drawCircle(if (byClass) markerColor else ValueColor, radius = 3.5.dp.toPx(), center = Offset(x, vy))
            drawCircle(InvestedColor, radius = 3.dp.toPx(), center = Offset(x, yOf(p.invested)))
        }
    }
}

/**
 * A round axis for values up to [maxValue]: a step of 1, 2 or 5 × a power of ten, with at most 5 steps.
 * Returns the axis top and the number of steps (labels at 0, step, 2·step, …).
 */
internal fun niceScale(maxValue: Double): Pair<Double, Int> =
    niceRange(0.0, maxValue).let { it.max to it.steps }

internal data class AxisRange(val min: Double, val max: Double, val steps: Int)

/**
 * A round axis covering [minValue]..[maxValue]: a step of 1, 2 or 5 × a power of ten, at most 5 steps,
 * with both ends on a multiple of the step. Never goes below 0 when [minValue] isn't negative.
 */
internal fun niceRange(minValue: Double, maxValue: Double): AxisRange {
    if (!minValue.isFinite() || !maxValue.isFinite() || maxValue <= 0) return AxisRange(0.0, 1.0, 1)
    val lo = minValue.coerceAtLeast(0.0)
    // A flat line still gets a visible band around it.
    val spread = (maxValue - lo).takeIf { it > maxValue * 1e-6 } ?: (maxValue * 0.02)
    var magnitude = 10.0.pow(floor(log10(spread / 5)))
    while (true) {
        for (m in listOf(1.0, 2.0, 5.0)) {
            val step = m * magnitude
            val bottom = floor(lo / step + 1e-9) * step
            val steps = ceil((maxValue - bottom) / step - 1e-9).toInt().coerceAtLeast(1)
            if (steps <= 5) return AxisRange(bottom, bottom + steps * step, steps)
        }
        magnitude *= 10
    }
}

@Composable
private fun CenteredMessage(text: String, loading: Boolean = false) {
    Box(modifier = Modifier.fillMaxWidth().height(160.dp), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (loading) CircularProgressIndicator(modifier = Modifier.size(28.dp), strokeWidth = 3.dp)
            Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun LegendDot(color: Color, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(10.dp).background(color, CircleShape))
        Spacer(Modifier.width(6.dp))
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun LegendDash(color: Color, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Canvas(modifier = Modifier.size(20.dp, 3.dp)) {
            drawLine(
                color, Offset(0f, size.height / 2), Offset(size.width, size.height / 2), strokeWidth = 3f,
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 4f))
            )
        }
        Spacer(Modifier.width(6.dp))
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
