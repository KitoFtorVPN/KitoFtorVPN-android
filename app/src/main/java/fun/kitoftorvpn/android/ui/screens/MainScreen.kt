package `fun`.kitoftorvpn.android.ui.screens

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.net.VpnService
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.ui.draw.blur
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import `fun`.kitoftorvpn.android.R
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import `fun`.kitoftorvpn.android.ui.theme.Accent
import `fun`.kitoftorvpn.android.ui.theme.AccentBg08
import `fun`.kitoftorvpn.android.ui.theme.Bg
import `fun`.kitoftorvpn.android.ui.theme.BgConnecting
import `fun`.kitoftorvpn.android.ui.theme.BgOn
import `fun`.kitoftorvpn.android.ui.theme.Border
import `fun`.kitoftorvpn.android.ui.theme.Danger
import `fun`.kitoftorvpn.android.ui.theme.DangerBg06
import `fun`.kitoftorvpn.android.ui.theme.DangerBg08
import `fun`.kitoftorvpn.android.ui.theme.DangerBg12
import `fun`.kitoftorvpn.android.ui.theme.DangerBg15
import `fun`.kitoftorvpn.android.ui.theme.Surface
import `fun`.kitoftorvpn.android.ui.theme.TextDim
import `fun`.kitoftorvpn.android.ui.theme.TextMain
import `fun`.kitoftorvpn.android.ui.theme.TextMuted
import `fun`.kitoftorvpn.android.ui.theme.Warning
import `fun`.kitoftorvpn.android.ui.theme.WarningBg05
import `fun`.kitoftorvpn.android.vpn.MainViewModel
import `fun`.kitoftorvpn.android.vpn.VpnState as RepoVpnState
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first

enum class VpnUiState { OFF, CONNECTING, ON }

@Composable
fun MainScreen(
    appVersion: String = "1.0",
    onOpenSettings: () -> Unit = {},
) {
    val activity = LocalContext.current as androidx.activity.ComponentActivity
    val vm: MainViewModel = viewModel(viewModelStoreOwner = activity)
    val repoState by vm.vpnState.collectAsStateWithLifecycle()
    val timer by vm.timerSeconds.collectAsStateWithLifecycle()
    val error by vm.lastError.collectAsStateWithLifecycle()
    val hasConfig by vm.hasConfig.collectAsStateWithLifecycle()
    val importMessage by vm.importMessage.collectAsStateWithLifecycle()

    val context = LocalContext.current

    // Launcher для запроса разрешения VpnService.
    val vpnPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            vm.connect()
        }
    }

    // Надёжный пикер .conf файлов для всех устройств включая проблемные Samsung.
    // Стратегия:
    //   1. Пробуем ACTION_OPEN_DOCUMENT (показывает только файлы, скрывает галерею/музыку).
    //   2. Если на устройстве нет DocumentsUI (часть Samsung/кастомных прошивок) —
    //      Intent кинет ActivityNotFoundException: ловим и запускаем fallback.
    //   3. Fallback: ACTION_GET_CONTENT с "*/*" + CATEGORY_OPENABLE через createChooser.
    //      "*/*" вместо "text/plain" — иначе .conf (octet-stream / unknown MIME) не видно.
    //   4. После выбора валидируем URI: файл должен иметь расширение .conf
    //      ИЛИ пройти содержательную проверку [Interface]/[Peer] в saveConfig.
    // На некоторых Samsung-сборках пикер возвращает RESULT_CANCELED даже после выбора файла,
    // но URI при этом присутствует. Правило: если URI есть — используем, resultCode игнорируем.
    val configPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val data = result.data
        val uri: Uri? = data?.data
            ?: data?.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.uri

        android.util.Log.d(
            "ImportConfig",
            "picker resultCode=${result.resultCode}, uri=$uri"
        )

        if (uri != null) {
            vm.importConfig(uri)
        } else {
            android.widget.Toast.makeText(
                context,
                "Файл не выбран",
                android.widget.Toast.LENGTH_SHORT
            ).show()
        }
    }

    // Альтернативный лаунчер через OpenDocument contract — на Samsung часто работает,
    // когда ручной Intent возвращает cancel.
    val openDocLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        android.util.Log.d("ImportConfig", "openDoc returned uri=$uri")
        if (uri != null) vm.importConfig(uri)
    }

    fun launchConfigPicker() {
        // ВАЖНО: НЕ передаём EXTRA_MIME_TYPES. На Tecno/Infinix (HiOS/XOS), Xiaomi и др.
        // файлы .conf получают «неизвестный» MIME, и при фильтре они видны в списке,
        // но серые/некликабельные. Принимаем любой файл, а формат проверяем
        // по содержимому ([Interface]/[Peer]) уже после выбора.
        val intent = Intent(Intent.ACTION_GET_CONTENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
        }
        try {
            configPickerLauncher.launch(Intent.createChooser(intent, "Выберите .conf файл"))
        } catch (e: Exception) {
            android.util.Log.e("ImportConfig", "GET_CONTENT failed, trying OPEN_DOCUMENT", e)
            try {
                openDocLauncher.launch(arrayOf("*/*"))
            } catch (e2: Exception) {
                android.util.Log.e("ImportConfig", "No file picker available", e2)
                android.widget.Toast.makeText(
                    context,
                    "На устройстве нет файлового менеджера",
                    android.widget.Toast.LENGTH_LONG
                ).show()
            }
        }
    }

    val uiState = repoState.toUi()

    MainScreenStateless(
        vpnState = uiState,
        timerSeconds = timer,
        errorText = error,
        importMessage = importMessage,
        hasConfig = hasConfig,
        appVersion = appVersion,
        onToggleVpn = {
            if (uiState == VpnUiState.ON || uiState == VpnUiState.CONNECTING) {
                vm.disconnect()
            } else if (uiState == VpnUiState.OFF) {
                val prep: Intent? = VpnService.prepare(context)
                if (prep != null) vpnPermissionLauncher.launch(prep)
                else vm.connect()
            }
        },
        onDismissError = { vm.clearError() },
        onImportConfig = {
            launchConfigPicker()
        },
        onDeleteConfig = { vm.deleteConfig() },
        onDismissImportMessage = { vm.clearImportMessage() },
        onOpenSettings = onOpenSettings,
    )
}

