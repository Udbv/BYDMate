package com.bydmate.app.ui.tech

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.bydmate.app.R
import com.bydmate.app.domain.battery.CellHighlight
import com.bydmate.app.ui.theme.BydTheme

/** What the three highlights mean: yellow far from the mean, red-orange the lowest, blue the highest. */
@Composable
internal fun HighlightLegend() {
    val colors = BydTheme.colors
    val items = listOf(
        Triple(colors.cellDeviationBg, colors.cellDeviationBorder, stringResource(R.string.cells_legend_deviation, CellHighlight.DEVIATION_MV)),
        Triple(colors.cellMinBg, colors.cellMinBorder, stringResource(R.string.cells_legend_min)),
        Triple(colors.cellMaxBg, colors.cellMaxBorder, stringResource(R.string.cells_legend_max)),
    )
    Row(
        modifier = Modifier.padding(top = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(18.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        items.forEach { (bg, border, text) ->
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(14.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(bg)
                        .border(1.5.dp, border, RoundedCornerShape(4.dp)),
                )
                Text(text, color = colors.textSecondary, fontSize = 11.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}
