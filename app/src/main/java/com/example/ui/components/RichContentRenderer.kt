package com.example.ui.components

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.BarChart
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material.icons.outlined.TableChart
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.domain.MarkdownParser
import com.example.domain.RichBlock
import com.example.ui.theme.CyanAgent
import com.example.ui.theme.EmeraldSuccess
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.TerracottaPrimary
import com.example.ui.theme.VioletPlan
import kotlin.math.max

@Composable
fun RichMarkdownContent(
    markdown: String,
    onSaveCodeBlock: (language: String, code: String) -> Unit,
    onRunCodeBlock: (command: String) -> Unit,
    onCopied: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val blocks = remember(markdown) { MarkdownParser.parse(markdown) }
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        for (block in blocks) {
            when (block) {
                is RichBlock.Heading -> {
                    val style = when (block.level) {
                        1 -> MaterialTheme.typography.titleLarge
                        2 -> MaterialTheme.typography.titleMedium
                        else -> MaterialTheme.typography.titleSmall
                    }
                    Text(
                        text = parseInlineMarkdown(block.text, MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.surfaceContainerHigh),
                        style = style,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }

                is RichBlock.Paragraph -> {
                    Text(
                        text = parseInlineMarkdown(block.text, MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.surfaceContainerHigh),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }

                is RichBlock.BulletList -> {
                    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        block.items.forEachIndexed { idx, item ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    text = if (block.ordered) "${idx + 1}." else "•",
                                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Bold),
                                    color = MaterialTheme.colorScheme.primary
                                )
                                Text(
                                    text = parseInlineMarkdown(item, MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.surfaceContainerHigh),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                    }
                }

                is RichBlock.Callout -> {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.7f))
                            .padding(10.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .width(3.dp)
                                .height(22.dp)
                                .background(MaterialTheme.colorScheme.tertiary, RoundedCornerShape(2.dp))
                        )
                        Text(
                            text = parseInlineMarkdown(block.text, MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.surfaceContainerHigh),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }

                is RichBlock.CodeBlock -> {
                    CodeBlockCard(
                        language = block.language,
                        code = block.code,
                        onSave = { onSaveCodeBlock(block.language, block.code) },
                        onRun = { onRunCodeBlock(block.code) },
                        onCopied = onCopied
                    )
                }

                is RichBlock.TableBlock -> {
                    DataAnalysisTableCard(
                        headers = block.headers,
                        rows = block.rows,
                        onCopied = onCopied
                    )
                }

                is RichBlock.ChartBlock -> {
                    DataChartCard(
                        title = block.title,
                        chartType = block.chartType,
                        labels = block.labels,
                        values = block.values,
                        unit = block.unit
                    )
                }

                RichBlock.Divider -> {
                    HorizontalDivider(
                        color = MaterialTheme.colorScheme.outlineVariant,
                        modifier = Modifier.padding(vertical = 2.dp)
                    )
                }
            }
        }
    }
}

@Composable
fun CodeBlockCard(
    language: String,
    code: String,
    onSave: () -> Unit,
    onRun: () -> Unit,
    onCopied: (String) -> Unit
) {
    val context = LocalContext.current
    val isRunnable = language in setOf("bash", "sh", "shell", "zsh")
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLowest,
        border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surfaceContainer)
                    .padding(horizontal = 10.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = language.ifBlank { "code" }.uppercase(),
                    style = MaterialTheme.typography.labelSmall,
                    color = CyanAgent,
                    modifier = Modifier.weight(1f)
                )
                if (isRunnable) {
                    IconButton(
                        onClick = onRun,
                        modifier = Modifier.minimumInteractiveComponentSize().size(36.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.PlayArrow,
                            contentDescription = "Run in terminal",
                            tint = EmeraldSuccess,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
                IconButton(
                    onClick = onSave,
                    modifier = Modifier.minimumInteractiveComponentSize().size(36.dp)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Save,
                        contentDescription = "Save to workspace",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(17.dp)
                    )
                }
                IconButton(
                    onClick = {
                        copyToClipboard(context, code)
                        onCopied("Code copied")
                    },
                    modifier = Modifier.minimumInteractiveComponentSize().size(36.dp)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.ContentCopy,
                        contentDescription = "Copy code",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(17.dp)
                    )
                }
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(12.dp)
            ) {
                Text(
                    text = code,
                    fontFamily = JetBrainsMonoFontFamily,
                    fontSize = 12.sp,
                    lineHeight = 18.sp,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
        }
    }
}

