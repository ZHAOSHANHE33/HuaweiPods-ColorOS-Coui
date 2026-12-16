package moe.chenxy.huaweipods.update

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.SystemClock
import android.provider.Settings
import androidx.core.content.FileProvider
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

sealed interface UpdateDownloadState {
    data object Idle : UpdateDownloadState

    data class Downloading(
        val downloadedBytes: Long,
        val totalBytes: Long,
        /** 当前下载源（镜像名或「GitHub 直连」）。 */
        val source: String = "",
        /** 本次是否从上次中断的 `.part` 接着下。 */
        val resumed: Boolean = false,
    ) : UpdateDownloadState

    data class Downloaded(
        val file: File,
        val needsPermission: Boolean = false,
    ) : UpdateDownloadState

    data class Failed(val message: String) : UpdateDownloadState
}

enum class InstallLaunchResult {
    LAUNCHED,
    NEEDS_INSTALL_PERMISSION,
    FAILED,
}

/**
 * 应用内自更新下载器（多源加速逻辑移植自 LumaGA）：
 * 先并发探测各加速镜像与官方直连的吞吐并排序，从最快的源开始下载；
 * 中途速度低于阈值或连接中断就自动换下一个源，已下载字节保留在 `.part` 里用 Range 续传；
 * 下载完成后校验 APK 包头与包名，再交给系统安装器。
 */
object AppUpdateInstaller {
    private const val UPDATES_DIR_NAME = "updates"
    private const val CONNECT_TIMEOUT_MS = 15_000
    private const val READ_TIMEOUT_MS = 30_000
    private const val PROBE_TIMEOUT_MS = 6_000
    private const val MAX_REDIRECTS = 5
    private const val MAX_APK_BYTES = 128L * 1024L * 1024L
    private const val PROGRESS_MIN_BYTES = 64L * 1024L
    private const val PROGRESS_MIN_INTERVAL_MS = 100L
    private const val SPEED_WINDOW_MS = 8_000L

    private val SAFE_FILE_NAME_REGEX = Regex("[^A-Za-z0-9._-]")
    private val REDIRECT_STATUS_CODES = setOf(
        HttpURLConnection.HTTP_MOVED_PERM,
        HttpURLConnection.HTTP_MOVED_TEMP,
        HttpURLConnection.HTTP_SEE_OTHER,
        307,
        308,
    )

