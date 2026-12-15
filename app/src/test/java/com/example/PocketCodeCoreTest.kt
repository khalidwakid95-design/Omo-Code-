package com.example

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Undo
import androidx.compose.material.icons.outlined.*
import com.example.data.local.ShellTarget
import com.example.data.local.WorkspaceEntity
import com.example.data.workspace.GoogleFontsClient
import com.example.data.workspace.UbuntuManager
import com.example.data.workspace.WorkspaceFileManager
import com.example.domain.MarkdownParser
import com.example.domain.RichBlock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PocketCodeCoreTest {

    @Test
    fun parsesMarkdownTableAndCodeBlocks() {
        val md = """
            ## Analysis Report

            | Module | Tokens | Cost |
            |---|---:|---:|
            | Auth | 1200 | $0.01 |
            | Sync | 2400 | $0.03 |

            ```python
            print("hello pocketcode")
            ```
        """.trimIndent()

        val blocks = MarkdownParser.parse(md)
        assertTrue(blocks.any { it is RichBlock.Heading && it.text == "Analysis Report" })
        val table = blocks.filterIsInstance<RichBlock.TableBlock>().firstOrNull()
        assertNotNull(table)
        assertEquals(listOf("Module", "Tokens", "Cost"), table?.headers)
        assertEquals(2, table?.rows?.size)

        val code = blocks.filterIsInstance<RichBlock.CodeBlock>().firstOrNull()
        assertNotNull(code)
        assertEquals("python", code?.language)
        assertTrue(code?.code?.contains("hello pocketcode") == true)
    }

    @Test
    fun computesUnifiedDiffCleanly() {
        val diff = WorkspaceFileManager.computeUnifiedDiff(
            "hello.py",
            "print('old')\nprint('same')",
            "print('new')\nprint('same')"
        )
        assertTrue(diff.contains("--- a/hello.py"))
        assertTrue(diff.contains("+++ b/hello.py"))
        assertTrue(diff.contains("-print('old')"))
        assertTrue(diff.contains("+print('new')"))
    }

    @Test
    fun googleFontsSanitizesNamesAndParsesCss() {
        assertEquals("space_grotesk.ttf", GoogleFontsClient.sanitizeFontResName("Space Grotesk", 400))
        assertEquals("space_grotesk_bold.ttf", GoogleFontsClient.sanitizeFontResName("Space Grotesk", 700))
        assertEquals("jetbrains_mono_medium.ttf", GoogleFontsClient.sanitizeFontResName("JetBrains Mono", 500))

        val css = """
            @font-face {
              font-family: 'Space Grotesk';
              font-weight: 400;
              src: url(https://fonts.gstatic.com/s/spacegrotesk/v16/regular.ttf) format('truetype');
            }
            @font-face {
              font-family: 'Space Grotesk';
              font-weight: 700;
              src: url(https://fonts.gstatic.com/s/spacegrotesk/v16/bold.ttf) format('truetype');
            }
        """.trimIndent()
        val urls = GoogleFontsClient.extractTtfUrlsFromCss(css)
        assertEquals(2, urls.size)
        assertEquals(400 to "https://fonts.gstatic.com/s/spacegrotesk/v16/regular.ttf", urls[0])
        assertEquals(700 to "https://fonts.gstatic.com/s/spacegrotesk/v16/bold.ttf", urls[1])

        val validTtf = byteArrayOf(0x00, 0x01, 0x00, 0x00) + ByteArray(20)
        assertTrue(GoogleFontsClient.isValidTrueTypeBytes(validTtf))
        assertFalse(GoogleFontsClient.isValidTrueTypeBytes("<html>bad</html>".toByteArray()))
    }

    @Test
    fun parsesTarPaxRecordsAndDefaultsToBundledUbuntu() {
        val pax = "24 path=usr/lib/very_long_name\n19 size=12345\n"
        val parsed = UbuntuManager.parsePaxRecords(pax)
        assertEquals("usr/lib/very_long_name", parsed["path"])
        assertEquals("12345", parsed["size"])

        val ws = WorkspaceEntity(name = "demo", pathOrUri = "/tmp/demo")
        assertEquals(ShellTarget.UBUNTU_PROOT.name, ws.shellTarget)
    }

    @Test
    fun parsesDuckDuckGoLiteResultsWithUddgAndReorderedAttrs() {
        val html = """
            <table>
              <tr><td><a rel="nofollow" href="//duckduckgo.com/l/?uddg=https%3A%2F%2Ffonts.google.com%2Fspecimen%2FSpace%2BGrotesk&amp;rut=123" class='result-link'>Space Grotesk - Google Fonts</a></td></tr>
              <tr><td class='result-snippet'>Clean geometric sans font.</td></tr>
            </table>
        """.trimIndent()
        val parsed = com.example.data.workspace.WebSearchClient.parseDuckDuckGoLiteHtml(html)
        assertEquals(1, parsed.size)
        assertEquals("Space Grotesk - Google Fonts", parsed[0].title)
        assertEquals("https://fonts.google.com/specimen/Space+Grotesk", parsed[0].url)
        assertEquals("Clean geometric sans font.", parsed[0].snippet)
    }

    @Test
    fun parsesBingSearchResultsCleanly() {
        val html = """
            <ol id="b_results">
              <li class="b_algo">
                <h2><a href="https://kotlinlang.org/docs/home.html">Kotlin Docs</a></h2>
                <div class="b_caption"><p>Official Kotlin documentation.</p></div>
              </li>
            </ol>
        """.trimIndent()
        val parsed = com.example.data.workspace.WebSearchClient.parseBingHtml(html)
        assertEquals(1, parsed.size)
        assertEquals("Kotlin Docs", parsed[0].title)
        assertEquals("https://kotlinlang.org/docs/home.html", parsed[0].url)
        assertEquals("Official Kotlin documentation.", parsed[0].snippet)
    }

    @Test
    fun buildsModelsEndpointsAndRanksBestFreeModels() {
        val openRouterUrl = com.example.data.llm.MultiProviderLlmClient.buildModelsEndpointUrl(
            com.example.data.local.ProviderType.OPENROUTER,
            "https://openrouter.ai/api/v1/chat/completions",
            "sk-or-test"
        )
        assertEquals("https://openrouter.ai/api/v1/models", openRouterUrl)

        val geminiUrl = com.example.data.llm.MultiProviderLlmClient.buildModelsEndpointUrl(
            com.example.data.local.ProviderType.GEMINI,
            "https://generativelanguage.googleapis.com/v1beta",
            "AIzaTest"
        )
        assertEquals("https://generativelanguage.googleapis.com/v1beta/models?key=AIzaTest", geminiUrl)

        val anthropicUrl = com.example.data.llm.MultiProviderLlmClient.buildModelsEndpointUrl(
            com.example.data.local.ProviderType.ANTHROPIC,
            "https://api.anthropic.com/v1/messages",
            "sk-ant-test"
        )
        assertEquals("https://api.anthropic.com/v1/models", anthropicUrl)

        val orModels = listOf(
            com.example.data.llm.FetchedModelInfo(
                id = "openai/gpt-4o",
                displayName = "GPT-4o",
                isFree = false,
                contextLength = 128000,
                promptPricePer1M = 2.5,
                completionPricePer1M = 10.0
            ),
            com.example.data.llm.FetchedModelInfo(
                id = "meta-llama/llama-3.2-3b-instruct:free",
                displayName = "Llama 3.2 3B Free",
                isFree = true,
                contextLength = 131072,
                promptPricePer1M = 0.0,
                completionPricePer1M = 0.0
            ),
            com.example.data.llm.FetchedModelInfo(
                id = "qwen/qwen3-coder:free",
                displayName = "Qwen3 Coder Free",
                isFree = true,
                contextLength = 262144,
                promptPricePer1M = 0.0,
                completionPricePer1M = 0.0
            )
        )
        val bestOrFree = com.example.data.llm.MultiProviderLlmClient.rankBestFreeModel(
            com.example.data.local.ProviderType.OPENROUTER,
            orModels
        )
        assertEquals("qwen/qwen3-coder:free", bestOrFree?.id)

        val gemModels = listOf(
            com.example.data.llm.FetchedModelInfo(
                id = "gemini-2.5-flash-lite",
                displayName = "Gemini 2.5 Flash Lite",
                isFree = true,
                contextLength = 1_000_000
            ),
            com.example.data.llm.FetchedModelInfo(
                id = "gemini-2.5-flash",
                displayName = "Gemini 2.5 Flash",
                isFree = true,
                contextLength = 1_048_576
            )
        )
        val bestGemFree = com.example.data.llm.MultiProviderLlmClient.rankBestFreeModel(
            com.example.data.local.ProviderType.GEMINI,
            gemModels
        )
        assertEquals("gemini-2.5-flash", bestGemFree?.id)
    }

    @Test
    fun buildsAllBundledVectorIconsWithoutThrowing() {
        val icons = listOf(
            androidx.compose.material.icons.Icons.Outlined.AlternateEmail,
            androidx.compose.material.icons.Icons.Outlined.Architecture,
            androidx.compose.material.icons.Icons.Outlined.ArrowUpward,
            androidx.compose.material.icons.Icons.Outlined.AttachFile,
            androidx.compose.material.icons.Icons.Outlined.AutoAwesome,
            androidx.compose.material.icons.Icons.Outlined.BarChart,
            androidx.compose.material.icons.Icons.Outlined.Checklist,
            androidx.compose.material.icons.Icons.Outlined.Code,
            androidx.compose.material.icons.Icons.Outlined.ContentCopy,
            androidx.compose.material.icons.Icons.Outlined.CreateNewFolder,
            androidx.compose.material.icons.Icons.Outlined.DeleteOutline,
            androidx.compose.material.icons.Icons.Outlined.DeleteSweep,
            androidx.compose.material.icons.Icons.Outlined.Description,
            androidx.compose.material.icons.Icons.Outlined.DragHandle,
            androidx.compose.material.icons.Icons.Outlined.EditNote,
            androidx.compose.material.icons.Icons.Outlined.ErrorOutline,
            androidx.compose.material.icons.Icons.Outlined.ExpandLess,
            androidx.compose.material.icons.Icons.Outlined.ExpandMore,
            androidx.compose.material.icons.Icons.Outlined.Folder,
            androidx.compose.material.icons.Icons.Outlined.FolderOpen,
            androidx.compose.material.icons.Icons.Outlined.HelpOutline,
            androidx.compose.material.icons.Icons.Outlined.Key,
            androidx.compose.material.icons.Icons.Outlined.Language,
            androidx.compose.material.icons.Icons.Outlined.NetworkCheck,
            androidx.compose.material.icons.Icons.Outlined.NorthWest,
            androidx.compose.material.icons.Icons.Outlined.NoteAdd,
            androidx.compose.material.icons.Icons.Outlined.PushPin,
            androidx.compose.material.icons.Icons.Outlined.RadioButtonChecked,
            androidx.compose.material.icons.Icons.Outlined.RadioButtonUnchecked,
            androidx.compose.material.icons.Icons.Outlined.Save,
            androidx.compose.material.icons.Icons.Outlined.Shield,
            androidx.compose.material.icons.Icons.Outlined.Stop,
            androidx.compose.material.icons.Icons.Outlined.SwapHoriz,
            androidx.compose.material.icons.Icons.Outlined.TableChart,
            androidx.compose.material.icons.Icons.Outlined.Terminal,
            androidx.compose.material.icons.Icons.AutoMirrored.Outlined.Undo
        )
        assertEquals(36, icons.size)
        icons.forEach { icon ->
            assertTrue(icon.defaultWidth.value > 0f)
            assertTrue(icon.defaultHeight.value > 0f)
        }
    }

    @Test
    fun parsesMarkdownChecklistAndMultiRecordPax() {
        val md = """
            - [x] Install Ubuntu rootfs
            - [ ] Run python3 script
        """.trimIndent()
        val blocks = MarkdownParser.parse(md)
        assertTrue(blocks.isNotEmpty())

        val pax = "28 path=usr/bin/python3.12\n31 linkpath=usr/bin/python3\n"
        val parsed = UbuntuManager.parsePaxRecords(pax)
        assertEquals("usr/bin/python3.12", parsed["path"])
        assertEquals("usr/bin/python3", parsed["linkpath"])
    }

    @Test
    fun parsesContentRangeAndFormatsSizes() {
        assertEquals(29884416L, UbuntuManager.parseContentRangeTotalBytes("bytes 1048576-29884415/29884416"))
        assertEquals(29884416L, UbuntuManager.parseContentRangeTotalBytes("bytes */29884416"))
        assertEquals(null, UbuntuManager.parseContentRangeTotalBytes("bytes 0-100/*"))
        assertEquals("12.5 MB", UbuntuManager.formatMb((12.5 * 1024 * 1024).toLong()))
    }
}
