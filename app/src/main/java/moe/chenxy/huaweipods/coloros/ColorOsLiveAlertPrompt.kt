package moe.chenxy.huaweipods.coloros

import android.content.SharedPreferences

/**
 * 流体云「短暂提示」状态机：连接和断开各弹一张 promoted ongoing 卡片，几秒后自动收起。
 *
 * 与常驻通知相互独立：经典常驻通知由 `persistentNotificationEnabled` 控制，
 * 流体云提示由 `colorosLiveAlertEnabled` 控制，两者不要求同时开启。
 */
internal object ColorOsLiveAlertPrompt {
    const val STATE_PREFS = "coloros_live_alert_state"
    const val KEY_KIND = "prompt_kind"
    const val KEY_UNTIL = "prompt_until_elapsed"
    const val KEY_ADDRESS = "prompt_address"

    const val KIND_CONNECTED = "connected"
    const val KIND_DISCONNECTED = "disconnected"

    /** 连接提示卡片停留时长；期间电量变化会刷新内容并顺延。 */
    const val CONNECT_DURATION_MS = 4_500L

    /** 断开提示卡片停留时长；收起后清掉卡片快照。 */
    const val DISCONNECT_DURATION_MS = 4_000L

    private val CARD_SNAPSHOT_KEYS = listOf(
        "card_address",
        "card_title",
        "card_device_name",
        "card_route",
        "card_noise_mode",
        "card_left_battery",
        "card_left_charging",
        "card_left_connected",
        "card_right_battery",
        "card_right_charging",
        "card_right_connected",
        "card_case_battery",
        "card_case_charging",
        "card_case_connected",
    )

    enum class BatteryAction {
        /** 收到连接后的第一包电量：开启连接提示窗口。 */
        START_PROMPT,

        /** 连接提示窗口内：刷新电量并顺延窗口。 */
        UPDATE_PROMPT,

        /** 断开提示显示中 / 已断开后的残留电量 / 连接提示已过期：不拉起卡片。 */
        IGNORE,
    }

    fun batteryAction(
        promptKind: String?,
        promptUntil: Long,
        promptAddress: String?,
        address: String?,
        now: Long,
    ): BatteryAction {
        if (promptKind == KIND_DISCONNECTED) return BatteryAction.IGNORE
        if (promptKind == KIND_CONNECTED) {
            if (promptUntil > now) return BatteryAction.UPDATE_PROMPT
            // 提示窗口已过期，但换了一副耳机（地址不同）时仍视为一次新的连接。
            val switchedDevice = !promptAddress.isNullOrBlank() &&
                !address.isNullOrBlank() &&
                !address.equals(promptAddress, ignoreCase = true)
            return if (switchedDevice) BatteryAction.START_PROMPT else BatteryAction.IGNORE
        }
        return BatteryAction.START_PROMPT
    }

    /**
     * 是否是一次新的连接会话。
     *
     * 蓝牙进程会在每次电量回包（含 15 秒后台刷新、界面刷新状态）时顺带重发
     * connected 状态；只有地址变化或当前尚无已连接地址时才允许重置提示窗口，
     * 否则每次刷新都会把已经收起/即将收起的卡片重新拉起。
     */
    fun isNewConnectionSession(currentAddress: String?, eventAddress: String?): Boolean {
        if (eventAddress.isNullOrBlank()) return false
        if (currentAddress.isNullOrBlank()) return true
        return !currentAddress.equals(eventAddress, ignoreCase = true)
    }

    /** 连接提示的截止时间：窗口内的电量刷新只更新内容，不顺延，避免卡片常驻。 */
    fun promptWindowUntil(
        action: BatteryAction,
        existingUntil: Long,
        now: Long,
    ): Long = if (action == BatteryAction.UPDATE_PROMPT && existingUntil > now) {
        existingUntil
    } else {
        now + CONNECT_DURATION_MS
    }

    fun clearCardSnapshot(prefs: SharedPreferences) {
        val editor = prefs.edit()
        CARD_SNAPSHOT_KEYS.forEach(editor::remove)
        editor.apply()
    }
}
