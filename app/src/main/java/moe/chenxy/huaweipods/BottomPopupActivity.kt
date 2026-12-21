package moe.chenxy.huaweipods

import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.itos.coui.sheet.BottomSheet
import com.itos.coui.sheet.CouiSheetButton
import com.itos.coui.text.CouiTextKind
import com.itos.coui.text.Text
import com.itos.coui.theme.CouiTheme
import moe.chenxy.huaweipods.broadcast.HuaweiPodsBroadcastTrustPolicy
import moe.chenxy.huaweipods.config.ConfigManager
import moe.chenxy.huaweipods.pods.hasChargingCase
import moe.chenxy.huaweipods.ui.AppTheme
import moe.chenxy.huaweipods.ui.components.CouiPodStatus
import moe.chenxy.huaweipods.ui.components.PodConnectionArtwork
import moe.chenxy.huaweipods.utils.miuiStrongToast.data.BatteryParams
import moe.chenxy.huaweipods.utils.miuiStrongToast.data.HuaweiPodsAction
import moe.chenxy.huaweipods.utils.miuiStrongToast.data.addHuaweiPodsAction
import moe.chenxy.huaweipods.utils.miuiStrongToast.data.sendIdentitySharingBroadcast
import top.yukonga.miuix.kmp.theme.ColorSchemeMode

class BottomPopupActivity : ComponentActivity() {

    override fun attachBaseContext(newBase: Context) {
        moe.chenxy.huaweipods.ui.AppLocale.rememberDeviceLocale(newBase)
        moe.chenxy.huaweipods.ui.AppLocale.apply(
            newBase,
            newBase.getSharedPreferences(ConfigManager.PREFS_NAME, Context.MODE_PRIVATE)
                .getInt("app_language", moe.chenxy.huaweipods.ui.AppLocale.SYSTEM),
        )
        super.attachBaseContext(newBase)
    }

    private var popupSession by mutableStateOf<BottomPopupSession?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val prefs = getSharedPreferences(ConfigManager.PREFS_NAME, Context.MODE_PRIVATE)
        // Only a fresh launch consumes a credential. Android-supplied saved state may reattach
        // an already authorized session, but cannot authorize a pending or replaced session.
        val initial = if (savedInstanceState == null) {
            BottomPopupSessions.consume(this, intent)
        } else {
            BottomPopupSessions.restore(this, savedInstanceState.getString(STATE_SESSION_ID))
        }
        if (initial == null) {
            finish()
            return
        }
        popupSession = initial

        setContent {
            val themeMode = prefs.getInt("theme_mode", 0)
            val colorSchemeMode = when (themeMode) {
                1 -> ColorSchemeMode.Light
                2 -> ColorSchemeMode.Dark
                else -> ColorSchemeMode.System
            }
            AppTheme(colorSchemeMode = colorSchemeMode, accentMode = prefs.getInt("accent_mode", 0)) {
                val session = popupSession
                if (session != null) {
                    // 同地址重连也属于新会话，不能继承旧电量或关闭计时。
                    key(session.id) {
                        BottomPopupContent(
                            session = session,
                            themeMode = themeMode,
                            onFinish = { finishSession(session) },
                        )
                    }
                }
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        popupSession?.let { outState.putString(STATE_SESSION_ID, it.id) }
        super.onSaveInstanceState(outState)
    }

    internal fun finishSession(session: BottomPopupSession) {
        // onNewIntent can run before Compose removes the old key and cancels its exit delay.
        // Compare session objects, not device addresses (a reconnect is a new session too).
        if (popupSession === session) finish()
    }

    public override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        // Invalid/replayed launches must not replace a legitimate visible card.
        val newSession = BottomPopupSessions.consume(this, intent) ?: return
        popupSession = newSession
        setIntent(intent)
    }
}

private const val STATE_SESSION_ID = "bottom_popup_authorized_session_id"
private const val AUTO_DISMISS_MS = 9000L
private const val EXIT_SETTLE_MS = 350L

