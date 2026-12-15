package com.example.data.workspace

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.URLEncoder

data class DownloadedFontAsset(
    val familyName: String,
    val weight: Int,
    val fileName: String,
    val bytes: ByteArray
)

class GoogleFontsClient(private val client: OkHttpClient) {

    suspend fun downloadFonts(
        familyName: String,
        weights: List<Int> = listOf(400, 700)
    ): Result<List<DownloadedFontAsset>> = withContext(Dispatchers.IO) {
        runCatching {
            val cleanFamily = familyName.trim()
            require(cleanFamily.isNotBlank()) { "Font family name cannot be empty." }

            val distinctWeights = weights.filter { it in 100..900 }.distinct().sorted()
                .ifEmpty { listOf(400, 700) }
            val encodedFamily = URLEncoder.encode(cleanFamily, "UTF-8")
            val cssUrl = "https://fonts.googleapis.com/css2?family=$encodedFamily:wght@${distinctWeights.joinToString(";")}"

            // Apache-HttpClient User-Agent causes Google Fonts CSS2 to return direct TrueType (.ttf) URLs
            val cssReq = Request.Builder()
                .url(cssUrl)
                .header("User-Agent", "Apache-HttpClient/4.5")
                .get()
                .build()

            val cssBody = client.newCall(cssReq).execute().use { resp ->
                if (!resp.isSuccessful) {
                    error("Google Fonts returned HTTP ${resp.code} for '$cleanFamily'. Verify exact font family name.")
                }
                resp.body?.string().orEmpty()
            }

            val parsedUrls = extractTtfUrlsFromCss(cssBody)
            if (parsedUrls.isEmpty()) {
                error("No .ttf URLs found for '$cleanFamily' weights ${distinctWeights.joinToString(",")}.")
            }

            val downloaded = mutableListOf<DownloadedFontAsset>()
            for ((weight, fontUrl) in parsedUrls) {
                val binReq = Request.Builder().url(fontUrl).get().build()
                val bytes = client.newCall(binReq).execute().use { resp ->
                    if (!resp.isSuccessful) error("Failed downloading $fontUrl (HTTP ${resp.code})")
                    resp.body?.bytes() ?: error("Empty font response for $fontUrl")
                }
                require(isValidTrueTypeBytes(bytes)) {
                    "Downloaded file from $fontUrl is not a valid TrueType/OpenType font."
                }
                downloaded += DownloadedFontAsset(
                    familyName = cleanFamily,
                    weight = weight,
                    fileName = sanitizeFontResName(cleanFamily, weight),
                    bytes = bytes
                )
            }
            downloaded
        }
    }

    companion object {
        fun sanitizeFontResName(familyName: String, weight: Int): String {
            val base = familyName.lowercase()
                .replace(Regex("[^a-z0-9]+"), "_")
                .trim('_')
                .ifBlank { "custom_font" }
            val weightSuffix = when (weight) {
                100 -> "_thin"
                200 -> "_extralight"
                300 -> "_light"
                400 -> ""
                500 -> "_medium"
                600 -> "_semibold"
                700 -> "_bold"
                800 -> "_extrabold"
                900 -> "_black"
                else -> "_w$weight"
            }
            return "$base$weightSuffix.ttf"
        }

        fun extractTtfUrlsFromCss(css: String): List<Pair<Int, String>> {
            val blockRegex = Regex("""@font-face\s*\{([^}]*)\}""")
            val weightRegex = Regex("""font-weight:\s*(\d+)""")
            val urlRegex = Regex("""url\((https://fonts\.gstatic\.com/[^)\s]+\.(?:ttf|otf))\)""")
            val seenWeights = mutableSetOf<Int>()
            val result = mutableListOf<Pair<Int, String>>()

            for (match in blockRegex.findAll(css)) {
                val block = match.groupValues[1]
                val w = weightRegex.find(block)?.groupValues?.get(1)?.toIntOrNull() ?: 400
                val url = urlRegex.find(block)?.groupValues?.get(1) ?: continue
                if (seenWeights.add(w)) {
                    result += w to url
                }
            }
            return result
        }

        fun isValidTrueTypeBytes(bytes: ByteArray): Boolean {
            if (bytes.size < 16) return false
            val b0 = bytes[0].toInt() and 0xFF
            val b1 = bytes[1].toInt() and 0xFF
            val b2 = bytes[2].toInt() and 0xFF
            val b3 = bytes[3].toInt() and 0xFF
            val isSfnt = b0 == 0x00 && b1 == 0x01 && b2 == 0x00 && b3 == 0x00
            val tag = String(bytes, 0, 4, Charsets.US_ASCII)
            return isSfnt || tag == "OTTO" || tag == "ttcf" || tag == "true"
        }
    }
}