private fun RepoVpnState.toUi(): VpnUiState = when (this) {
    RepoVpnState.OFF -> VpnUiState.OFF
    RepoVpnState.CONNECTING -> VpnUiState.CONNECTING
    RepoVpnState.ON -> VpnUiState.ON
}

@Composable
fun MainScreenStateless(
    vpnState: VpnUiState,
    timerSeconds: Long,
    errorText: String?,
    importMessage: String?,
    hasConfig: Boolean,
    appVersion: String,
    onToggleVpn: () -> Unit,
    onDismissError: () -> Unit,
    onImportConfig: () -> Unit,
    onDeleteConfig: () -> Unit,
    onDismissImportMessage: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    // ─── Отслеживаем только нажатия кнопки, не холодный старт ─────
    var ipReady by remember { mutableStateOf(true) }
    var disconnectIpReady by remember { mutableStateOf(true) }
    // Запоминаем предыдущее состояние чтобы отличить реальный переход от холодного старта
    var prevVpnState by remember { mutableStateOf<VpnUiState?>(null) }

    LaunchedEffect(vpnState) {
        val prev = prevVpnState
        prevVpnState = vpnState

        // Первый запуск (prev == null) — не трогаем, ipReady/disconnectIpReady уже true
        if (prev == null) return@LaunchedEffect

        // Реальный переход CONNECTING → ON (пользователь подключился)
        if (prev == VpnUiState.CONNECTING && vpnState == VpnUiState.ON) {
            ipReady = false
        }
        // Реальный переход OFF → CONNECTING (нажал подключить)
        if (prev == VpnUiState.OFF && vpnState == VpnUiState.CONNECTING) {
            ipReady = false
        }
    }

    // Визуальный стейт
    val visualVpnState = when {
        vpnState == VpnUiState.ON && !ipReady -> VpnUiState.CONNECTING
        vpnState == VpnUiState.OFF && !disconnectIpReady -> VpnUiState.CONNECTING
        else -> vpnState
    }

    val overlayAlpha by androidx.compose.animation.core.animateFloatAsState(
        targetValue = when (visualVpnState) {
            VpnUiState.ON -> 0.5f
            VpnUiState.CONNECTING -> 0.25f
            VpnUiState.OFF -> 0f
        },
        animationSpec = tween(800),
        label = "overlayAlpha"
    )

    Box(
        modifier = Modifier.fillMaxSize()
    ) {
        // ─── Background image (fullscreen, crop) ────
        Image(
            painter = painterResource(R.drawable.bg_main),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize()
        )

        // ─── Glass overlay (только при подключении) ──
        if (overlayAlpha > 0f) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Bg.copy(alpha = overlayAlpha))
            )
        }
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 28.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // ─── Top bar ─────────────────────────────
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(64.dp),
                contentAlignment = Alignment.Center
            ) {
                Row(horizontalArrangement = Arrangement.Center) {
                    Text(
                        "KitoFtor",
                        fontSize = 19.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color(0xFF00D26A)
                    )
                    Text(
                        "VPN",
                        fontSize = 19.sp,
                        fontWeight = FontWeight.Bold,
                        color = TextMain
                    )
                }

                Box(
                    modifier = Modifier.align(Alignment.CenterStart)
                ) {
                    SettingsButton(onClick = onOpenSettings)
                }
            }

            // ─── Центр ───────────────────────────────
            Column(
                modifier = Modifier.fillMaxWidth().weight(1f),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                when {
                    !hasConfig -> ImportPrompt(onImport = onImportConfig)

                    else -> PowerSection(
                        state = visualVpnState,
                        timerSeconds = timerSeconds,
                        errorText = errorText,
                        onToggle = { if (!(vpnState == VpnUiState.OFF && !disconnectIpReady)) onToggleVpn() },
                        onDismissError = onDismissError,
                    )
                }
            }
        }

        // ─── Нижняя секция: IP + Статус ─────────
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .padding(horizontal = 28.dp)
                .padding(bottom = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            BottomIpCard(
                vpnState = vpnState,
                onIpReady = { ipReady = true },
                onDisconnectIpReady = { disconnectIpReady = true }
            )
            Spacer(Modifier.height(8.dp))
            BottomStatusCard(
                vpnState = visualVpnState,
                timerSeconds = timerSeconds,
                isDisconnecting = vpnState == VpnUiState.OFF && !disconnectIpReady
            )
        }

        // ─── Toast импорта (оверлей снизу) ─────────
        if (importMessage != null) {
            ImportToast(
                message = importMessage,
                onDismiss = onDismissImportMessage,
                modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 180.dp)
            )
        }
    }
}