@Composable
fun DataAnalysisTableCard(
    headers: List<String>,
    rows: List<List<String>>,
    onCopied: (String) -> Unit
) {
    val context = LocalContext.current
    var sortCol by remember { mutableIntStateOf(-1) }
    var sortAsc by remember { mutableStateOf(true) }
    var showChart by remember { mutableStateOf(false) }

    val numericColumns = remember(headers, rows) {
        headers.indices.filter { col ->
            rows.isNotEmpty() && rows.count { parseNumeric(it.getOrNull(col).orEmpty()) != null } >= (rows.size + 1) / 2
        }
    }
    var chartNumericCol by remember(numericColumns) {
        mutableIntStateOf(numericColumns.firstOrNull() ?: -1)
    }

    val sortedRows = remember(rows, sortCol, sortAsc) {
        if (sortCol < 0) rows
        else {
            rows.sortedWith { a, b ->
                val av = a.getOrNull(sortCol).orEmpty()
                val bv = b.getOrNull(sortCol).orEmpty()
                val an = parseNumeric(av)
                val bn = parseNumeric(bv)
                val cmp = if (an != null && bn != null) an.compareTo(bn) else av.compareTo(bv, ignoreCase = true)
                if (sortAsc) cmp else -cmp
            }
        }
    }

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            // Table Header Toolbar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surfaceContainer)
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(
                    imageVector = Icons.Outlined.TableChart,
                    contentDescription = null,
                    tint = TerracottaPrimary,
                    modifier = Modifier.size(16.dp)
                )
                Text(
                    text = "Data Table · ${rows.size} rows",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (numericColumns.isNotEmpty()) {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = if (showChart) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { showChart = !showChart }
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.BarChart,
                                contentDescription = "Visualize table",
                                tint = if (showChart) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(15.dp)
                            )
                            Text(
                                text = if (showChart) "Table" else "Chart",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (showChart) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
                IconButton(
                    onClick = {
                        val csv = buildString {
                            appendLine(headers.joinToString(",") { "\"${it.replace("\"", "\"\"")}\"" })
                            sortedRows.forEach { r ->
                                appendLine(r.joinToString(",") { "\"${it.replace("\"", "\"\"")}\"" })
                            }
                        }
                        copyToClipboard(context, csv)
                        onCopied("CSV copied to clipboard")
                    },
                    modifier = Modifier.size(34.dp)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.ContentCopy,
                        contentDescription = "Copy CSV",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }

            AnimatedVisibility(visible = showChart && chartNumericCol >= 0) {
                val labelCol = (headers.indices - numericColumns.toSet()).firstOrNull() ?: 0
                val labels = sortedRows.take(12).map { it.getOrNull(labelCol).orEmpty().ifBlank { "?" } }
                val values = sortedRows.take(12).map { parseNumeric(it.getOrNull(chartNumericCol).orEmpty()) ?: 0.0 }
                Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (numericColumns.size > 1) {
                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            for (col in numericColumns) {
                                val selected = col == chartNumericCol
                                Surface(
                                    shape = RoundedCornerShape(8.dp),
                                    color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(8.dp))
                                        .clickable { chartNumericCol = col }
                                ) {
                                    Text(
                                        text = headers[col],
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                                    )
                                }
                            }
                        }
                    }
                    DataChartCard(
                        title = "${headers.getOrElse(chartNumericCol) { "Value" }} by ${headers.getOrElse(labelCol) { "Item" }}",
                        chartType = "bar",
                        labels = labels,
                        values = values,
                        unit = ""
                    )
                }
            }

            // Horizontally scrollable grid optimized for narrow phone screens
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
            ) {
                Column {
                    // Header Row
                    Row(
                        modifier = Modifier
                            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                            .padding(vertical = 8.dp, horizontal = 6.dp)
                    ) {
                        headers.forEachIndexed { colIdx, header ->
                            val isNum = colIdx in numericColumns
                            val sortIndicator = if (sortCol == colIdx) {
                                if (sortAsc) " ▲" else " ▼"
                            } else ""
                            Text(
                                text = "$header$sortIndicator",
                                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                                color = MaterialTheme.colorScheme.primary,
                                textAlign = if (isNum) TextAlign.End else TextAlign.Start,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier
                                    .widthIn(min = 88.dp, max = 180.dp)
                                    .clickable {
                                        if (sortCol == colIdx) sortAsc = !sortAsc
                                        else {
                                            sortCol = colIdx
                                            sortAsc = true
                                        }
                                    }
                                    .padding(horizontal = 8.dp, vertical = 2.dp)
                            )
                        }
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outline)

                    // Data Rows
                    sortedRows.forEachIndexed { rowIdx, row ->
                        val bg = if (rowIdx % 2 == 1) {
                            MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.45f)
                        } else Color.Transparent
                        Row(
                            modifier = Modifier
                                .background(bg)
                                .padding(vertical = 7.dp, horizontal = 6.dp)
                        ) {
                            row.forEachIndexed { colIdx, cell ->
                                val isNum = colIdx in numericColumns
                                Text(
                                    text = cell,
                                    fontFamily = if (isNum) JetBrainsMonoFontFamily else MaterialTheme.typography.bodySmall.fontFamily,
                                    fontSize = 12.sp,
                                    lineHeight = 16.sp,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    textAlign = if (isNum) TextAlign.End else TextAlign.Start,
                                    maxLines = 3,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier
                                        .widthIn(min = 88.dp, max = 180.dp)
                                        .padding(horizontal = 8.dp)
                                )
                            }
                        }
                        if (rowIdx < sortedRows.lastIndex) {
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun DataChartCard(
    title: String,
    chartType: String,
    labels: List<String>,
    values: List<Double>,
    unit: String
) {
    val barColorTop = TerracottaPrimary
    val barColorBottom = VioletPlan
    val lineColor = CyanAgent
    val gridColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.5f)
    val maxVal = remember(values) { max(values.maxOrNull() ?: 1.0, 0.001) }

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLowest,
        border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (unit.isNotBlank()) {
                    Text(
                        text = unit,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(148.dp)
            ) {
                val count = values.size.coerceAtLeast(1)
                val topPad = 14.dp.toPx()
                val bottomPad = 6.dp.toPx()
                val chartHeight = (size.height - topPad - bottomPad).coerceAtLeast(1f)

                // Draw 3 horizontal guide lines
                for (g in 0..2) {
                    val y = topPad + chartHeight * (g / 2f)
                    drawLine(
                        color = gridColor,
                        start = Offset(0f, y),
                        end = Offset(size.width, y),
                        strokeWidth = 1.dp.toPx()
                    )
                }

                if (chartType == "line" && count > 1) {
                    val stepX = size.width / (count - 1).coerceAtLeast(1)
                    val path = Path()
                    values.forEachIndexed { idx, v ->
                        val x = idx * stepX
                        val norm = (v / maxVal).toFloat().coerceIn(0f, 1f)
                        val y = topPad + chartHeight * (1f - norm)
                        if (idx == 0) path.moveTo(x, y) else path.lineTo(x, y)
                    }
                    drawPath(
                        path = path,
                        color = lineColor,
                        style = Stroke(width = 3.dp.toPx(), cap = StrokeCap.Round)
                    )
                    values.forEachIndexed { idx, v ->
                        val x = idx * stepX
                        val norm = (v / maxVal).toFloat().coerceIn(0f, 1f)
                        val y = topPad + chartHeight * (1f - norm)
                        drawCircle(color = TerracottaPrimary, radius = 4.5.dp.toPx(), center = Offset(x, y))
                    }
                } else {
                    val slotWidth = size.width / count
                    val barWidth = (slotWidth * 0.56f).coerceIn(10.dp.toPx(), 36.dp.toPx())
                    values.forEachIndexed { idx, v ->
                        val norm = (v / maxVal).toFloat().coerceIn(0f, 1f)
                        val barH = (chartHeight * norm).coerceAtLeast(4.dp.toPx())
                        val left = idx * slotWidth + (slotWidth - barWidth) / 2f
                        val top = topPad + (chartHeight - barH)
                        drawRoundRect(
                            brush = Brush.verticalGradient(listOf(barColorTop, barColorBottom)),
                            topLeft = Offset(left, top),
                            size = Size(barWidth, barH),
                            cornerRadius = CornerRadius(6.dp.toPx(), 6.dp.toPx())
                        )
                    }
                }
            }

            // Labels row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                labels.forEachIndexed { idx, label ->
                    val valNum = values.getOrNull(idx) ?: 0.0
                    Column(
                        modifier = Modifier.weight(1f),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            text = formatCompactNumber(valNum),
                            style = MaterialTheme.typography.labelSmall,
                            color = TerracottaPrimary,
                            maxLines = 1
                        )
                        Text(
                            text = label,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            textAlign = TextAlign.Center
                        )
                    }
                }
            }
        }
    }
}

