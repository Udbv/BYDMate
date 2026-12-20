package com.bydmate.app.ui.charges

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bydmate.app.R
import com.bydmate.app.data.charging.ChargeVerdictText
import com.bydmate.app.data.local.entity.ChargeDetailsEntity
import com.bydmate.app.ui.components.formatTime
import com.bydmate.app.ui.theme.BydTheme
import com.bydmate.app.ui.trips.LabeledValue
import com.bydmate.app.ui.trips.Panel
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/** The page of one charge: the summary, the curve, who limited the power. Opened by a tap on a row of the list. */
@Composable
fun ChargePageScreen(onBack: () -> Unit, viewModel: ChargePageViewModel = hiltViewModel()) {
    val colors = BydTheme.colors
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val charge = state.charge
    Box(Modifier.fillMaxSize().background(colors.navyDark)) {
        when {
            state.loading -> Unit
            charge == null -> Text(
                stringResource(R.string.charge_page_not_found), color = colors.textMuted, fontSize = 16.sp,
                modifier = Modifier.align(Alignment.Center),
            )
            else -> Column(
                Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Chip(stringResource(R.string.charge_page_back), false, onClick = onBack)
                    val date = SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.getDefault()).format(Date(charge.startTs))
                    Text(
                        "${charge.type ?: "—"} · $date", color = colors.textPrimary,
                        fontSize = 18.sp, fontWeight = FontWeight.SemiBold,
                    )
                }
                Header(state)
                state.details?.let { Tiles(it) }
                if (state.noCurve) {
                    Panel { Text(stringResource(R.string.charge_page_no_curve), color = colors.textSecondary, fontSize = 14.sp) }
                } else {
                    if (state.partial) {
                        Panel {
                            Text(
                                stringResource(R.string.charge_page_partial, state.details?.coveragePct ?: 0),
                                color = colors.textSecondary, fontSize = 13.sp,
                            )
                        }
                    }
                    CurvePanel(state, viewModel)
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Chip(stringResource(R.string.charge_page_export), false, onClick = viewModel::exportCsv)
                        state.exportStatus?.let { Text(it, color = colors.textSecondary, fontSize = 13.sp) }
                    }
                }
            }
        }
    }
}

@Composable
private fun Header(state: ChargePageUiState) {
    val c = state.charge ?: return
    val colors = BydTheme.colors
    Panel {
        val soc = if (c.socStart != null && c.socEnd != null) "${c.socStart}% → ${c.socEnd}%" else "—"
        LabeledValue("SoC", soc)
        LabeledValue("Σ", c.kwhCharged?.let { stringResource(R.string.charge_tile_kwh_value, "%.1f".format(it)) } ?: "—", colors.accentGreen)
        c.cost?.let { LabeledValue(state.currencySymbol.ifBlank { "¤" }, "%.2f".format(it)) }
        val d = state.details
        if (d != null && d.endedTs > d.startedTs) {
            val min = ((d.endedTs - d.startedTs) / MS_PER_MIN).toInt()
            LabeledValue("⏱", stringResource(R.string.charge_page_duration, min / MIN_PER_HOUR, min % MIN_PER_HOUR))
        }
    }
}