// ─── Status card ─────────────────────────────────────────

@Composable
private fun StatusRow(
    label: String,
    value: String,
    valueColor: androidx.compose.ui.graphics.Color,
    hasDivider: Boolean
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 14.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, fontSize = 15.sp, color = TextDim)
        Text(value, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = valueColor)
    }
    if (hasDivider) {
        Box(modifier = Modifier.fillMaxWidth().height(1.dp).background(Border))
    }
}

// ─── Центр ────────────────────────────────────────────────

/**
 * Фиксированная секция с кнопкой и подписями.
 *
 * Чтобы кнопка не прыгала при смене состояния — все блоки (status/hint/timer)
 * имеют фиксированные высоты. При переходе OFF → CONNECTING → ON сумма высот
 * не меняется.
 *
 * Раскладка (сверху вниз):
 *   power-btn (190) | 26 | status (30) | 6 | hint (22) | 4 | timer-slot (24)
 */
@Composable
private fun PowerSection(
    state: VpnUiState,
    timerSeconds: Long,
    errorText: String?,
    onToggle: () -> Unit,
    onDismissError: () -> Unit,
) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        PowerButton(state = state, onClick = onToggle)

        // Невидимый блок — резервирует высоту как раньше, чтобы кнопка не съезжала
        Spacer(Modifier.height(26.dp))
        Box(modifier = Modifier.alpha(0f)) {
            Column(
                modifier = Modifier
                    .padding(horizontal = 20.dp, vertical = 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Box(modifier = Modifier.height(32.dp))
                Spacer(Modifier.height(4.dp))
                Box(modifier = Modifier.height(22.dp))
            }
        }

        if (errorText != null) {
            Spacer(Modifier.height(14.dp))
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(10.dp))
                    .background(DangerBg06)
                    .border(1.dp, DangerBg12, RoundedCornerShape(10.dp))
                    .padding(horizontal = 14.dp, vertical = 10.dp)
                    .clickable(onClick = onDismissError)
            ) {
                Text(errorText, fontSize = 13.sp, color = Danger, textAlign = TextAlign.Center)
            }
        }
    }
}

