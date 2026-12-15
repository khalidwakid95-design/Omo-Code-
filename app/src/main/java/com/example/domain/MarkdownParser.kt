package com.example.domain

import org.json.JSONObject

sealed class RichBlock {
    data class Heading(val level: Int, val text: String) : RichBlock()
    data class Paragraph(val text: String) : RichBlock()
    data class CodeBlock(val language: String, val code: String) : RichBlock()
    data class TableBlock(val headers: List<String>, val rows: List<List<String>>) : RichBlock()
    data class ChartBlock(
        val title: String,
        val chartType: String, // "bar" or "line"
        val labels: List<String>,
        val values: List<Double>,
        val unit: String = ""
    ) : RichBlock()
    data class Callout(val text: String) : RichBlock()
    data class BulletList(val items: List<String>, val ordered: Boolean) : RichBlock()
    data object Divider : RichBlock()
}

object MarkdownParser {

    fun parse(markdown: String): List<RichBlock> {
        if (markdown.isBlank()) return emptyList()
        val lines = markdown.replace("\r\n", "\n").lines()
        val blocks = mutableListOf<RichBlock>()
        var i = 0

        while (i < lines.size) {
            val line = lines[i]
            val trimmed = line.trim()

            // Skip blank lines
            if (trimmed.isEmpty()) {
                i++
                continue
            }

            // Fenced code block (including chart / table JSON blocks)
            if (trimmed.startsWith("```")) {
                val lang = trimmed.removePrefix("```").trim().lowercase()
                val codeLines = mutableListOf<String>()
                i++
                while (i < lines.size && !lines[i].trim().startsWith("```")) {
                    codeLines += lines[i]
                    i++
                }
                if (i < lines.size) i++ // consume closing ```
                val rawCode = codeLines.joinToString("\n")
                if (lang == "chart") {
                    val chart = tryParseChartJson(rawCode)
                    if (chart != null) {
                        blocks += chart
                    } else {
                        blocks += RichBlock.CodeBlock("json", rawCode)
                    }
                } else if (lang == "plan") {
                    // Plan blocks are rendered by PlanProposalCard; skip raw JSON duplication if valid
                    if (runCatching { JSONObject(rawCode) }.isFailure) {
                        blocks += RichBlock.CodeBlock("json", rawCode)
                    }
                } else {
                    blocks += RichBlock.CodeBlock(lang, rawCode)
                }
                continue
            }

            // Horizontal divider
            if (trimmed == "---" || trimmed == "***" || trimmed == "___") {
                blocks += RichBlock.Divider
                i++
                continue
            }

            // Heading
            if (trimmed.startsWith("#")) {
                val level = trimmed.takeWhile { it == '#' }.length.coerceIn(1, 4)
                val text = trimmed.drop(level).trim()
                if (text.isNotEmpty()) {
                    blocks += RichBlock.Heading(level, text)
                    i++
                    continue
                }
            }

            // Markdown table: header row starting with | and next line is |---|
            if (trimmed.startsWith("|") && i + 1 < lines.size && isTableSeparator(lines[i + 1].trim())) {
                val headers = splitTableRow(trimmed)
                i += 2 // skip header + separator
                val rows = mutableListOf<List<String>>()
                while (i < lines.size && lines[i].trim().startsWith("|")) {
                    val row = splitTableRow(lines[i].trim())
                    val normalized = List(headers.size) { idx -> row.getOrElse(idx) { "" } }
                    rows += normalized
                    i++
                }
                if (headers.isNotEmpty()) {
                    blocks += RichBlock.TableBlock(headers, rows)
                }
                continue
            }

            // Blockquote
            if (trimmed.startsWith(">")) {
                val quoteLines = mutableListOf<String>()
                while (i < lines.size && lines[i].trim().startsWith(">")) {
                    quoteLines += lines[i].trim().removePrefix(">").trim()
                    i++
                }
                blocks += RichBlock.Callout(quoteLines.joinToString("\n"))
                continue
            }

            // Bullet or Ordered List
            if (isBulletLine(trimmed) || isOrderedLine(trimmed)) {
                val ordered = isOrderedLine(trimmed)
                val items = mutableListOf<String>()
                while (i < lines.size) {
                    val cur = lines[i].trim()
                    if (ordered && isOrderedLine(cur)) {
                        items += cur.replaceFirst(Regex("^\\d+\\.\\s+"), "")
                        i++
                    } else if (!ordered && isBulletLine(cur)) {
                        items += cur.drop(2).trim()
                        i++
                    } else {
                        break
                    }
                }
                blocks += RichBlock.BulletList(items, ordered)
                continue
            }

            // Paragraph (collect contiguous normal lines)
            val paraLines = mutableListOf<String>()
            while (i < lines.size) {
                val cur = lines[i]
                val curTrim = cur.trim()
                if (curTrim.isEmpty() ||
                    curTrim.startsWith("```") ||
                    curTrim.startsWith("#") ||
                    curTrim.startsWith(">") ||
                    curTrim == "---" ||
                    isBulletLine(curTrim) ||
                    isOrderedLine(curTrim) ||
                    (curTrim.startsWith("|") && i + 1 < lines.size && isTableSeparator(lines[i + 1].trim()))
                ) {
                    break
                }
                paraLines += curTrim
                i++
            }
            if (paraLines.isNotEmpty()) {
                blocks += RichBlock.Paragraph(paraLines.joinToString(" "))
            } else {
                i++
            }
        }
        return blocks
    }

    private fun isBulletLine(line: String): Boolean =
        line.startsWith("- ") || line.startsWith("* ") || line.startsWith("• ")

    private fun isOrderedLine(line: String): Boolean =
        Regex("^\\d+\\.\\s+.*").matches(line)

    private fun isTableSeparator(line: String): Boolean {
        if (!line.startsWith("|")) return false
        val cleaned = line.replace("|", "").replace("-", "").replace(":", "").trim()
        return cleaned.isEmpty() && line.contains("-")
    }

    private fun splitTableRow(line: String): List<String> {
        return line.trim()
            .removePrefix("|")
            .removeSuffix("|")
            .split("|")
            .map { it.trim() }
    }

    private fun tryParseChartJson(raw: String): RichBlock.ChartBlock? {
        return runCatching {
            val obj = JSONObject(raw)
            val labelsArr = obj.getJSONArray("labels")
            val valuesArr = obj.getJSONArray("values")
            val labels = List(labelsArr.length()) { idx -> labelsArr.getString(idx) }
            val values = List(valuesArr.length()) { idx -> valuesArr.getDouble(idx) }
            if (labels.isEmpty() || values.isEmpty()) return null
            RichBlock.ChartBlock(
                title = obj.optString("title", "Data Analysis Chart"),
                chartType = obj.optString("type", "bar").lowercase(),
                labels = labels,
                values = values.take(labels.size),
                unit = obj.optString("unit", "")
            )
        }.getOrNull()
    }
}