@Suppress("SpreadOperator") // the verdict carries at most one format argument
@Composable
private fun Tiles(d: ChargeDetailsEntity) {
    val colors = BydTheme.colors
    Panel {
        if (d.pMaxKw != null) {
            LabeledValue(
                stringResource(R.string.charge_tile_power),
                stringResource(R.string.charge_tile_power_value, d.pMaxKw.roundToInt().toString(), d.pAvgKw?.roundToInt()?.toString() ?: "—"),
                colors.accentOrange,
            )
        }
        d.iMaxA?.let { LabeledValue(stringResource(R.string.charge_tile_current), stringResource(R.string.charge_tile_current_value, it.roundToInt())) }
        if (d.vStart != null && d.vEnd != null) {
            LabeledValue(stringResource(R.string.charge_tile_voltage), stringResource(R.string.charge_tile_voltage_value, d.vStart, d.vEnd))
        }
        if (d.batTMaxStart != null && d.batTMaxPeak != null) {
            LabeledValue(stringResource(R.string.charge_tile_bat_temp), stringResource(R.string.charge_tile_temp_value, d.batTMaxStart, d.batTMaxPeak))
        }
        d.extTStart?.let { LabeledValue(stringResource(R.string.charge_tile_ext_temp), stringResource(R.string.charge_tile_ext_temp_value, it)) }
        d.t1080S?.let {
            LabeledValue(stringResource(R.string.charge_tile_t1080), stringResource(R.string.charge_tile_t1080_value, it / SEC_PER_MIN, it % SEC_PER_MIN))
        }
        d.kwhIntegrated?.let {
            LabeledValue(stringResource(R.string.charge_tile_energy), stringResource(R.string.charge_tile_kwh_value, "%.1f".format(it)))
        }
        d.compressorWh?.let {
            LabeledValue(stringResource(R.string.charge_tile_cooling), stringResource(R.string.charge_tile_kwh_value, "%.2f".format(it / WH_PER_KWH)))
        }
        val v = ChargeVerdictText.verdict(d)
        Text(stringResource(R.string.charge_tile_verdict), color = colors.textSecondary, fontSize = 13.sp)
        Text(stringResource(v.id, *v.args.toTypedArray()), color = colors.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CurvePanel(state: ChargePageUiState, vm: ChargePageViewModel) {
    val colors = BydTheme.colors
    val model = remember(state.samples, state.axis) { ChargeChartModel(state.samples, state.axis) }
    Panel {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Chip(stringResource(R.string.charge_axis_time), state.axis == ChartAxis.TIME) { vm.setAxis(ChartAxis.TIME) }
            Chip(stringResource(R.string.charge_axis_soc), state.axis == ChartAxis.SOC) { vm.setAxis(ChartAxis.SOC) }
            for (s in CurveSeries.entries) {
                Chip(seriesLabel(s), s in state.visible, color = seriesColor(s)) { vm.toggle(s) }
            }
        }
        ChargeChart(model, state.visible, state.selected, vm::select, Modifier.fillMaxWidth().height(CHART_HEIGHT_DP.dp))
        val sel = state.selected?.let { state.samples.getOrNull(it) }
        if (sel == null) {
            Text(stringResource(R.string.charge_page_hint), color = colors.textMuted, fontSize = 13.sp)
        } else {
            Text(formatTime(sel.ts), color = colors.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            for (s in CurveSeries.entries.filter { it in state.visible }) {
                val value = s.valueOf(sel) ?: continue
                LabeledValue(seriesLabel(s), "${"%.1f".format(value)} ${unit(s)}".trim(), seriesColor(s))
            }
        }
    }
}

@Composable
private fun seriesLabel(s: CurveSeries): String = stringResource(
    when (s) {
        CurveSeries.POWER -> R.string.charge_series_power
        CurveSeries.CURRENT -> R.string.charge_series_current
        CurveSeries.VOLTAGE -> R.string.charge_series_voltage
        CurveSeries.SOC -> R.string.charge_series_soc
        CurveSeries.TEMP_MAX -> R.string.charge_series_temp_max
        CurveSeries.TEMP_MIN -> R.string.charge_series_temp_min
        CurveSeries.ALLOW -> R.string.charge_series_allow
    },
)

@Composable
private fun unit(s: CurveSeries): String = when (s) {
    CurveSeries.POWER, CurveSeries.ALLOW -> stringResource(R.string.charge_unit_kw)
    CurveSeries.CURRENT -> stringResource(R.string.charge_unit_a)
    CurveSeries.VOLTAGE -> stringResource(R.string.charge_unit_v)
    CurveSeries.SOC -> "%"
    CurveSeries.TEMP_MAX, CurveSeries.TEMP_MIN -> stringResource(R.string.charge_unit_c)
}

@Composable
private fun seriesColor(s: CurveSeries): Color {
    val colors = BydTheme.colors
    return when (s) {
        CurveSeries.POWER -> colors.accentOrange
        CurveSeries.CURRENT -> colors.accentBlue
        CurveSeries.VOLTAGE -> colors.accentTeal
        CurveSeries.SOC -> colors.socYellow
        CurveSeries.TEMP_MAX -> colors.socRed
        CurveSeries.TEMP_MIN -> colors.accentGreen
        CurveSeries.ALLOW -> colors.textPrimary
    }
}

@Composable
private fun Chip(label: String, selected: Boolean, color: Color = BydTheme.colors.accentBlue, onClick: () -> Unit) {
    val colors = BydTheme.colors
    Box(
        Modifier.heightIn(min = 44.dp).clip(RoundedCornerShape(8.dp))
            .background(if (selected) color.copy(alpha = 0.25f) else colors.cardSurfaceElevated)
            .clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, color = if (selected) colors.textPrimary else colors.textSecondary, fontSize = 13.sp)
    }
}

/**
 * Every visible curve on its own 0..max scale (a kilowatt and a volt do not share an axis), lines
 * broken where the model says so; a touch or drag picks the nearest sample.
 */
@Composable
private fun ChargeChart(
    model: ChargeChartModel,
    visible: Set<CurveSeries>,
    selected: Int?,
    onSelect: (Int?) -> Unit,
    modifier: Modifier,
) {
    val colors = BydTheme.colors
    val palette = CurveSeries.entries.associateWith { seriesColor(it) }
    Canvas(
        modifier
            .pointerInput(model) { detectTapGestures { o -> onSelect(model.nearest((o.x / size.width).toDouble())) } }
            .pointerInput(model) { detectDragGestures { change, _ -> onSelect(model.nearest((change.position.x / size.width).toDouble())) } },
    ) {
        val range = model.xRange ?: return@Canvas
        val span = (range.endInclusive - range.start).takeIf { it > 0 } ?: 1.0
        repeat(GRID_LINES + 1) { i ->
            val y = size.height * i / GRID_LINES
            drawLine(colors.chartGrid, Offset(0f, y), Offset(size.width, y), strokeWidth = 1f)
        }
        for (series in CurveSeries.entries.filter { it in visible }) {
            val yr = model.yRange(series) ?: continue
            val lo = if (series == CurveSeries.TEMP_MAX || series == CurveSeries.TEMP_MIN) minOf(yr.start, 0.0) else 0.0
            val top = (yr.endInclusive - lo).takeIf { it > 0 } ?: 1.0
            for (run in model.runs(series)) {
                val path = Path()
                run.forEachIndexed { i, p ->
                    val x = ((p.x - range.start) / span * size.width).toFloat()
                    val y = (size.height - (p.y - lo) / top * size.height).toFloat()
                    if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
                }
                if (run.size == 1) {
                    val p = run.first()
                    drawCircle(palette.getValue(series), 2.dp.toPx(), Offset(((p.x - range.start) / span * size.width).toFloat(), (size.height - (p.y - lo) / top * size.height).toFloat()))
                }
                drawPath(
                    path, palette.getValue(series),
                    style = Stroke(
                        width = 2.dp.toPx(),
                        pathEffect = if (series.dashed) PathEffect.dashPathEffect(floatArrayOf(10f, 8f)) else null,
                    ),
                )
            }
        }
        selected?.let { idx ->
            val s = model.samples.getOrNull(idx)
            val x = s?.let { if (model.axis == ChartAxis.TIME) it.ts.toDouble() else it.soc?.toDouble() }
            if (x != null) {
                val px = ((x - range.start) / span * size.width).toFloat()
                drawLine(colors.textPrimary.copy(alpha = 0.6f), Offset(px, 0f), Offset(px, size.height), strokeWidth = 1.dp.toPx())
            }
        }
    }
}

private const val GRID_LINES = 4
private const val CHART_HEIGHT_DP = 260
private const val MS_PER_MIN = 60_000L
private const val MIN_PER_HOUR = 60
private const val SEC_PER_MIN = 60
private const val WH_PER_KWH = 1000.0
