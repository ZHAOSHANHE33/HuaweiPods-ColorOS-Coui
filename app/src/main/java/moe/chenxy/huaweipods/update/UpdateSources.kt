package moe.chenxy.huaweipods.update

import java.net.URI

/**
 * 应用内自更新的下载源编排（移植自 LumaGA 的自更新逻辑）。
 *
 * 国内直连 GitHub Release 常常只有十几 KB/s，所以前面挂几个公共加速反代，
 * 官方直连永远留在最后兜底；下载层会并发测速排序、慢源自动换源、Range 断点续传。
 */
internal data class DownloadSource(
    /** 显示在下载进度里的源名称，慢网时方便看清当前走的是哪条路。 */
    val label: String,
    val url: String,
    /** true 表示公共加速镜像；false 表示 GitHub 官方直连。 */
    val isMirror: Boolean,
)

internal object UpdateSources {
    /** 探测窗口：读这么多字节估算每个源的吞吐。 */
    const val PROBE_BYTES: Int = 32 * 1024

    /** 低于此速率（8 KB/s）且还有别的源可试时换源。 */
    const val MIN_SPEED_BPS: Long = 8L * 1024

    /** 探测时至少要读到这么多字节，否则视为错误页或不可用。 */
    const val MIN_PROBE_BYTES: Int = 4 * 1024

    const val DIRECT_LABEL: String = "GitHub 直连"

    private val MIRRORS: List<Pair<String, String>> = listOf(
        "ghfast.top" to "https://ghfast.top/",
        "ghproxy.net" to "https://ghproxy.net/",
        "gh-proxy.com" to "https://gh-proxy.com/",
        "github.moeyy.xyz" to "https://github.moeyy.xyz/",
    )

    private val MIRROR_HOSTS: Set<String> = MIRRORS.map { it.first }.toSet()

    /** 把 Release 的 APK 地址展开成「若干加速镜像 + 官方直连」。 */
    fun forApkUrl(apkUrl: String): List<DownloadSource> {
        val direct = apkUrl.trim()
        if (direct.isEmpty()) return emptyList()
        return MIRRORS.map { (label, prefix) ->
            DownloadSource(label = label, url = prefix + direct, isMirror = true)
        } + DownloadSource(label = DIRECT_LABEL, url = direct, isMirror = false)
    }

    fun isMirrorHost(host: String?): Boolean {
        val normalized = host?.lowercase() ?: return false
        return MIRROR_HOSTS.any { normalized == it || normalized.endsWith(".$it") }
    }

    /** 加速镜像自身的 HTTPS 跳转目标：只允许镜像域及其子域。 */
    fun isTrustedMirrorRedirectUrl(value: String): Boolean {
        val uri = runCatching { URI(value) }.getOrNull() ?: return false
        if (!uri.scheme.equals("https", ignoreCase = true)) return false
        if (uri.port != -1 || uri.userInfo != null) return false
        return isMirrorHost(uri.host)
    }
}