@SuppressLint("UnspecifiedRegisterReceiverFlag")
@Composable
private fun BottomPopupContent(
    session: BottomPopupSession,
    themeMode: Int,
    onFinish: () -> Unit,
) {
    val target = session.target
    val context = LocalContext.current
    val systemDark = isSystemInDarkTheme()
    val isDark = when (themeMode) {
        1 -> false
        2 -> true
        else -> systemDark
    }

    // COUI BottomSheet 用 MutableState<Boolean> 驱动显示/退场动画，不外包 if(visible)。
    val sheetVisible = remember { mutableStateOf(true) }
    var finished by remember { mutableStateOf(false) }
    var battery by remember { mutableStateOf(BatteryParams()) }
    var artworkRevision by remember { mutableIntStateOf(0) }

    fun close() {
        if (finished) return
        finished = true
        sheetVisible.value = false
    }

    val receiver = remember(session) {
        object : BroadcastReceiver() {
            override fun onReceive(c: Context?, intent: Intent?) {
                intent ?: return
                // Authenticate before reading identity, session extras or Parcelable battery data.
                if (!HuaweiPodsBroadcastTrustPolicy.isTrustedBluetoothStateSender(sentFromPackage)) return
                if (finished || !BottomPopupSessions.isCurrent(session)) return
                if (intent.getStringExtra(BottomPopupSessions.EXTRA_SESSION_ID) != session.id) return
                val identity = PopupBroadcastIdentity(
                    address = intent.getStringExtra("address"),
                    deviceName = intent.getStringExtra("device_name"),
                    route = moe.chenxy.huaweipods.pods.decodeHuaweiDeviceRouteFromBroadcast(
                        intent.getStringExtra(HuaweiPodsAction.EXTRA_DEVICE_ROUTE),
                    ),
                )
                if (!popupBroadcastMatchesTarget(target, identity)) return
                when (HuaweiPodsAction.canonical(intent.action)) {
                    HuaweiPodsAction.ACTION_PODS_BATTERY_CHANGED -> {
                        if (!BottomPopupSessions.isEnabled(context) || !BottomPopupSessions.isActive(session)) {
                            close()
                            return
                        }
                        intent.getParcelableExtra("status", BatteryParams::class.java)?.let {
                            battery = it
                        }
                    }
                    // The authenticated terminal event closes exactly this session. Its host may
                    // already have invalidated the validator before broadcast delivery completes.
                    HuaweiPodsAction.ACTION_PODS_DISCONNECTED -> close()
                }
            }
        }
    }

    val imageReceiver = remember(session) {
        object : BroadcastReceiver() {
            override fun onReceive(c: Context?, intent: Intent?) {
                if (intent?.action != HuaweiPodsAction.ACTION_POD_IMAGES_CHANGED) return
                if (intent.getStringExtra("address").equals(target.address, ignoreCase = true)) {
                    artworkRevision++
                }
            }
        }
    }

    DisposableEffect(session) {
        context.registerReceiver(
            receiver,
            IntentFilter().apply {
                addHuaweiPodsAction(HuaweiPodsAction.ACTION_PODS_BATTERY_CHANGED)
                addHuaweiPodsAction(HuaweiPodsAction.ACTION_PODS_DISCONNECTED)
            },
            Context.RECEIVER_EXPORTED,
        )
        context.registerReceiver(
            imageReceiver,
            IntentFilter(HuaweiPodsAction.ACTION_POD_IMAGES_CHANGED),
            Context.RECEIVER_NOT_EXPORTED,
        )
        context.sendIdentitySharingBroadcast(Intent(HuaweiPodsAction.ACTION_REFRESH_STATUS).apply {
            putPopupTarget(target)
            setPackage(HuaweiPodsBroadcastTrustPolicy.PACKAGE_BLUETOOTH)
            addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
        })
        onDispose {
            runCatching { context.unregisterReceiver(receiver) }
            runCatching { context.unregisterReceiver(imageReceiver) }
        }
    }

    // Recheck after receiver registration and while visible, including host death/hot reload.
    LaunchedEffect(session) {
        if (!BottomPopupSessions.isEnabled(context) || !BottomPopupSessions.isActive(session)) {
            close()
            return@LaunchedEffect
        }
        while (!finished) {
            kotlinx.coroutines.delay(500L)
            if (!BottomPopupSessions.isEnabled(context) || !BottomPopupSessions.isActive(session)) close()
        }
    }
    LaunchedEffect(session.id) {
        battery = BatteryParams()
        kotlinx.coroutines.delay(AUTO_DISMISS_MS)
        close()
    }
    LaunchedEffect(finished) {
        if (finished) {
            // 等 COUI BottomSheet 播完退场动画再销毁 Activity。
            kotlinx.coroutines.delay(EXIT_SETTLE_MS)
            onFinish()
        }
    }

    val deviceName = target.deviceName.ifEmpty { stringResource(R.string.app_name) }

    CouiTheme(darkTheme = isDark) {
        BottomSheet(
            visible = sheetVisible,
            dark = isDark,
            onDismissRequest = { close() },
            showDragHandle = true,
            // 透明 Activity 没有可供采样的不透明背景源，强制使用 COUI 不透明表面。
            material = null,
            titleContent = {
                Text(text = deviceName, kind = CouiTextKind.SheetTitle)
            },
            trailingButton = CouiSheetButton(
                label = stringResource(R.string.done),
                onClick = { close() },
            ),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp)
                    .padding(top = 2.dp, bottom = 14.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(7.dp)
                            .background(Color(0xFF34C759), CircleShape),
                    )
                    Text(
                        text = stringResource(R.string.bottom_popup_connected),
                        kind = CouiTextKind.ItemSummary,
                        color = CouiTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Spacer(Modifier.height(4.dp))
                PodConnectionArtwork(
                    address = target.address,
                    route = target.route,
                    dark = isDark,
                    playing = sheetVisible.value && !finished,
                    revision = artworkRevision,
                )
                Spacer(Modifier.height(10.dp))
                CouiPodStatus(
                    batteryParams = battery,
                    showCase = target.route.hasChargingCase,
                )
                Spacer(Modifier.height(6.dp))
            }
        }
    }
}