private fun parseNumeric(raw: String): Double? {
    val cleaned = raw.trim()
        .replace(",", "")
        .removePrefix("$")
        .removeSuffix("%")
        .removeSuffix("ms")
        .removeSuffix("s")
        .trim()
    return cleaned.toDoubleOrNull()
}

private fun formatCompactNumber(v: Double): String {
    return when {
        v >= 1_000_000 -> "%.1fM".format(v / 1_000_000)
        v >= 1_000 -> "%.1fK".format(v / 1_000)
        v % 1.0 == 0.0 -> v.toLong().toString()
        else -> "%.1f".format(v)
    }
}

fun parseInlineMarkdown(
    text: String,
    accentColor: Color,
    codeBg: Color
): AnnotatedString = buildAnnotatedString {
    var i = 0
    while (i < text.length) {
        when {
            text.startsWith("**", i) -> {
                val end = text.indexOf("**", i + 2)
                if (end > i + 2) {
                    pushStyle(SpanStyle(fontWeight = FontWeight.Bold))
                    append(text.substring(i + 2, end))
                    pop()
                    i = end + 2
                } else {
                    append(text[i])
                    i++
                }
            }
            text[i] == '`' -> {
                val end = text.indexOf('`', i + 1)
                if (end > i + 1) {
                    pushStyle(
                        SpanStyle(
                            fontFamily = JetBrainsMonoFontFamily,
                            fontSize = 12.sp,
                            color = accentColor,
                            background = codeBg
                        )
                    )
                    append(" ${text.substring(i + 1, end)} ")
                    pop()
                    i = end + 1
                } else {
                    append(text[i])
                    i++
                }
            }
            text[i] == '*' && (i + 1 < text.length && text[i + 1] != ' ') -> {
                val end = text.indexOf('*', i + 1)
                if (end > i + 1) {
                    pushStyle(SpanStyle(fontStyle = FontStyle.Italic))
                    append(text.substring(i + 1, end))
                    pop()
                    i = end + 1
                } else {
                    append(text[i])
                    i++
                }
            }
            else -> {
                append(text[i])
                i++
            }
        }
    }
}

fun copyToClipboard(context: Context, text: String) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    cm.setPrimaryClip(ClipData.newPlainText("PocketCode", text))
}
