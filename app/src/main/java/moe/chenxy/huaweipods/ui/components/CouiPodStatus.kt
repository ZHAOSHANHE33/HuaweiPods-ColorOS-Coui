package moe.chenxy.huaweipods.ui.components

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.itos.coui.text.CouiTextKind
import com.itos.coui.text.Text
import com.itos.coui.text.rememberCouiTextStyle
import com.itos.coui.theme.CouiTheme
import moe.chenxy.huaweipods.R
import moe.chenxy.huaweipods.utils.miuiStrongToast.data.BatteryParams
import moe.chenxy.huaweipods.utils.miuiStrongToast.data.PodParams

/**
 * COUI 风格的三段电量面板：用于 A3（COUI BottomSheet）开盖弹窗。
 * 配色跟随 CouiTheme，图标沿用模块已有的电池/充电资源。
 */
@Composable
fun CouiPodStatus(
    batteryParams: BatteryParams,
    modifier: Modifier = Modifier,
    showCase: Boolean = true,
) {
    val dark = CouiTheme.isDark
    val colors = CouiTheme.colorScheme
    val panelColor = if (dark) Color(0xFF2C2C2E) else Color(0xFFF2F3F5)
    val dividerColor = colors.outlineVariant

    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(26.dp))
            .background(panelColor)
            .padding(vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CouiBatteryCell(
            label = stringResource(R.string.batt_left_pod),
            pod = batteryParams.left,
            modifier = Modifier.weight(1f),
        )
        Box(
            modifier = Modifier
                .width(1.dp)
                .height(46.dp)
                .background(dividerColor),
        )
        CouiBatteryCell(
            label = stringResource(R.string.batt_right_pod),
            pod = batteryParams.right,
            modifier = Modifier.weight(1f),
        )
        if (showCase) {
            Box(
                modifier = Modifier
                    .width(1.dp)
                    .height(46.dp)
                    .background(dividerColor),
            )
            CouiBatteryCell(
                label = stringResource(R.string.pod_case),
                pod = batteryParams.case,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun CouiBatteryCell(
    label: String,
    pod: PodParams?,
    modifier: Modifier = Modifier,
) {
    val connected = pod != null && pod.isConnected
    val level = pod?.battery ?: 0
    var lastKnownLevel by remember { mutableIntStateOf(100) }
    if (level > 0) lastKnownLevel = level

    val colors = CouiTheme.colorScheme
    val valueStyle = rememberCouiTextStyle(CouiTextKind.SheetTitle).copy(
        fontSize = 22.sp,
        fontWeight = FontWeight.SemiBold,
        textAlign = TextAlign.Center,
    )

    Column(
        modifier = modifier.padding(vertical = 2.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Image(
            painter = themedPainterResource(
                getBatteryIconRes(
                    level = if (connected) level else lastKnownLevel,
                    isCharging = connected && pod?.isCharging == true,
                )
            ),
            contentDescription = "$label ${if (connected) "$level%" else ""}",
            modifier = Modifier.size(26.dp),
        )
        Spacer(Modifier.height(6.dp))
        BasicText(
            text = if (connected) "$level%" else "—",
            style = valueStyle.copy(
                color = if (connected) colors.onSurface else colors.onSurfaceVariant,
            ),
        )
        Spacer(Modifier.height(2.dp))
        Text(
            text = label,
            kind = CouiTextKind.ItemSummary,
            color = colors.onSurfaceVariant,
        )
    }
}