@Composable
private fun PowerButton(state: VpnUiState, onClick: () -> Unit) {
    // Кнопка всегда одного цвета — как при OFF
    val fillColor = Surface
    val borderColor = Border
    val iconColor = TextMuted

    val infinite = rememberInfiniteTransition(label = "pb-infinite")

    // Pulse во время CONNECTING
    val pulse by infinite.animateFloat(
        initialValue = 1f,
        targetValue = if (state == VpnUiState.CONNECTING) 0.95f else 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(900),
            repeatMode = RepeatMode.Reverse
        ),
        label = "pulse"
    )

    // Вращение кольца при CONNECTING
    val ringRotation by infinite.animateFloat(
        initialValue = 0f,
        targetValue = if (state == VpnUiState.CONNECTING) 360f else 0f,
        animationSpec = infiniteRepeatable(
            animation = tween(1400, easing = androidx.compose.animation.core.LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "ring-rot"
    )

    // Glow alpha — мягкое свечение при ON (зелёный) и OFF (красный)
    val glowAlpha by infinite.animateFloat(
        initialValue = if (state == VpnUiState.ON || state == VpnUiState.OFF) 0.15f else 0f,
        targetValue = if (state == VpnUiState.ON || state == VpnUiState.OFF) 0.35f else 0f,
        animationSpec = infiniteRepeatable(
            animation = tween(2000),
            repeatMode = RepeatMode.Reverse
        ),
        label = "glow"
    )

    val interaction = remember { MutableInteractionSource() }

    Box(
        modifier = Modifier.size(210.dp),
        contentAlignment = Alignment.Center
    ) {
        // Glow-подсветка при ON (зелёный) или OFF (красный)
        if (state == VpnUiState.ON || state == VpnUiState.OFF) {
            val glowColor = if (state == VpnUiState.ON) Accent else Danger
            Box(
                modifier = Modifier
                    .size(200.dp)
                    .clip(CircleShape)
                    .background(glowColor.copy(alpha = glowAlpha))
            )
        }

        // Внешнее тонкое кольцо (всегда видно)
        Box(
            modifier = Modifier
                .size(205.dp)
                .border(1.dp, TextMuted.copy(alpha = 0.15f), CircleShape)
        )

        // Вращающееся кольцо при CONNECTING
        if (state == VpnUiState.CONNECTING) {
            androidx.compose.foundation.Canvas(
                modifier = Modifier.size(210.dp).graphicsRotate(ringRotation)
            ) {
                val strokeWidth = 3.dp.toPx()
                val diameter = size.minDimension - strokeWidth
                drawArc(
                    color = Color(0xFFFFB74D),
                    startAngle = -90f,
                    sweepAngle = 80f,
                    useCenter = false,
                    topLeft = androidx.compose.ui.geometry.Offset(strokeWidth / 2, strokeWidth / 2),
                    size = androidx.compose.ui.geometry.Size(diameter, diameter),
                    style = androidx.compose.ui.graphics.drawscope.Stroke(
                        width = strokeWidth,
                        cap = StrokeCap.Round
                    )
                )
            }
        }

        // Основная кнопка
        Box(
            modifier = Modifier
                .size(190.dp)
                .graphicsScale(pulse)
                .clip(CircleShape)
                .background(fillColor)
                .border(3.dp, borderColor, CircleShape)
                .clickable(
                    interactionSource = interaction,
                    indication = ripple(bounded = false, radius = 95.dp, color = TextMuted),
                    onClick = onClick
                ),
            contentAlignment = Alignment.Center
        ) {
            // Внутреннее декоративное кольцо
            Box(
                modifier = Modifier
                    .size(160.dp)
                    .border(1.dp, TextMuted.copy(alpha = 0.1f), CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Image(
                    imageVector = powerVector(iconColor),
                    contentDescription = "Power",
                    modifier = Modifier.size(60.dp)
                )
            }
        }
    }
}

private fun Modifier.graphicsRotate(degrees: Float): Modifier =
    this.then(Modifier.graphicsLayer(rotationZ = degrees))

private fun Modifier.graphicsScale(scale: Float): Modifier =
    this.then(Modifier.graphicsLayer(scaleX = scale, scaleY = scale))

@Composable
private fun ImportPrompt(onImport: () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        // ─── Status card (static size) ────────
        Box(contentAlignment = Alignment.Center) {
            Column(
                modifier = Modifier
                    .alpha(0f)
                    .padding(horizontal = 20.dp, vertical = 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Box(modifier = Modifier.height(32.dp), contentAlignment = Alignment.Center) {
                    Text("Не подключено", fontSize = 26.sp, fontWeight = FontWeight.Bold)
                }
                Spacer(Modifier.height(4.dp))
                Box(modifier = Modifier.height(22.dp), contentAlignment = Alignment.Center) {
                    Text("Нажмите для подключения", fontSize = 15.sp)
                }
            }
            Column(
                modifier = Modifier
                    .matchParentSize()
                    .clip(RoundedCornerShape(14.dp))
                    .background(Surface)
                    .border(1.dp, Border, RoundedCornerShape(14.dp))
                    .padding(horizontal = 20.dp, vertical = 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Box(modifier = Modifier.height(32.dp), contentAlignment = Alignment.Center) {
                    Text("Нет конфига", fontSize = 26.sp, fontWeight = FontWeight.Bold, color = TextMuted)
                }
                Spacer(Modifier.height(4.dp))
                Box(modifier = Modifier.height(22.dp), contentAlignment = Alignment.Center) {
                    Text("Загрузите .conf файл", fontSize = 15.sp, color = TextMuted)
                }
            }
        }

        Spacer(Modifier.height(22.dp))
        // Полноценная кнопка вместо маленькой ссылки — удобнее на телефоне
        Box(
            modifier = Modifier
                .height(54.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(Accent)
                .clickable(onClick = onImport)
                .padding(horizontal = 28.dp),
            contentAlignment = Alignment.Center
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Image(
                    imageVector = uploadVector(Bg),
                    contentDescription = null,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(Modifier.width(10.dp))
                Text(
                    "Загрузить конфигурацию",
                    fontSize = 17.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = Bg
                )
            }
        }
    }
}

/**
 * Toast импорта — показывается внизу экрана, автозакрывается через 4 секунды.
 * Цвет зависит от содержимого (успех/ошибка).
 */
@Composable
internal fun ImportToast(
    message: String,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val isSuccess = message.contains("сохранена", ignoreCase = true)
    val bgC = if (isSuccess) Surface else DangerBg06
    val borderC = if (isSuccess) Border else DangerBg12
    val textC = if (isSuccess) Accent else Danger

    LaunchedEffect(message) {
        delay(4000)
        onDismiss()
    }

    Row(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(bgC)
            .border(1.dp, borderC, RoundedCornerShape(12.dp))
            .padding(horizontal = 20.dp, vertical = 14.dp)
            .clickable(onClick = onDismiss),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (isSuccess) {
            Image(
                imageVector = checkVector(Accent),
                contentDescription = null,
                modifier = Modifier.size(18.dp)
            )
            Spacer(Modifier.width(10.dp))
        }
        Text(message, fontSize = 14.sp, color = textC)
    }
}

// ─── Кнопка настроек ─────────────────────────────────────

@Composable
private fun SettingsButton(onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    Box(
        modifier = Modifier
            .size(30.dp)
            .clip(RoundedCornerShape(12.dp))
            .clickable(
                interactionSource = interaction,
                indication = ripple(color = TextDim, bounded = true),
                onClick = onClick
            ),
        contentAlignment = Alignment.Center
    ) {
        Image(
            imageVector = gearVector(TextDim),
            contentDescription = "Настройки",
            modifier = Modifier.size(30.dp)
        )
    }
}

// ─── Утилиты ──────────────────────────────────────────────

// ─── Нижние карточки ──────────────────────────────────────

@Composable
private fun BottomIpCard(vpnState: VpnUiState, onIpReady: () -> Unit = {}, onDisconnectIpReady: () -> Unit = {}) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val cachedIp = remember { `fun`.kitoftorvpn.android.settings.AppPreferences.getLastIp(context) }
    val cachedVpnOn = remember { `fun`.kitoftorvpn.android.settings.AppPreferences.getLastVpnOn(context) }

    // Начальное значение: если состояние совпадает с кэшем — показываем кэш, иначе "..."
    val initialIp = if (cachedIp != null && ((vpnState == VpnUiState.ON) == cachedVpnOn)) cachedIp else "..."
    val initialIsVpn = if (cachedIp != null && ((vpnState == VpnUiState.ON) == cachedVpnOn)) cachedVpnOn else vpnState == VpnUiState.ON

    var currentIp by remember { mutableStateOf(initialIp) }
    var isVpnIp by remember { mutableStateOf(initialIsVpn) }

    var firstRun by remember { mutableStateOf(true) }

    LaunchedEffect(vpnState) {
        if (vpnState == VpnUiState.CONNECTING) return@LaunchedEffect
        val wasFirst = firstRun
        firstRun = false

        if (vpnState == VpnUiState.OFF) {
            if (!wasFirst) {
                currentIp = "..."
                isVpnIp = false
            }
            // Ждём, пока туннель реально остановится, иначе узнаем не родной IP.
            `fun`.kitoftorvpn.android.vpn.VpnRepository.tunnelStopping
                .first { stopping -> !stopping }
        }

        kotlinx.coroutines.delay(if (vpnState == VpnUiState.ON) 1500L else 500L)

        val attempts = if (vpnState == VpnUiState.ON) 2 else 3
        var ip: String? = null
        for (i in 0 until attempts) {
            ip = fetchPublicIp()
            if (ip != null) break
            if (i < attempts - 1) kotlinx.coroutines.delay(800L)
        }

        if (ip != null) {
            currentIp = ip
            isVpnIp = vpnState == VpnUiState.ON
            `fun`.kitoftorvpn.android.settings.AppPreferences.saveIpState(context, ip, vpnState == VpnUiState.ON)
        } else {
            currentIp = "—"
        }
        if (vpnState == VpnUiState.ON) onIpReady()
        if (vpnState == VpnUiState.OFF) onDisconnectIpReady()
    }

    val flag = if (isVpnIp) "\uD83C\uDDF3\uD83C\uDDF1" else "\uD83C\uDDF7\uD83C\uDDFA"
    val country = if (isVpnIp) "NL" else "RU"

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(Surface)
            .border(1.dp, Border, RoundedCornerShape(14.dp))
            .padding(horizontal = 20.dp, vertical = 14.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            Text("Ваш IP — ", fontSize = 14.sp, color = TextDim)
            Text(currentIp, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = TextMain)
            Text("  $flag $country", fontSize = 14.sp, color = TextMain)
        }
    }
}

/** Внешний IP с короткими таймаутами, чтобы не висеть, если сеть ещё не готова. */
private suspend fun fetchPublicIp(): String? =
    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        var conn: java.net.HttpURLConnection? = null
        try {
            conn = (java.net.URL("https://api.ipify.org").openConnection() as java.net.HttpURLConnection).apply {
                connectTimeout = 4000
                readTimeout = 4000
            }
            conn.inputStream.bufferedReader().use { it.readText() }.trim().ifBlank { null }
        } catch (_: Exception) {
            null
        } finally {
            conn?.disconnect()
        }
    }

@Composable
private fun BottomStatusCard(vpnState: VpnUiState, timerSeconds: Long, isDisconnecting: Boolean = false) {
    val statusText = when {
        isDisconnecting && vpnState == VpnUiState.CONNECTING -> "Отключение..."
        vpnState == VpnUiState.ON -> "Подключено"
        vpnState == VpnUiState.CONNECTING -> "Подключение..."
        else -> "Не подключено"
    }
    val hintText = when {
        isDisconnecting && vpnState == VpnUiState.CONNECTING -> "Разрываем соединение с VPN"
        vpnState == VpnUiState.CONNECTING -> "Устанавливаем соединение с VPN"
        vpnState == VpnUiState.OFF -> "Нажмите для подключения"
        vpnState == VpnUiState.ON -> formatTimer(timerSeconds)
        else -> ""
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(Surface)
            .border(1.dp, Border, RoundedCornerShape(14.dp))
            .padding(horizontal = 20.dp, vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(statusText, fontSize = 18.sp, fontWeight = FontWeight.Bold, color = TextMain)
        Spacer(Modifier.height(2.dp))
        Text(hintText, fontSize = if (vpnState == VpnUiState.ON) 20.sp else 14.sp, color = TextMain)
    }
}

private fun formatTimer(seconds: Long): String {
    val days = seconds / 86400
    val h = (seconds % 86400) / 3600
    val m = (seconds % 3600) / 60
    val s = seconds % 60
    val hms = "%02d:%02d:%02d".format(h, m, s)
    return if (days > 0) {
        val dayWord = when {
            days % 100 in 11..19 -> "дней"
            days % 10 == 1L -> "день"
            days % 10 in 2..4 -> "дня"
            else -> "дней"
        }
        "$days $dayWord $hms"
    } else {
        hms
    }
}

// ─── Icons ────────────────────────────────────────────────

private fun powerVector(color: androidx.compose.ui.graphics.Color): ImageVector =
    ImageVector.Builder(
        name = "Power", defaultWidth = 24.dp, defaultHeight = 24.dp,
        viewportWidth = 24f, viewportHeight = 24f
    ).path(
        stroke = SolidColor(color),
        strokeLineWidth = 2f,
        strokeLineCap = StrokeCap.Round,
        strokeLineJoin = StrokeJoin.Round,
        pathFillType = PathFillType.NonZero,
    ) {
        moveTo(18.36f, 6.64f)
        arcToRelative(9f, 9f, 0f, true, true, -12.73f, 0f)
        moveTo(12f, 2f)
        verticalLineTo(12f)
    }.build()

private fun uploadVector(color: androidx.compose.ui.graphics.Color): ImageVector =
    ImageVector.Builder(
        name = "Upload", defaultWidth = 24.dp, defaultHeight = 24.dp,
        viewportWidth = 24f, viewportHeight = 24f
    ).path(
        stroke = SolidColor(color),
        strokeLineWidth = 2f,
        strokeLineCap = StrokeCap.Round,
        strokeLineJoin = StrokeJoin.Round,
    ) {
        moveTo(21f, 15f); verticalLineTo(19f)
        arcToRelative(2f, 2f, 0f, false, true, -2f, 2f)
        horizontalLineTo(5f)
        arcToRelative(2f, 2f, 0f, false, true, -2f, -2f)
        verticalLineTo(15f)
        moveTo(17f, 8f); lineTo(12f, 3f); lineTo(7f, 8f)
        moveTo(12f, 3f); verticalLineTo(15f)
    }.build()

private fun trashVector(color: androidx.compose.ui.graphics.Color): ImageVector =
    ImageVector.Builder(
        name = "Trash", defaultWidth = 24.dp, defaultHeight = 24.dp,
        viewportWidth = 24f, viewportHeight = 24f
    ).path(
        stroke = SolidColor(color),
        strokeLineWidth = 2f,
        strokeLineCap = StrokeCap.Round,
        strokeLineJoin = StrokeJoin.Round,
    ) {
        moveTo(3f, 6f); lineTo(5f, 6f); lineTo(21f, 6f)
        moveTo(19f, 6f)
        lineToRelative(-1f, 14f)
        arcToRelative(2f, 2f, 0f, false, true, -2f, 2f)
        horizontalLineTo(8f)
        arcToRelative(2f, 2f, 0f, false, true, -2f, -2f)
        lineTo(5f, 6f)
    }.build()

private fun gearVector(color: androidx.compose.ui.graphics.Color): ImageVector =
    ImageVector.Builder(
        name = "Gear", defaultWidth = 24.dp, defaultHeight = 24.dp,
        viewportWidth = 24f, viewportHeight = 24f
    ).addPath(
        pathData = androidx.compose.ui.graphics.vector.PathParser().parsePathString(
            "M19.14,12.94c0.04,-0.3 0.06,-0.61 0.06,-0.94c0,-0.32 -0.02,-0.64 -0.07,-0.94l2.03,-1.58" +
            "c0.18,-0.14 0.23,-0.41 0.12,-0.61l-1.92,-3.32c-0.12,-0.22 -0.37,-0.29 -0.59,-0.22l-2.39,0.96" +
            "c-0.5,-0.38 -1.03,-0.7 -1.62,-0.94L14.4,2.81c-0.04,-0.24 -0.24,-0.41 -0.48,-0.41h-3.84" +
            "c-0.24,0 -0.43,0.17 -0.47,0.41L9.25,5.35C8.66,5.59 8.12,5.92 7.63,6.29L5.24,5.33" +
            "c-0.22,-0.08 -0.47,0 -0.59,0.22L2.74,8.87C2.62,9.08 2.66,9.34 2.86,9.48l2.03,1.58" +
            "C4.84,11.36 4.8,11.69 4.8,12s0.02,0.64 0.07,0.94l-2.03,1.58c-0.18,0.14 -0.23,0.41 -0.12,0.61" +
            "l1.92,3.32c0.12,0.22 0.37,0.29 0.59,0.22l2.39,-0.96c0.5,0.38 1.03,0.7 1.62,0.94l0.36,2.54" +
            "c0.05,0.24 0.24,0.41 0.48,0.41h3.84c0.24,0 0.44,-0.17 0.47,-0.41l0.36,-2.54" +
            "c0.59,-0.24 1.13,-0.56 1.62,-0.94l2.39,0.96c0.22,0.08 0.47,0 0.59,-0.22l1.92,-3.32" +
            "c0.12,-0.22 0.07,-0.47 -0.12,-0.61L19.14,12.94z" +
            "M12,15.6c-1.98,0 -3.6,-1.62 -3.6,-3.6s1.62,-3.6 3.6,-3.6s3.6,1.62 3.6,3.6S13.98,15.6 12,15.6z"
        ).toNodes(),
        fill = SolidColor(color),
    ).build()

private fun loginVector(color: androidx.compose.ui.graphics.Color): ImageVector =
    ImageVector.Builder(
        name = "Login", defaultWidth = 24.dp, defaultHeight = 24.dp,
        viewportWidth = 24f, viewportHeight = 24f
    ).path(
        stroke = SolidColor(color),
        strokeLineWidth = 2f,
        strokeLineCap = StrokeCap.Round,
        strokeLineJoin = StrokeJoin.Round,
    ) {
        moveTo(15f, 3f)
        horizontalLineTo(19f)
        arcToRelative(2f, 2f, 0f, false, true, 2f, 2f)
        verticalLineTo(19f)
        arcToRelative(2f, 2f, 0f, false, true, -2f, 2f)
        horizontalLineTo(15f)
        moveTo(10f, 17f); lineTo(15f, 12f); lineTo(10f, 7f)
        moveTo(15f, 12f); lineTo(3f, 12f)
    }.build()

private fun logoutVector(color: androidx.compose.ui.graphics.Color): ImageVector =
    ImageVector.Builder(
        name = "Logout", defaultWidth = 24.dp, defaultHeight = 24.dp,
        viewportWidth = 24f, viewportHeight = 24f
    ).path(
        stroke = SolidColor(color),
        strokeLineWidth = 2f,
        strokeLineCap = StrokeCap.Round,
        strokeLineJoin = StrokeJoin.Round,
    ) {
        moveTo(9f, 21f)
        horizontalLineTo(5f)
        arcToRelative(2f, 2f, 0f, false, true, -2f, -2f)
        verticalLineTo(5f)
        arcToRelative(2f, 2f, 0f, false, true, 2f, -2f)
        horizontalLineTo(9f)
        moveTo(16f, 17f); lineTo(21f, 12f); lineTo(16f, 7f)
        moveTo(21f, 12f); lineTo(9f, 12f)
    }.build()

private fun checkVector(color: androidx.compose.ui.graphics.Color): ImageVector =
    ImageVector.Builder(
        name = "Check", defaultWidth = 24.dp, defaultHeight = 24.dp,
        viewportWidth = 24f, viewportHeight = 24f
    ).path(
        stroke = SolidColor(color),
        strokeLineWidth = 2.5f,
        strokeLineCap = StrokeCap.Round,
        strokeLineJoin = StrokeJoin.Round,
    ) {
        moveTo(20f, 6f); lineTo(9f, 17f); lineTo(4f, 12f)
    }.build()

// ─── Helpers ────────────────────────────────────────────

/**
 * Форматирует оставшееся время подписки в живой счётчик:
 *   > 1 дня:    "29 дней 21:34:52"
 *   < 1 дня:    "21:34:52"
 *   < 1 часа:   "34:52"
 *   < 1 минуты: "52 сек"
 *   истекла:    "0"
 */
internal fun formatRemaining(totalSeconds: Long): String {
    if (totalSeconds <= 0L) return "0"
    val days = totalSeconds / 86400L
    val hours = (totalSeconds % 86400L) / 3600L
    val minutes = (totalSeconds % 3600L) / 60L
    val seconds = totalSeconds % 60L
    val hms = "%02d:%02d:%02d".format(hours, minutes, seconds)
    return when {
        days > 0L -> "${days} ${pluralDays(days)} $hms"
        hours > 0L -> hms
        minutes > 0L -> "%02d:%02d".format(minutes, seconds)
        else -> "$seconds сек"
    }
}

private fun pluralDays(n: Long): String {
    val mod100 = n % 100
    val mod10 = n % 10
    return when {
        mod100 in 11..14 -> "дней"
        mod10 == 1L -> "день"
        mod10 in 2L..4L -> "дня"
        else -> "дней"
    }
}

