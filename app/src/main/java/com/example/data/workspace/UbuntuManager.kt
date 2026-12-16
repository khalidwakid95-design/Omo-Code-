package com.example.data.workspace

import android.content.Context
import android.os.Build
import android.system.Os
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import org.tukaani.xz.XZInputStream
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.util.Locale
import java.util.concurrent.TimeUnit
import java.util.zip.GZIPInputStream

enum class UbuntuSetupPhase {
    IDLE,
    DOWNLOADING,
    EXTRACTING,
    INSTALLING_TOOLS,
    READY,
    PAUSED_OR_FAILED
}

data class UbuntuSetupState(
    val isSettingUp: Boolean = false,
    val phase: UbuntuSetupPhase = UbuntuSetupPhase.IDLE,
    val downloadedBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val progressFraction: Float? = null,
    val statusMessage: String = "",
    val lastError: String? = null,
    val hasPartialDownload: Boolean = false
)

data class DownloadMeta(
    val url: String,
    val totalBytes: Long,
    val etag: String
)

class UbuntuManager(
    private val context: Context,
    baseClient: OkHttpClient = OkHttpClient()
) {

    private val downloadClient: OkHttpClient = baseClient.newBuilder()
        .connectTimeout(25, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    private val setupMutex: Mutex
        get() = SETUP_MUTEX

    @Volatile
    private var cancelRequested = false

    @Volatile
    private var activeCall: Call? = null

    @Volatile
    private var activeSetupProcess: Process? = null

    val rootfsDir: File
        get() = File(context.filesDir, "ubuntu_rootfs").let { f ->
            runCatching { f.canonicalFile }.getOrDefault(f)
        }

    private val downloadsDir: File
        get() = File(context.filesDir, "ubuntu_downloads").apply { mkdirs() }

    private val markerFile: File
        get() = File(rootfsDir, ".omo_ubuntu_v5")

    private val toolsReadyMarker: File
        get() = File(rootfsDir, ".omo_tools_ready")

    fun isArm64Device(): Boolean =
        Build.SUPPORTED_ABIS.any { it.contains("arm64", ignoreCase = true) }

    fun archSlug(): String = if (isArm64Device()) "arm64" else "armhf"

    fun assetCandidatesForDevice(): List<String> =
        if (isArm64Device()) listOf("ubuntu-arm64.tar.xz", "ubuntu-arm64.tar", "ubuntu-arm64.tar.gz")
        else listOf("ubuntu-armhf.tar.xz", "ubuntu-armhf.tar", "ubuntu-armhf.tar.gz")

    fun nativeDir(): File = File(context.applicationInfo.nativeLibraryDir).let { f ->
        runCatching { f.canonicalFile }.getOrDefault(f)
    }

    fun prootBinary(): File = File(nativeDir(), "libproot.so")

    fun isProotAvailable(): Boolean {
        val proot = prootBinary()
        val loader = File(nativeDir(), "libproot-loader.so")
        return proot.exists() && loader.exists()
    }

    fun isExtracted(): Boolean {
        return markerFile.exists() &&
            File(rootfsDir, "usr/bin/bash").exists() &&
            File(rootfsDir, "usr/bin/apt-get").exists() &&
            File(rootfsDir, "usr/bin/dpkg").exists() &&
            File(rootfsDir, "usr/local/bin/pkg").exists() &&
            File(rootfsDir, "etc/os-release").exists()
    }

    fun hasDeveloperTools(): Boolean {
        return File(rootfsDir, "usr/bin/python3").exists() &&
            File(rootfsDir, "usr/bin/curl").exists() &&
            File(rootfsDir, "usr/bin/nano").exists() &&
            File(rootfsDir, "usr/bin/unzip").exists()
    }

    fun isFullyReady(): Boolean = isExtracted() && (hasDeveloperTools() || toolsReadyMarker.exists())

    fun getPartialDownloadInfo(): Pair<Long, Long>? {
        val arch = archSlug()
        val part = File(downloadsDir, "ubuntu-base-$arch.tar.gz.part")
        if (!part.exists() || part.length() <= 0L) return null
        val meta = readDownloadMeta(File(downloadsDir, "ubuntu-base-$arch.tar.gz.meta"))
        return part.length() to (meta?.totalBytes ?: 0L)
    }

    fun cancelOngoingSetup() {
        cancelRequested = true
        runCatching { activeCall?.cancel() }
        runCatching { activeSetupProcess?.destroyForcibly() }
    }

    suspend fun resetRootfs(): Result<Unit> = withContext(Dispatchers.IO) {
        cancelOngoingSetup()
        setupMutex.withLock {
            runCatching {
                if (rootfsDir.exists()) {
                    rootfsDir.deleteRecursively()
                }
                val arch = archSlug()
                File(downloadsDir, "ubuntu-base-$arch.tar.gz").delete()
                File(downloadsDir, "ubuntu-base-$arch.tar.gz.part").delete()
                File(downloadsDir, "ubuntu-base-$arch.tar.gz.meta").delete()
                File(context.cacheDir, "ubuntu-base-$arch.tar.gz").delete()
                File(context.cacheDir, "ubuntu-base-$arch.tar.gz.part").delete()
                Unit
            }
        }
    }

    suspend fun ensureExtracted(
        onStateChange: ((UbuntuSetupState) -> Unit)? = null,
        onProgress: ((String) -> Unit)? = null
    ): Result<File> = withContext(Dispatchers.IO) {
        setupMutex.withLock {
            runCatching {
                cancelRequested = false
                if (!isExtracted()) {
                    val arch = archSlug()
                    val candidates = assetCandidatesForDevice()
                    val assetList = context.assets.list("")?.toSet().orEmpty()
                    val bundledAsset = candidates.firstOrNull { it in assetList }

                    if (rootfsDir.exists()) {
                        rootfsDir.deleteRecursively()
                    }
                    rootfsDir.mkdirs()

                    if (bundledAsset != null) {
                        val msg = "Extracting bundled Ubuntu 24.04 ($arch)..."
                        onProgress?.invoke(msg)
                        onStateChange?.invoke(
                            UbuntuSetupState(
                                isSettingUp = true,
                                phase = UbuntuSetupPhase.EXTRACTING,
                                statusMessage = msg
                            )
                        )
                        context.assets.open(bundledAsset).use { rawIn ->
                            extractCompressedTar(rawIn, rootfsDir, onStateChange, onProgress)
                        }
                    } else {
                        val archiveFile = ensureUbuntuBaseDownloaded(arch, onStateChange, onProgress)
                        val extractMsg = "Extracting official Ubuntu 24.04 ($arch)..."
                        onProgress?.invoke(extractMsg)
                        onStateChange?.invoke(
                            UbuntuSetupState(
                                isSettingUp = true,
                                phase = UbuntuSetupPhase.EXTRACTING,
                                progressFraction = null,
                                statusMessage = extractMsg
                            )
                        )
                        FileInputStream(archiveFile).use { rawIn ->
                            extractCompressedTar(rawIn, rootfsDir, onStateChange, onProgress)
                        }
                        configureBaseRootfs()
                        markerFile.writeText("ubuntu-24.04-v5-${Build.SUPPORTED_ABIS.firstOrNull().orEmpty()}")
                        // Free ~30 MB cache once verified extracted
                        archiveFile.delete()
                        File(downloadsDir, "ubuntu-base-$arch.tar.gz.meta").delete()
                    }

                    if (!markerFile.exists()) {
                        configureBaseRootfs()
                        markerFile.writeText("ubuntu-24.04-v5-${Build.SUPPORTED_ABIS.firstOrNull().orEmpty()}")
                    }
                }

                if (!hasDeveloperTools() && !toolsReadyMarker.exists()) {
                    installDeveloperToolsIfOnline(onStateChange, onProgress)
                }

                val readyMsg = if (hasDeveloperTools()) {
                    "Ubuntu 24.04 (apt, pkg, python3, curl, nano, unzip) ready."
                } else {
                    "Ubuntu 24.04 base ready. Run 'pkg update && pkg install python3 curl nano unzip' when online."
                }
                onStateChange?.invoke(
                    UbuntuSetupState(
                        isSettingUp = false,
                        phase = UbuntuSetupPhase.READY,
                        progressFraction = 1f,
                        statusMessage = readyMsg
                    )
                )
                rootfsDir
            }.onFailure { err ->
                val partial = getPartialDownloadInfo()
                val errMsg = err.message ?: "Setup interrupted"
                onStateChange?.invoke(
                    UbuntuSetupState(
                        isSettingUp = false,
                        phase = UbuntuSetupPhase.PAUSED_OR_FAILED,
                        downloadedBytes = partial?.first ?: 0L,
                        totalBytes = partial?.second ?: 0L,
                        progressFraction = partial?.let { (d, t) ->
                            if (t > 0L) (d.toFloat() / t.toFloat()).coerceIn(0f, 1f) else null
                        },
                        statusMessage = if (partial != null) {
                            "Paused at ${formatMb(partial.first)}${if (partial.second > 0) " / ${formatMb(partial.second)}" else ""} — tap Resume to continue"
                        } else {
                            "Setup paused: $errMsg"
                        },
                        lastError = errMsg,
                        hasPartialDownload = partial != null
                    )
                )
            }
        }
    }

    private fun extractCompressedTar(
        rawIn: InputStream,
        destDir: File,
        onStateChange: ((UbuntuSetupState) -> Unit)?,
        onProgress: ((String) -> Unit)?
    ) {
        val buffered = BufferedInputStream(rawIn, 64 * 1024)
        buffered.mark(8)
        val magic = ByteArray(6)
        val readMagic = buffered.read(magic)
        buffered.reset()
        val isXz = readMagic >= 6 &&
            magic[0] == 0xFD.toByte() &&
            magic[1] == 0x37.toByte() &&
            magic[2] == 0x7A.toByte() &&
            magic[3] == 0x58.toByte() &&
            magic[4] == 0x5A.toByte() &&
            magic[5] == 0x00.toByte()
        val isGzip = readMagic >= 2 &&
            magic[0] == 0x1F.toByte() &&
            magic[1] == 0x8B.toByte()
        val tarStream: InputStream = when {
            isXz -> XZInputStream(buffered)
            isGzip -> GZIPInputStream(buffered, 64 * 1024)
            else -> buffered
        }
        tarStream.use { ts ->
            extractTarStream(ts, destDir, onStateChange, onProgress)
        }
    }

    private fun ensureUbuntuBaseDownloaded(
        arch: String,
        onStateChange: ((UbuntuSetupState) -> Unit)?,
        onProgress: ((String) -> Unit)?
    ): File {
        val target = File(downloadsDir, "ubuntu-base-$arch.tar.gz")
        if (target.exists() && target.length() > 10_000_000L && isValidGzipFile(target)) {
            return target
        }
        target.delete()

        // Migrate any pre-existing partial download from cacheDir if present
        val legacyPart = File(context.cacheDir, "ubuntu-base-$arch.tar.gz.part")
        val part = File(downloadsDir, "ubuntu-base-$arch.tar.gz.part")
        val metaFile = File(downloadsDir, "ubuntu-base-$arch.tar.gz.meta")
        if (!part.exists() && legacyPart.exists() && legacyPart.length() > 0L) {
            runCatching {
                legacyPart.copyTo(part, overwrite = true)
                legacyPart.delete()
            }
        }

        val savedMeta = readDownloadMeta(metaFile)
        if (part.exists() && savedMeta != null && savedMeta.totalBytes > 10_000_000L &&
            part.length() == savedMeta.totalBytes && isValidGzipFile(part)
        ) {
            if (part.renameTo(target) || runCatching { part.copyTo(target, overwrite = true); part.delete(); true }.getOrDefault(false)) {
                return target
            }
        }

        val discovered = discoverUbuntuBaseUrls(arch)
        val candidateUrls = buildList {
            val savedUrl = savedMeta?.url?.takeIf { it.contains("-$arch.tar.gz") }
            if (savedUrl != null) add(savedUrl)
            discovered.forEach { if (it !in this) add(it) }
        }

        var lastErr: Throwable? = null
        for (url in candidateUrls) {
            if (cancelRequested || Thread.currentThread().isInterrupted) {
                error("Download paused by user at ${formatMb(part.length())}.")
            }

            val metaForUrl = savedMeta?.takeIf { it.url == url }
            val existingBytes = if (part.exists() && (savedMeta == null || savedMeta.url == url)) {
                part.length()
            } else {
                0L
            }

            try {
                if (existingBytes > 0L) {
                    val resumeMsg = "Resuming Ubuntu 24.04 ($arch) from ${formatMb(existingBytes)}" +
                        if ((metaForUrl?.totalBytes ?: 0L) > 0L) " / ${formatMb(metaForUrl!!.totalBytes)}..." else "..."
                    onProgress?.invoke(resumeMsg)
                    onStateChange?.invoke(
                        UbuntuSetupState(
                            isSettingUp = true,
                            phase = UbuntuSetupPhase.DOWNLOADING,
                            downloadedBytes = existingBytes,
                            totalBytes = metaForUrl?.totalBytes ?: 0L,
                            progressFraction = metaForUrl?.totalBytes?.takeIf { it > 0L }?.let {
                                (existingBytes.toFloat() / it.toFloat()).coerceIn(0f, 1f)
                            },
                            statusMessage = resumeMsg,
                            hasPartialDownload = true
                        )
                    )
                } else {
                    val startMsg = "Downloading Ubuntu 24.04 ($arch) from cdimage.ubuntu.com..."
                    onProgress?.invoke(startMsg)
                    onStateChange?.invoke(
                        UbuntuSetupState(
                            isSettingUp = true,
                            phase = UbuntuSetupPhase.DOWNLOADING,
                            statusMessage = startMsg
                        )
                    )
                }

                val reqBuilder = Request.Builder()
                    .url(url)
                    .header("User-Agent", "OmoCode/1.0 (Android)")
                if (existingBytes > 0L) {
                    reqBuilder.header("Range", "bytes=$existingBytes-")
                    if (!metaForUrl?.etag.isNullOrBlank()) {
                        reqBuilder.header("If-Range", metaForUrl!!.etag)
                    }
                }

                val call = downloadClient.newCall(reqBuilder.build())
                activeCall = call
                try {
                    call.execute().use { resp ->
                        if (resp.code == 416) {
                            val totalFromRange = parseContentRangeTotalBytes(resp.header("Content-Range"))
                            if (part.exists() && part.length() > 10_000_000L &&
                                (totalFromRange == null || part.length() >= totalFromRange) &&
                                isValidGzipFile(part)
                            ) {
                                promotePartToTarget(part, target)
                                metaFile.delete()
                                return target
                            }
                            part.delete()
                            metaFile.delete()
                            error("HTTP 416 range reset; retrying from 0 MB")
                        }

                        if (resp.code == 404 || resp.code == 410) {
                            if (savedMeta?.url == url) {
                                part.delete()
                                metaFile.delete()
                            }
                            error("HTTP ${resp.code} from $url")
                        }

                        if (!resp.isSuccessful && resp.code != 206) {
                            error("HTTP ${resp.code} from $url")
                        }

                        val body = resp.body ?: error("Empty response from $url")
                        val isPartial = resp.code == 206 && existingBytes > 0L
                        val bodyLen = body.contentLength()
                        val totalBytes = if (isPartial) {
                            parseContentRangeTotalBytes(resp.header("Content-Range"))
                                ?: metaForUrl?.totalBytes?.takeIf { it > 0L }
                                ?: if (bodyLen > 0L) existingBytes + bodyLen else 0L
                        } else {
                            if (bodyLen > 0L) bodyLen else 0L
                        }
                        val etag = resp.header("ETag").orEmpty().ifBlank { metaForUrl?.etag.orEmpty() }
                        writeDownloadMeta(metaFile, DownloadMeta(url = url, totalBytes = totalBytes, etag = etag))

                        var downloaded = if (isPartial) existingBytes else 0L
                        var bytesSinceFlush = 0L
                        var lastReportedStep = -1L
                        var lastReportTimeMs = 0L
                        val buf = ByteArray(32 * 1024)

                        FileOutputStream(part, isPartial).use { fos ->
                            try {
                                body.byteStream().use { inp ->
                                    while (true) {
                                        if (cancelRequested || Thread.currentThread().isInterrupted) {
                                            error("Download paused at ${formatMb(downloaded)}")
                                        }
                                        val n = inp.read(buf)
                                        if (n <= 0) break
                                        fos.write(buf, 0, n)
                                        downloaded += n
                                        bytesSinceFlush += n
                                        if (bytesSinceFlush >= 512 * 1024L) {
                                            fos.flush()
                                            bytesSinceFlush = 0L
                                        }

                                        val now = System.currentTimeMillis()
                                        val stepMb = downloaded / (2 * 1024 * 1024)
                                        val prevStepMb = (downloaded - n) / (2 * 1024 * 1024)
                                        if (stepMb > lastReportedStep || now - lastReportTimeMs >= 600L) {
                                            lastReportedStep = stepMb
                                            lastReportTimeMs = now
                                            val frac = if (totalBytes > 0L) {
                                                (downloaded.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
                                            } else null
                                            val pct = frac?.let { " (${(it * 100).toInt()}%)" }.orEmpty()
                                            val totalText = if (totalBytes > 0L) " / ${formatMb(totalBytes)}" else ""
                                            val progressText = "Downloading Ubuntu 24.04 ($arch): ${formatMb(downloaded)}$totalText$pct"
                                            onStateChange?.invoke(
                                                UbuntuSetupState(
                                                    isSettingUp = true,
                                                    phase = UbuntuSetupPhase.DOWNLOADING,
                                                    downloadedBytes = downloaded,
                                                    totalBytes = totalBytes,
                                                    progressFraction = frac,
                                                    statusMessage = progressText,
                                                    hasPartialDownload = true
                                                )
                                            )
                                            if (downloaded == existingBytes + n || stepMb > prevStepMb) {
                                                onProgress?.invoke(progressText)
                                            }
                                        }
                                    }
                                }
                            } finally {
                                runCatching { fos.flush() }
                            }
                        }

                        if (totalBytes > 0L && downloaded < totalBytes) {
                            error("Download paused at ${formatMb(downloaded)} / ${formatMb(totalBytes)}")
                        }
                    }
                } finally {
                    activeCall = null
                }

                if (part.length() < 10_000_000L || !isValidGzipFile(part)) {
                    part.delete()
                    metaFile.delete()
                    error("Corrupt archive from $url")
                }

                promotePartToTarget(part, target)
                metaFile.delete()
                onProgress?.invoke("Downloaded Ubuntu 24.04 ($arch) (${formatMb(target.length())}).")
                return target
            } catch (t: Throwable) {
                lastErr = t
                // CRITICAL: Preserve .part and .meta on network drop/timeout/pause so next attempt resumes!
                if (cancelRequested || Thread.currentThread().isInterrupted) {
                    throw IllegalStateException(
                        "Download paused at ${formatMb(part.length())}. Tap Resume to continue.",
                        t
                    )
                }
                if (savedMeta?.url == url && part.exists() && part.length() > 0L) {
                    // Don't switch to another release URL and wipe user's partial download on a transient network drop!
                    break
                }
            }
        }

        val savedSize = if (part.exists() && part.length() > 0L) {
            " Saved ${formatMb(part.length())} so next attempt resumes from here."
        } else {
            ""
        }
        throw IllegalStateException(
            "Download interrupted (${lastErr?.message ?: "network error"}).$savedSize"
        )
    }

    private fun promotePartToTarget(part: File, target: File) {
        if (target.exists()) target.delete()
        if (!part.renameTo(target)) {
            part.copyTo(target, overwrite = true)
            part.delete()
        }
    }

    private fun discoverUbuntuBaseUrls(arch: String): List<String> {
        // Prebuilt Ubuntu 24.04 runtime with Node 24 + OpenCode v2 + Kilo Code CLI
        // (Dockerfile: docker/rootfs/Dockerfile, published by .github/workflows/rootfs.yml).
        val prebuilt = if (arch == "arm64") {
            listOf(
                "https://github.com/khalidwakid95-design/Omo-Code-/releases/download/rootfs-latest/rootfs-arm64.tar.gz"
            )
        } else {
            emptyList()
        }
        val baseDir = "https://cdimage.ubuntu.com/ubuntu-base/releases/24.04/release/"
        val fallback = listOf(
            "${baseDir}ubuntu-base-24.04.5-base-$arch.tar.gz",
            "${baseDir}ubuntu-base-24.04.4-base-$arch.tar.gz",
            "${baseDir}ubuntu-base-24.04.3-base-$arch.tar.gz"
        )
        val official = runCatching {
            val req = Request.Builder()
                .url(baseDir)
                .header("User-Agent", "OmoCode/1.0 (Android)")
                .build()
            downloadClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return fallback
                val html = resp.body?.string().orEmpty()
                val regex = Regex("ubuntu-base-24\\.04(?:\\.\\d+)?-base-$arch\\.tar\\.gz")
                val found = regex.findAll(html).map { baseDir + it.value }.distinct().toList().sortedDescending()
                if (found.isNotEmpty()) (found + fallback).distinct() else fallback
            }
        }.getOrDefault(fallback)
        return (prebuilt + official).distinct()
    }

    private fun isValidGzipFile(file: File): Boolean = runCatching {
        FileInputStream(file).use { fis ->
            val hdr = ByteArray(2)
            fis.read(hdr) == 2 && hdr[0] == 0x1F.toByte() && hdr[1] == 0x8B.toByte()
        }
    }.getOrDefault(false)

    private fun configureBaseRootfs() {
        listOf(
            "",
            "root",
            "workspace",
            "etc",
            "etc/apt",
            "etc/apt/apt.conf.d",
            "usr",
            "usr/bin",
            "usr/local",
            "usr/local/bin",
            "var",
            "var/lib",
            "var/lib/apt",
            "var/lib/apt/lists",
            "var/lib/apt/lists/partial",
            "var/cache",
            "var/cache/apt",
            "var/cache/apt/archives",
            "var/cache/apt/archives/partial"
        ).forEach { rel ->
            val dir = if (rel.isEmpty()) rootfsDir else File(rootfsDir, rel)
            dir.mkdirs()
            runCatching { Os.chmod(dir.canonicalPath, 493) } // 0755
        }
        listOf("tmp", "dev/shm", "var/tmp").forEach { rel ->
            val dir = File(rootfsDir, rel)
            dir.mkdirs()
            runCatching { Os.chmod(dir.canonicalPath, 1023) } // 01777
        }

        val resolv = File(rootfsDir, "etc/resolv.conf")
        resolv.writeText("nameserver 8.8.8.8\nnameserver 1.1.1.1\n")

        val aptConf = File(rootfsDir, "etc/apt/apt.conf.d/99omo-proot")
        aptConf.writeText(
            """
            APT::Sandbox::User "root";
            Acquire::Retries "5";
            Acquire::http::Pipeline-Depth "0";
            DPkg::Options {
              "--force-confdef";
              "--force-confold";
            };
            """.trimIndent() + "\n"
        )

        val pkgScript = File(rootfsDir, "usr/local/bin/pkg")
        pkgScript.writeText(
            """
            #!/usr/bin/env bash
            set -e
            cmd="${'$'}{1:-help}"
            shift || true
            case "${'$'}cmd" in
              update|up)
                apt-get update "${'$'}@"
                ;;
              upgrade)
                DEBIAN_FRONTEND=noninteractive apt-get update && DEBIAN_FRONTEND=noninteractive apt-get upgrade -y "${'$'}@"
                ;;
              install|add|i)
                DEBIAN_FRONTEND=noninteractive apt-get install -y "${'$'}@"
                ;;
              remove|uninstall|rm)
                DEBIAN_FRONTEND=noninteractive apt-get remove -y "${'$'}@"
                ;;
              search|s)
                apt-cache search "${'$'}@"
                ;;
              show|info)
                apt-cache show "${'$'}@"
                ;;
              list-installed|list)
                dpkg-query -W -f='${'$'}{Package}\t${'$'}{Version}\n'
                ;;
              *)
                echo "Ubuntu 24.04 pkg helper (powered by apt-get):"
                echo "  pkg update | pkg upgrade | pkg install <pkg> | pkg remove <pkg> | pkg search <q> | pkg list"
                ;;
            esac
            """.trimIndent() + "\n"
        )
        pkgScript.setExecutable(true, false)
        runCatching { Os.chmod(pkgScript.canonicalPath, 493) }

        listOf(
            "usr/bin/bash",
            "usr/bin/sh",
            "usr/bin/dash",
            "usr/bin/env",
            "usr/bin/python3.12",
            "usr/bin/python3",
            "usr/bin/apt",
            "usr/bin/apt-get",
            "usr/bin/apt-cache",
            "usr/bin/dpkg",
            "usr/bin/curl",
            "usr/bin/nano",
            "usr/bin/unzip",
            "usr/local/bin/pkg"
        ).forEach { rel ->
            val f = File(rootfsDir, rel)
            if (f.exists() && f.isFile) {
                f.setExecutable(true, false)
                runCatching { Os.chmod(f.canonicalPath, 493) }
            }
        }
    }

    private fun installDeveloperToolsIfOnline(
        onStateChange: ((UbuntuSetupState) -> Unit)?,
        onProgress: ((String) -> Unit)?
    ) {
        if (!isProotAvailable() || cancelRequested) return
        val intro = "Installing Python 3, curl, nano, unzip & SSL certificates inside Ubuntu 24.04..."
        onProgress?.invoke(intro)
        onStateChange?.invoke(
            UbuntuSetupState(
                isSettingUp = true,
                phase = UbuntuSetupPhase.INSTALLING_TOOLS,
                progressFraction = null,
                statusMessage = intro
            )
        )
        val bindDir = File(rootfsDir, "workspace").apply { mkdirs() }
        val cmd = """
            export DEBIAN_FRONTEND=noninteractive
            dpkg --configure -a || true
            apt-get update -qq && apt-get install -y --no-install-recommends python3 curl nano unzip ca-certificates
            if [ -x /usr/bin/python3 ] && [ ! -e /usr/bin/python ]; then ln -sf python3 /usr/bin/python; fi
        """.trimIndent()

        runCatching {
            val pb = buildProotProcessBuilder(
                wrappedBashCommand = cmd,
                workspaceBindDir = bindDir,
                guestCwd = "/workspace",
                sessionEnv = emptyMap()
            )
            pb.redirectErrorStream(true)
            val proc = pb.start()
            activeSetupProcess = proc
            val readerThread = Thread {
                proc.inputStream.bufferedReader().forEachLine { line ->
                    if (line.isNotBlank()) {
                        val trimmedLine = line.take(120)
                        onProgress?.invoke(trimmedLine)
                        onStateChange?.invoke(
                            UbuntuSetupState(
                                isSettingUp = true,
                                phase = UbuntuSetupPhase.INSTALLING_TOOLS,
                                progressFraction = null,
                                statusMessage = trimmedLine
                            )
                        )
                    }
                }
            }
            readerThread.start()
            val finished = proc.waitFor(240, TimeUnit.SECONDS)
            if (!finished) {
                proc.destroyForcibly()
            }
            activeSetupProcess = null
            readerThread.join(1000)
            if (finished && proc.exitValue() == 0 && File(rootfsDir, "usr/bin/python3").exists()) {
                toolsReadyMarker.writeText("ok")
                onProgress?.invoke("Ubuntu 24.04 (apt, pkg, python3, curl, nano, unzip) ready.")
            } else {
                error("Package installation interrupted (cached .deb packages kept for resume).")
            }
        }.onFailure { err ->
            activeSetupProcess = null
            throw err
        }
    }

    fun buildProotProcessBuilder(
        wrappedBashCommand: String,
        workspaceBindDir: File,
        guestCwd: String,
        sessionEnv: Map<String, String>
    ): ProcessBuilder {
        val native = nativeDir()
        val proot = prootBinary()
        val loader = File(native, "libproot-loader.so")
        val loader32 = File(native, "libproot-loader32.so")
        val canonicalRootfs = rootfsDir
        val canonicalBind = workspaceBindDir.apply { mkdirs() }.let { f ->
            runCatching { f.canonicalFile }.getOrDefault(f)
        }
        val tmpDir = File(context.cacheDir, "proot_tmp").apply { mkdirs() }.let { f ->
            runCatching { f.canonicalFile }.getOrDefault(f)
        }
        val shmDir = File(canonicalRootfs, "dev/shm").apply { mkdirs() }.let { f ->
            runCatching { f.canonicalFile }.getOrDefault(f)
        }

        proot.setExecutable(true, false)
        if (loader.exists()) loader.setExecutable(true, false)
        if (loader32.exists()) loader32.setExecutable(true, false)

        val safeGuestCwd = guestCwd.ifBlank { "/workspace" }
        val args = mutableListOf(
            proot.absolutePath,
            "-0",
            "--link2symlink",
            "-L",
            "--kill-on-exit",
            "-r", canonicalRootfs.absolutePath,
            "-b", "/dev",
            "-b", "/proc",
            "-b", "/sys",
            "-b", "${shmDir.absolutePath}:/dev/shm",
            "-b", "${tmpDir.absolutePath}:/tmp",
            "-b", "${canonicalBind.absolutePath}:/workspace",
            "-w", safeGuestCwd,
            "/usr/bin/env", "-i",
            "HOME=/root",
            "USER=root",
            "TERM=xterm-256color",
            "LANG=C.UTF-8",
            "LC_ALL=C.UTF-8",
            "DEBIAN_FRONTEND=noninteractive",
            "SSL_CERT_FILE=/etc/ssl/certs/ca-certificates.crt",
            "CURL_CA_BUNDLE=/etc/ssl/certs/ca-certificates.crt",
            "PYTHONIOENCODING=utf-8",
            "PYTHONDONTWRITEBYTECODE=1",
            "PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin"
        )
        sessionEnv.forEach { (k, v) ->
            if (k.matches(Regex("[A-Za-z_][A-Za-z0-9_]*"))) {
                args += "$k=$v"
            }
        }
        args += listOf("/bin/bash", "-c", wrappedBashCommand)

        return ProcessBuilder(args).apply {
            directory(canonicalBind)
            val env = environment()
            env["LD_LIBRARY_PATH"] = native.absolutePath
            env["PROOT_TMP_DIR"] = tmpDir.absolutePath
            env["PROOT_NO_SECCOMP"] = "1"
            if (loader.exists()) env["PROOT_LOADER"] = loader.absolutePath
            if (loader32.exists()) env["PROOT_LOADER_32"] = loader32.absolutePath
        }
    }

    private fun extractTarStream(
        input: InputStream,
        destRoot: File,
        onStateChange: ((UbuntuSetupState) -> Unit)?,
        onProgress: ((String) -> Unit)?
    ) {
        val header = ByteArray(512)
        val buffer = ByteArray(32 * 1024)
        var paxPath: String? = null
        var paxLink: String? = null
        var paxSize: Long? = null
        var gnuLongName: String? = null
        var gnuLongLink: String? = null
        val pendingHardlinks = mutableListOf<Triple<File, File, Int>>()
        var entryCount = 0

        while (true) {
            if (cancelRequested || Thread.currentThread().isInterrupted) {
                error("Extraction interrupted.")
            }
            val read = readExact(input, header, 512)
            if (read <= 0 || isAllZero(header)) break
            if (read < 512) break

            val rawName = readAsciiString(header, 0, 100)
            val prefix = readAsciiString(header, 345, 155)
            val ustarName = if (prefix.isNotEmpty()) "$prefix/$rawName" else rawName
            val mode = parseOctal(header, 100, 8).toInt()
            val size = parseSize(header, 124, 12)
            val typeFlag = header[156].toInt().toChar()
            val rawLink = readAsciiString(header, 157, 100)

            when (typeFlag) {
                'x' -> {
                    val data = readExactBytes(input, size)
                    skipPadding(input, size)
                    val parsed = parsePaxRecords(data.toString(Charsets.UTF_8))
                    paxPath = parsed["path"]
                    paxLink = parsed["linkpath"]
                    paxSize = parsed["size"]?.toLongOrNull()
                    continue
                }
                'g' -> {
                    skipFully(input, size)
                    skipPadding(input, size)
                    continue
                }
                'L' -> {
                    val data = readExactBytes(input, size)
                    skipPadding(input, size)
                    gnuLongName = data.toString(Charsets.UTF_8).trimEnd('\u0000')
                    continue
                }
                'K' -> {
                    val data = readExactBytes(input, size)
                    skipPadding(input, size)
                    gnuLongLink = data.toString(Charsets.UTF_8).trimEnd('\u0000')
                    continue
                }
            }

            val entryName = (paxPath ?: gnuLongName ?: ustarName)
            val linkTarget = (paxLink ?: gnuLongLink ?: rawLink)
            val effectiveSize = paxSize ?: size

            paxPath = null
            paxLink = null
            paxSize = null
            gnuLongName = null
            gnuLongLink = null

            val cleanPath = sanitizeTarPath(entryName)
            if (cleanPath == null) {
                skipFully(input, effectiveSize)
                skipPadding(input, effectiveSize)
                continue
            }

            entryCount++
            if (entryCount % 1000 == 0) {
                val extractMsg = "Extracting Ubuntu packages ($entryCount files)..."
                onProgress?.invoke(extractMsg)
                onStateChange?.invoke(
                    UbuntuSetupState(
                        isSettingUp = true,
                        phase = UbuntuSetupPhase.EXTRACTING,
                        progressFraction = null,
                        statusMessage = extractMsg
                    )
                )
            }

            val target = File(destRoot, cleanPath)
            when (typeFlag) {
                '5' -> {
                    if (!target.exists()) target.mkdirs()
                    if (mode > 0) runCatching { Os.chmod(target.absolutePath, mode and 0xFFF) }
                    skipFully(input, effectiveSize)
                    skipPadding(input, effectiveSize)
                }
                '2' -> {
                    skipFully(input, effectiveSize)
                    skipPadding(input, effectiveSize)
                    target.parentFile?.mkdirs()
                    deleteIfExistsOrSymlink(target)
                    runCatching { Os.symlink(linkTarget, target.absolutePath) }
                }
                '1' -> {
                    skipFully(input, effectiveSize)
                    skipPadding(input, effectiveSize)
                    val cleanLink = sanitizeTarPath(linkTarget)
                    if (cleanLink != null) {
                        val src = File(destRoot, cleanLink)
                        target.parentFile?.mkdirs()
                        if (src.exists()) {
                            deleteIfExistsOrSymlink(target)
                            runCatching { Os.link(src.absolutePath, target.absolutePath) }.onFailure {
                                src.copyTo(target, overwrite = true)
                            }
                        } else {
                            pendingHardlinks += Triple(target, src, mode)
                        }
                    }
                }
                '0', '\u0000' -> {
                    target.parentFile?.mkdirs()
                    deleteIfExistsOrSymlink(target)
                    FileOutputStream(target).use { fos ->
                        var remaining = effectiveSize
                        while (remaining > 0) {
                            val toRead = minOf(remaining, buffer.size.toLong()).toInt()
                            val n = input.read(buffer, 0, toRead)
                            if (n <= 0) break
                            fos.write(buffer, 0, n)
                            remaining -= n
                        }
                    }
                    skipPadding(input, effectiveSize)
                    val perms = if (mode > 0) (mode and 0xFFF) else 420
                    runCatching { Os.chmod(target.absolutePath, perms) }
                    if ((perms and 73) != 0) {
                        target.setExecutable(true, false)
                    }
                }
                else -> {
                    skipFully(input, effectiveSize)
                    skipPadding(input, effectiveSize)
                }
            }
        }

        for ((linkFile, srcFile, mode) in pendingHardlinks) {
            if (srcFile.exists()) {
                linkFile.parentFile?.mkdirs()
                deleteIfExistsOrSymlink(linkFile)
                runCatching { Os.link(srcFile.absolutePath, linkFile.absolutePath) }.onFailure {
                    srcFile.copyTo(linkFile, overwrite = true)
                    if (mode > 0) runCatching { Os.chmod(linkFile.absolutePath, mode and 0xFFF) }
                }
            }
        }
    }

    private fun deleteIfExistsOrSymlink(file: File) {
        if (file.exists()) {
            file.deleteRecursively()
        } else {
            runCatching { Os.remove(file.absolutePath) }
        }
    }

    private fun sanitizeTarPath(raw: String): String? {
        val trimmed = raw.trim().trimStart('/').removePrefix("./")
        if (trimmed.isEmpty() || trimmed == ".") return null
        val parts = trimmed.split('/').filter { it.isNotEmpty() && it != "." }
        if (parts.isEmpty() || parts.any { it == ".." }) return null
        return parts.joinToString("/")
    }

    private fun readExact(input: InputStream, buf: ByteArray, len: Int): Int {
        var total = 0
        while (total < len) {
            val n = input.read(buf, total, len - total)
            if (n < 0) return total
            total += n
        }
        return total
    }

    private fun readExactBytes(input: InputStream, size: Long): ByteArray {
        val len = size.coerceAtLeast(0L).toInt()
        val out = ByteArray(len)
        readExact(input, out, len)
        return out
    }

    private fun skipFully(input: InputStream, bytes: Long) {
        var rem = bytes
        val dump = ByteArray(8192)
        while (rem > 0) {
            val n = input.read(dump, 0, minOf(rem, dump.size.toLong()).toInt())
            if (n <= 0) break
            rem -= n
        }
    }

    private fun skipPadding(input: InputStream, size: Long) {
        val mod = (size % 512L).toInt()
        if (mod != 0) {
            skipFully(input, (512 - mod).toLong())
        }
    }

    private fun isAllZero(buf: ByteArray): Boolean = buf.all { it == 0.toByte() }

    private fun readAsciiString(buf: ByteArray, offset: Int, len: Int): String {
        var end = offset
        val limit = (offset + len).coerceAtMost(buf.size)
        while (end < limit && buf[end] != 0.toByte()) end++
        return String(buf, offset, end - offset, Charsets.UTF_8)
    }

    private fun parseOctal(buf: ByteArray, offset: Int, len: Int): Long {
        val s = readAsciiString(buf, offset, len).trim()
        if (s.isEmpty()) return 0L
        return s.toLongOrNull(8) ?: 0L
    }

    private fun parseSize(buf: ByteArray, offset: Int, len: Int): Long {
        if (offset < buf.size && (buf[offset].toInt() and 0x80) != 0) {
            var res = (buf[offset].toInt() and 0x7F).toLong()
            for (i in 1 until len) {
                res = (res shl 8) or (buf[offset + i].toInt() and 0xFF).toLong()
            }
            return res
        }
        return parseOctal(buf, offset, len)
    }

    private fun readDownloadMeta(metaFile: File): DownloadMeta? = runCatching {
        if (!metaFile.exists()) return null
        val lines = metaFile.readLines()
        if (lines.isEmpty() || lines[0].isBlank()) return null
        DownloadMeta(
            url = lines[0].trim(),
            totalBytes = lines.getOrNull(1)?.trim()?.toLongOrNull() ?: 0L,
            etag = lines.getOrNull(2)?.trim().orEmpty()
        )
    }.getOrNull()

    private fun writeDownloadMeta(metaFile: File, meta: DownloadMeta) {
        runCatching {
            metaFile.writeText("${meta.url}\n${meta.totalBytes}\n${meta.etag}\n")
        }
    }

    companion object {
        // Shared across UbuntuManager instances (ViewModel terminal, IdeService, etc.)
        // so a rootfs download/extraction never runs twice concurrently.
        private val SETUP_MUTEX = Mutex()

        fun formatMb(bytes: Long): String {
            val mb = bytes.coerceAtLeast(0L) / (1024.0 * 1024.0)
            return String.format(Locale.US, "%.1f MB", mb)
        }

        fun parseContentRangeTotalBytes(headerValue: String?): Long? {
            if (headerValue.isNullOrBlank()) return null
            val match = Regex("bytes\\s+(?:\\d+-\\d+|\\*)/(\\d+)").find(headerValue.trim()) ?: return null
            return match.groupValues[1].toLongOrNull()?.takeIf { it > 0L }
        }

        fun parsePaxRecords(text: String): Map<String, String> {
            val map = mutableMapOf<String, String>()
            var idx = 0
            while (idx < text.length) {
                val spaceIdx = text.indexOf(' ', idx)
                if (spaceIdx <= idx) break
                val newlineIdx = text.indexOf('\n', spaceIdx)
                val recordEnd = if (newlineIdx < 0) text.length else newlineIdx
                val kv = text.substring(spaceIdx + 1, recordEnd)
                val eqIdx = kv.indexOf('=')
                if (eqIdx > 0) {
                    map[kv.substring(0, eqIdx)] = kv.substring(eqIdx + 1)
                }
                idx = recordEnd + 1
            }
            return map
        }
    }
}