    suspend fun downloadReleaseApk(
        context: Context,
        release: GitHubRelease,
        currentVersionName: String,
        onProgress: (downloaded: Long, total: Long, source: String, resumed: Boolean) -> Unit,
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val initialUrl = release.apkDownloadUrl?.trim().orEmpty()
            require(GitHubReleaseChecker.isTrustedApkDownloadUrl(initialUrl)) {
                "Untrusted APK download URL"
            }

            val updatesDir = File(context.cacheDir, UPDATES_DIR_NAME).apply {
                if (!exists()) mkdirs()
            }
            val safeName = sanitizeApkFileName(
                release.apkAssetName ?: "HuaweiPods-ColorOS-${release.versionName}-release.apk",
            )
            val targetFile = File(updatesDir, safeName)
            val partFile = File(updatesDir, "$safeName.part")
            val expectedBytes = release.apkSizeBytes.coerceAtLeast(0L)
            val userAgent = "HuaweiPods/${currentVersionName.ifBlank { "unknown" }}"

            // 上次已经完整下载但还没安装：直接复用，不再走网络。
            if (isComplete(partFile, expectedBytes)) {
                finalizePart(partFile, targetFile, updatesDir)
                validateOrDelete(targetFile, context)
                return@runCatching targetFile
            }
            // 残留分片大小异常（比预期还大）：丢掉重下。
            if (partFile.exists() && expectedBytes > 0L && partFile.length() > expectedBytes) {
                partFile.delete()
            }

            val report: suspend (Long, Long, String, Boolean) -> Unit = { downloaded, total, source, resumed ->
                withContext(Dispatchers.Main) {
                    onProgress(downloaded, total, source, resumed)
                }
            }

            val sources = rankSources(UpdateSources.forApkUrl(initialUrl), userAgent)
            var lastError: Throwable? = null
            for (source in sources) {
                val startAt = if (partFile.exists()) partFile.length() else 0L
                report(startAt, expectedBytes, source.label, startAt > 0L)
                when (
                    val outcome = trySource(
                        source = source,
                        partFile = partFile,
                        startAt = startAt,
                        expectedBytes = expectedBytes,
                        userAgent = userAgent,
                        report = report,
                    )
                ) {
                    is SourceOutcome.Done -> {
                        if (!isComplete(partFile, expectedBytes)) {
                            lastError = IOException(
                                "下载不完整（${partFile.length()} / $expectedBytes 字节）",
                            )
                            continue
                        }
                        finalizePart(partFile, targetFile, updatesDir)
                        validateOrDelete(targetFile, context)
                        return@runCatching targetFile
                    }

                    is SourceOutcome.Switch -> {
                        // 还有别的源可试就继续；最后一个源也失败时循环自然结束。
                        lastError = outcome.error
                    }
                }
            }
            throw lastError ?: IOException("没有可用的下载源")
        }
    }

    fun installDownloadedApk(
        context: Context,
        apkFile: File,
    ): InstallLaunchResult {
        if (!apkFile.isFile) return InstallLaunchResult.FAILED
        if (!context.packageManager.canRequestPackageInstalls()) {
            val permissionIntent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.fromParts("package", context.packageName, null),
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            return if (runCatching { context.startActivity(permissionIntent) }.isSuccess) {
                InstallLaunchResult.NEEDS_INSTALL_PERMISSION
            } else {
                InstallLaunchResult.FAILED
            }
        }

        return runCatching {
            val uri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                apkFile,
            )
            val installIntent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.startActivity(installIntent)
            InstallLaunchResult.LAUNCHED
        }.getOrElse {
            InstallLaunchResult.FAILED
        }
    }

    /** 并发探测每个源读取 [UpdateSources.PROBE_BYTES] 的实测速率，从快到慢排序；不可用的排到最后。 */
    private suspend fun rankSources(
        sources: List<DownloadSource>,
        userAgent: String,
    ): List<DownloadSource> = coroutineScope {
        val measured = sources.map { source ->
            async(Dispatchers.IO) { source to probeSpeed(source, userAgent) }
        }.awaitAll()
        val alive = measured.filter { it.second > 0L }
            .sortedByDescending { it.second }
            .map { it.first }
        val dead = measured.filter { it.second <= 0L }.map { it.first }
        alive + dead
    }

    /**
     * 探测单个源。按耗时折算 B/s——只数读到的字节数会让慢源在超时内也读满窗口，
     * 排序就失去区分度。读到的内容不足视为错误页。
     */
    private fun probeSpeed(source: DownloadSource, userAgent: String): Long {
        var connection: HttpURLConnection? = null
        return try {
            val conn = openApkConnection(source, startAt = 0L, userAgent = userAgent, probe = true)
            connection = conn
            if (conn.responseCode !in 200..299) return 0L
            val startedAt = SystemClock.elapsedRealtime()
            var got = 0
            val buffer = ByteArray(8 * 1024)
            conn.inputStream.use { input ->
                while (got < UpdateSources.PROBE_BYTES) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    got += read
                }
            }
            val elapsed = (SystemClock.elapsedRealtime() - startedAt).coerceAtLeast(1L)
            if (got < UpdateSources.MIN_PROBE_BYTES) 0L else got * 1000L / elapsed
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            0L
        } finally {
            connection?.disconnect()
        }
    }

    private sealed interface SourceOutcome {
        data object Done : SourceOutcome
        data class Switch(val error: Throwable) : SourceOutcome
    }

    /** 用单个源写 `.part`，已有内容时带 Range 续传；速度过低或中断就返回 Switch 换源。 */
    private suspend fun trySource(
        source: DownloadSource,
        partFile: File,
        startAt: Long,
        expectedBytes: Long,
        userAgent: String,
        report: suspend (Long, Long, String, Boolean) -> Unit,
    ): SourceOutcome {
        var connection: HttpURLConnection? = null
        try {
            val conn = openApkConnection(source, startAt = startAt, userAgent = userAgent)
            connection = conn
            val statusCode = conn.responseCode
            if (statusCode != HttpURLConnection.HTTP_OK && statusCode != HttpURLConnection.HTTP_PARTIAL) {
                return SourceOutcome.Switch(IOException("${source.label} 返回 HTTP $statusCode"))
            }
            val append = statusCode == HttpURLConnection.HTTP_PARTIAL && startAt > 0L
            val contentLength = conn.contentLengthLong
            val total = when {
                expectedBytes > 0L -> expectedBytes
                append && contentLength > 0L -> startAt + contentLength
                contentLength > 0L -> contentLength
                else -> -1L
            }
            if (total > MAX_APK_BYTES) throw IOException("APK exceeds maximum size limit")

            var downloaded = if (append) startAt else 0L
            var lastReportedBytes = downloaded
            var lastReportAtMs = SystemClock.elapsedRealtime()
            var windowAtMs = lastReportAtMs
            var windowBytes = 0L

            RandomAccessFile(partFile, "rw").use { raf ->
                if (append) raf.seek(startAt) else raf.setLength(0L)
                conn.inputStream.use { input ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        coroutineContext.ensureActive()
                        val read = input.read(buffer)
                        if (read < 0) break
                        raf.write(buffer, 0, read)
                        downloaded += read
                        windowBytes += read
                        if (downloaded > MAX_APK_BYTES) {
                            throw IOException("APK download exceeded size limit")
                        }

                        val nowMs = SystemClock.elapsedRealtime()
                        if (downloaded - lastReportedBytes >= PROGRESS_MIN_BYTES ||
                            nowMs - lastReportAtMs >= PROGRESS_MIN_INTERVAL_MS
                        ) {
                            lastReportedBytes = downloaded
                            lastReportAtMs = nowMs
                            report(downloaded, total, source.label, append)
                        }
                        // 速度窗口到点：明显过慢就换源，已下载字节保留在 `.part` 里。
                        if (nowMs - windowAtMs >= SPEED_WINDOW_MS) {
                            val speedBps = windowBytes * 1000L / (nowMs - windowAtMs).coerceAtLeast(1L)
                            windowAtMs = nowMs
                            windowBytes = 0L
                            if (speedBps > 0L && speedBps < UpdateSources.MIN_SPEED_BPS) {
                                return SourceOutcome.Switch(
                                    IOException("${source.label} 过慢（${speedBps / 1024} KB/s）"),
                                )
                            }
                        }
                    }
                }
            }
            report(downloaded, total.takeIf { it > 0L } ?: downloaded, source.label, append)
            if (total > 0L && downloaded < total) {
                return SourceOutcome.Switch(
                    IOException("${source.label} 连接中断（$downloaded / $total）"),
                )
            }
            return SourceOutcome.Done
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            return SourceOutcome.Switch(error)
        } finally {
            connection?.disconnect()
        }
    }

    /**
     * 打开单个源的连接并手动跟随重定向。
     * 官方直连只允许 GitHub 的下载/重定向域名；加速镜像允许镜像域及其子域，失败就换下一个源。
     */
    private fun openApkConnection(
        source: DownloadSource,
        startAt: Long,
        userAgent: String,
        probe: Boolean = false,
    ): HttpURLConnection {
        var currentUrl = source.url
        for (attempt in 0..MAX_REDIRECTS) {
            val connection = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                instanceFollowRedirects = false
                connectTimeout = if (probe) PROBE_TIMEOUT_MS else CONNECT_TIMEOUT_MS
                readTimeout = if (probe) PROBE_TIMEOUT_MS else READ_TIMEOUT_MS
                setRequestProperty("User-Agent", userAgent)
                setRequestProperty(
                    "Accept",
                    "application/vnd.android.package-archive, application/octet-stream",
                )
                when {
                    probe -> setRequestProperty("Range", "bytes=0-${UpdateSources.PROBE_BYTES - 1}")
                    startAt > 0L -> setRequestProperty("Range", "bytes=$startAt-")
                }
            }
            val statusCode = connection.responseCode
            if (statusCode == HttpURLConnection.HTTP_OK || statusCode == HttpURLConnection.HTTP_PARTIAL) {
                return connection
            }
            if (statusCode in REDIRECT_STATUS_CODES && attempt < MAX_REDIRECTS) {
                val location = connection.getHeaderField("Location")?.trim().orEmpty()
                connection.disconnect()
                val resolved = runCatching { URI(currentUrl).resolve(location).toString() }
                    .getOrElse { throw IOException("Invalid APK redirect URI") }
                val trusted = GitHubReleaseChecker.isTrustedApkRedirectUrl(resolved) ||
                    (source.isMirror && UpdateSources.isTrustedMirrorRedirectUrl(resolved))
                if (!trusted) {
                    throw IOException("Untrusted APK redirect target: ${source.label}")
                }
                currentUrl = resolved
                continue
            }
            connection.disconnect()
            throw IOException("${source.label} 下载失败：HTTP $statusCode")
        }
        throw IOException("${source.label} 重定向次数过多")
    }

    private fun finalizePart(partFile: File, targetFile: File, updatesDir: File) {
        // 只保留当前版本的包，清掉历史残留。
        updatesDir.listFiles()?.forEach { file ->
            if (file != partFile && file.isFile) runCatching { file.delete() }
        }
        if (targetFile.exists()) targetFile.delete()
        if (!partFile.renameTo(targetFile)) {
            partFile.copyTo(targetFile, overwrite = true)
            partFile.delete()
        }
    }

    private fun isComplete(file: File, expectedBytes: Long): Boolean =
        file.exists() && file.length() > 0L && (expectedBytes <= 0L || file.length() == expectedBytes)

    private fun validateOrDelete(apkFile: File, context: Context) {
        try {
            validateDownloadedApk(context, apkFile)
        } catch (error: Throwable) {
            apkFile.delete()
            throw error
        }
    }

    private fun validateDownloadedApk(context: Context, apkFile: File) {
        if (!apkFile.isFile || apkFile.length() < 4L) {
            throw IOException("Downloaded APK is empty")
        }
        val header = ByteArray(4)
        apkFile.inputStream().use { input ->
            if (input.read(header) != 4 ||
                header[0] != 0x50.toByte() ||
                header[1] != 0x4B.toByte() ||
                header[2] != 0x03.toByte() ||
                header[3] != 0x04.toByte()
            ) {
                throw IOException("Downloaded file is not a valid APK archive")
            }
        }
        val archiveInfo = context.packageManager.getPackageArchiveInfo(
            apkFile.absolutePath,
            PackageManager.PackageInfoFlags.of(0),
        ) ?: throw IOException("Unable to parse downloaded APK package metadata")
        if (archiveInfo.packageName != context.packageName) {
            throw IOException("Downloaded APK package mismatch: ${archiveInfo.packageName}")
        }
    }

    private fun sanitizeApkFileName(rawName: String): String {
        val cleaned = rawName.substringAfterLast('/').substringAfterLast('\\')
            .replace(SAFE_FILE_NAME_REGEX, "_")
            .ifBlank { "HuaweiPods-ColorOS-update.apk" }
        return if (cleaned.endsWith(".apk", ignoreCase = true)) cleaned else "$cleaned.apk"
    }
}
