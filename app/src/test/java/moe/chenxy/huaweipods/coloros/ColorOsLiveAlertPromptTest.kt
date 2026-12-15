package moe.chenxy.huaweipods.coloros

import moe.chenxy.huaweipods.coloros.ColorOsLiveAlertPrompt.BatteryAction
import moe.chenxy.huaweipods.coloros.ColorOsLiveAlertPrompt.batteryAction
import org.junit.Assert.assertEquals
import org.junit.Test

class ColorOsLiveAlertPromptTest {
    @Test
    fun `fresh connection starts a short prompt once`() {
        assertEquals(
            BatteryAction.START_PROMPT,
            batteryAction(
                promptKind = null,
                promptUntil = 0L,
                promptAddress = null,
                address = "AA:BB",
                now = 1_000L,
            ),
        )
        assertEquals(
            BatteryAction.UPDATE_PROMPT,
            batteryAction(
                promptKind = ColorOsLiveAlertPrompt.KIND_CONNECTED,
                promptUntil = 5_500L,
                promptAddress = "AA:BB",
                address = "AA:BB",
                now = 2_000L,
            ),
        )
    }

    @Test
    fun `expired connected prompt is not reopened by later battery updates`() {
        assertEquals(
            BatteryAction.IGNORE,
            batteryAction(
                promptKind = ColorOsLiveAlertPrompt.KIND_CONNECTED,
                promptUntil = 5_500L,
                promptAddress = "AA:BB",
                address = "AA:BB",
                now = 6_000L,
            ),
        )
    }

    @Test
    fun `expired prompt starts again for a different device`() {
        assertEquals(
            BatteryAction.START_PROMPT,
            batteryAction(
                promptKind = ColorOsLiveAlertPrompt.KIND_CONNECTED,
                promptUntil = 5_500L,
                promptAddress = "AA:BB",
                address = "CC:DD",
                now = 6_000L,
            ),
        )
    }

    @Test
    fun `disconnected prompt always blocks battery updates`() {
        assertEquals(
            BatteryAction.IGNORE,
            batteryAction(
                promptKind = ColorOsLiveAlertPrompt.KIND_DISCONNECTED,
                promptUntil = 4_000L,
                promptAddress = "AA:BB",
                address = "AA:BB",
                now = 2_000L,
            ),
        )
        assertEquals(
            BatteryAction.IGNORE,
            batteryAction(
                promptKind = ColorOsLiveAlertPrompt.KIND_DISCONNECTED,
                promptUntil = 4_000L,
                promptAddress = "AA:BB",
                address = "AA:BB",
                now = 9_000L,
            ),
        )
    }
}
