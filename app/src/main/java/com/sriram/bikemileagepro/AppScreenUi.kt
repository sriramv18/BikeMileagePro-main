package com.sriram.bikemileagepro

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

internal val ScreenPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 20.dp)
internal val CardBorder: Color get() = if (darkAppearance) Color(0xFF203C58) else Color(0xFFC9E3D9)
internal val AccentInk: Color get() = if (darkAppearance) Color(0xFF041D24) else Color.White
internal val NavigationPanel: Color get() = if (darkAppearance) Color(0xFF091827) else Color(0xFFFFFFFF)
internal val CardGradient: Brush get() = Brush.linearGradient(if (darkAppearance) listOf(Color(0xFF112D43), Color(0xFF0C2033)) else listOf(Color(0xFFF4FCF8), Color(0xFFF8FFFC)))
internal val BackgroundGradient: Brush get() = Brush.verticalGradient(if (darkAppearance) listOf(Color(0xFF10243D), Color(0xFF040C18)) else listOf(Color(0xFFFFFFFF), Color(0xFFE4F5ED)))
internal val PrimaryGradient: Brush get() = Brush.horizontalGradient(if (darkAppearance) listOf(Color(0xFF16CEBE), Color(0xFF37EFDA)) else listOf(Color(0xFF003D30), Color(0xFF006953)))
internal val SpendAccent: Color get() = if (darkAppearance) Red else Color(0xFFE0A526)
internal val ScreenCardShape = RoundedCornerShape(20.dp)

@Composable
internal fun ScreenCard(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Surface(modifier.fillMaxWidth(), shape = ScreenCardShape, color = Panel, border = BorderStroke(1.dp, CardBorder)) {
        Box(Modifier.background(CardGradient)) { content() }
    }
}

@Composable
internal fun CardLabel(text: String) {
    Text(text, color = Muted, fontSize = 12.sp, lineHeight = 17.sp)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ScreenMetric(
    label: String, value: String, modifier: Modifier = Modifier, unit: String = "", compact: Boolean = false,
    change: Pair<String, Color>? = null
) {
    ScreenCard(modifier) {
        Column(Modifier.padding(if (compact) 12.dp else 14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            CardLabel(label)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    value, Modifier.align(Alignment.Bottom), color = White,
                    fontSize = if (compact) 19.sp else 28.sp, lineHeight = if (compact) 24.sp else 33.sp,
                    fontWeight = FontWeight.Bold
                )
                if (unit.isNotEmpty() && value != "—") {
                    Text(unit, Modifier.align(Alignment.Bottom).padding(bottom = 3.dp), color = Muted, fontSize = 12.sp)
                }
            }
            change?.let { (message, color) -> Text(message, color = color, fontSize = 12.sp, lineHeight = 15.sp) }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun <T> ScreenSegments(options: List<T>, selected: T, label: (T) -> String, onSelect: (T) -> Unit) {
    FlowRow(
        Modifier.background(Ink, RoundedCornerShape(50)).padding(horizontal = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        options.forEach { option ->
            FilterChip(
                selected = option == selected, onClick = { onSelect(option) },
                label = { Text(label(option), fontSize = 12.sp) },
                shape = RoundedCornerShape(50), border = null,
                colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = Teal, selectedLabelColor = AccentInk, labelColor = Muted
                )
            )
        }
    }
}

@Composable
internal fun MileageBars(buckets: List<ChartBucket>, average: Double?) {
    if (buckets.isEmpty()) {
        CardLabel("Mileage will appear after you record fuel use.")
        return
    }
    val ceiling = buckets.maxOf { it.value }.coerceAtLeast(1.0)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        buckets.forEach { bucket ->
            val tint = when {
                average == null -> Teal
                bucket.value >= average -> Green
                else -> Red
            }
            Column(
                Modifier.weight(1f).clearAndSetSemantics { contentDescription = "${bucket.label}, ${fmt(bucket.value)}" },
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(fmt(bucket.value), color = Muted, fontSize = 12.sp, maxLines = 1)
                Box(Modifier.fillMaxWidth().height(84.dp), contentAlignment = Alignment.BottomCenter) {
                    Box(
                        Modifier.fillMaxWidth().height((84 * (bucket.value / ceiling).coerceIn(0.03, 1.0)).dp)
                            .background(Brush.verticalGradient(listOf(tint, tint.copy(alpha = 0.35f))), RoundedCornerShape(topStart = 6.dp, topEnd = 6.dp, bottomStart = 2.dp, bottomEnd = 2.dp))
                    )
                }
                Text(bucket.label, color = Muted, fontSize = 12.sp, maxLines = 1)
            }
        }
    }
}

internal fun changeFrom(value: Double, baseline: Double, suffix: String): Pair<String, Color>? {
    if (!value.isFinite() || !baseline.isFinite() || baseline <= 0) return null
    val change = (value / baseline - 1) * 100
    if (!change.isFinite() || kotlin.math.abs(change) < 0.05) return null
    return if (change > 0) "▲ ${fmt(change)}% $suffix" to Green
    else "▼ ${fmt(-change)}% $suffix" to Red
}
