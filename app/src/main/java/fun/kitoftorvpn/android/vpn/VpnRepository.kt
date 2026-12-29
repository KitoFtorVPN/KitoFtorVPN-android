package `fun`.kitoftorvpn.android.vpn

import android.content.Context
import android.util.Log
import com.wgtunnel.backend.Tunnel
import com.wgtunnel.backend.TunnelBackend
import com.wgtunnel.backend.model.BackendMode
import com.wgtunnel.backend.state.BackendStatus
import com.wgtunnel.parser.Config
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicInteger

enum class VpnState { OFF, CONNECTING, ON }

/**
 * Singleton-репозиторий VPN. Почему singleton, а не поле ViewModel:
 *   - ViewModel пересоздаётся при смене конфигурации, туннель должен жить дольше.
 *   - Движок (WG Tunnel Core) нельзя создавать повторно.
 *
 * Движок сам следит за сменой сети (Wi-Fi <-> мобильная связь) и сам
 * переподключает туннель, поэтому ручного мониторинга сети здесь больше нет.
 */
object VpnRepository {

    private const val TAG = "VpnRepository"

    /** Если за это время туннель не стал рабочим — считаем, что подключиться не удалось. */
    private const val CONNECT_TIMEOUT_MS = 30_000L
    private const val CONNECT_FAILED_TEXT = "Не удалось подключиться. Проверьте конфигурацию и интернет."
    internal const val TUNNEL_ID = 1

    private val _state = MutableStateFlow(VpnState.OFF)
    val state: StateFlow<VpnState> = _state.asStateFlow()

    private val _connectedAt = MutableStateFlow<Long?>(null)
    val connectedAt: StateFlow<Long?> = _connectedAt.asStateFlow()

    private val _lastError = MutableStateFlow<String?>(null)
    val lastError: StateFlow<String?> = _lastError.asStateFlow()

    private var backend: TunnelBackend? = null
    private var appContext: Context? = null

    // Помечаем отключение как инициированное пользователем. Если переход
    // ON -> OFF случится без флага — это неожиданный разрыв, показываем уведомление.
    @Volatile private var userInitiatedDisconnect = false

    // true, пока идёт connect(): в это время пустой статус движка не считаем «выключено».
    @Volatile private var connecting = false

    // true, когда туннель хотя бы раз подтвердил рабочее соединение (handshake прошёл).
    @Volatile private var sessionEstablished = false

    // Номер попытки подключения. Любое connect()/disconnect() увеличивает его —
    // так устаревшая попытка понимает, что её отменили, и сама сворачивается.
    private val connectEpoch = AtomicInteger(0)

    // >0, пока мы сами останавливаем туннель: промежуточные статусы движка игнорируем,
    // чтобы UI не показал «отключено», пока трафик ещё идёт через VPN.
    private val stopping = AtomicInteger(0)

    private val _tunnelStopping = MutableStateFlow(false)
    /** true, пока туннель реально останавливается (интерфейс ещё может быть поднят). */
    val tunnelStopping: StateFlow<Boolean> = _tunnelStopping.asStateFlow()

    private fun beginStopping() {
        stopping.incrementAndGet()
        _tunnelStopping.value = true
    }

    private fun endStopping() {
        if (stopping.decrementAndGet() <= 0) _tunnelStopping.value = false
    }

    private val repoScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val tunnel = KitoTunnel()

    @Synchronized
    private fun ensureBackend(context: Context): TunnelBackend {
        val app = context.applicationContext
        appContext = app
        backend?.let { return it }
        val provider = KitoAppProvider(app)
        val monitor = KitoNetworkMonitor(app)
        val b = TunnelBackend(repoScope, provider, monitor)
        backend = b
        repoScope.launch {
            b.status.collect { applyStatus(it) }
        }
        return b
    }

    /** Переводит состояние движка в понятные UI состояния OFF / CONNECTING / ON. */
    private fun applyStatus(status: BackendStatus) {
        if (stopping.get() > 0) return
        val active = status.activeTunnels[TUNNEL_ID]
        if (active == null && connecting) return

        val newState = when (active?.transportState) {
            null -> VpnState.OFF
            Tunnel.State.Starting -> VpnState.CONNECTING
            // Интерфейс поднят и handshake с сервером прошёл — реально подключено.
            is Tunnel.State.Up.Healthy -> {
                sessionEstablished = true
                VpnState.ON
            }
            // Интерфейс поднят, но сервер не отвечает.
            is Tunnel.State.Up.HandshakeFailure -> {
                if (sessionEstablished) {
                    // Связь была и временно пропала: движок сам восстановит туннель.
                    VpnState.ON
                } else {
                    // Первое подключение не удалось (нерабочий конфиг / нет связи с сервером).
                    failConnection(connectEpoch.get())
                    return
                }
            }
            Tunnel.State.Stopping, Tunnel.State.Down -> VpnState.OFF
        }

        val old = _state.value
        if (newState == old) return
        Log.d(TAG, "State: $old -> $newState")

        when (newState) {
            VpnState.ON -> {
                if (_connectedAt.value == null) {
                    _connectedAt.value = active?.uptime ?: System.currentTimeMillis()
                }
            }
            VpnState.OFF -> {
                _connectedAt.value = null
                // Неожиданный разрыв: был ON, сейчас OFF, и это не пользователь.
                if (old == VpnState.ON && !userInitiatedDisconnect) {
                    appContext?.let {
                        `fun`.kitoftorvpn.android.notifications.VpnDisconnectNotifier.notifyDropped(it)
                    }
                }
                userInitiatedDisconnect = false
            }
            VpnState.CONNECTING -> {}
        }
        _state.value = newState
        appContext?.let { requestTileRefresh(it) }
    }

    suspend fun connect(context: Context, configText: String) {
        withContext(Dispatchers.IO) {
            val epoch = connectEpoch.incrementAndGet()
            _lastError.value = null
            userInitiatedDisconnect = false
            sessionEstablished = false
            connecting = true
            _state.value = VpnState.CONNECTING
            try {
                val config = Config.parseQuickString(configText)
                config.validate()
                val b = ensureBackend(context)
                b.start(tunnel, BackendMode.Vpn(config)).getOrThrow()
                connecting = false

                // Пользователь нажал «отмена», пока туннель поднимался.
                if (connectEpoch.get() != epoch) {
                    stopTunnelQuietly()
                    return@withContext
                }

                applyStatus(b.status.value)
                Log.d(TAG, "Connect requested")

                // Страховка: если ни успеха, ни ошибки от движка так и не пришло.
                repoScope.launch {
                    delay(CONNECT_TIMEOUT_MS)
                    if (connectEpoch.get() == epoch && _state.value == VpnState.CONNECTING) {
                        Log.w(TAG, "connect timeout")
                        failConnection(epoch)
                    }
                }
            } catch (e: Exception) {
                Log.e(TAG, "connect failed", e)
                connecting = false
                if (connectEpoch.get() == epoch) {
                    _lastError.value = e.message ?: "Ошибка подключения"
                    userInitiatedDisconnect = true
                    _state.value = VpnState.OFF
                    _connectedAt.value = null
                }
            } finally {
                connecting = false
            }
        }
    }

    /** Подключиться не получилось: гасим туннель, возвращаем состояние «отключено» и показываем ошибку. */
    private fun failConnection(epoch: Int) {
        repoScope.launch {
            if (connectEpoch.get() != epoch) return@launch
            // Больше не даём этой попытке ничего менять.
            connectEpoch.incrementAndGet()
            userInitiatedDisconnect = true
            sessionEstablished = false
            Log.w(TAG, "Connection failed, stopping tunnel")
            beginStopping()
            try {
                _lastError.value = CONNECT_FAILED_TEXT
                _connectedAt.value = null
                _state.value = VpnState.OFF
                appContext?.let { requestTileRefresh(it) }
                try {
                    backend?.stop(TUNNEL_ID)
                } catch (e: Exception) {
                    Log.e(TAG, "stop failed", e)
                }
            } finally {
                endStopping()
            }
        }
    }

    private suspend fun stopTunnelQuietly() {
        beginStopping()
        try {
            backend?.stop(TUNNEL_ID)
        } catch (e: Exception) {
            Log.e(TAG, "stop failed", e)
        } finally {
            endStopping()
        }
    }

    /** Отключение. Работает и для уже включённого VPN, и для отмены идущего подключения. */
    suspend fun disconnect() {
        withContext(Dispatchers.IO) {
            connectEpoch.incrementAndGet()
            userInitiatedDisconnect = true
            sessionEstablished = false
            // Сначала сразу показываем «отключено» (интерфейс не ждёт), потом гасим туннель.
            beginStopping()
            try {
                _connectedAt.value = null
                _state.value = VpnState.OFF
                appContext?.let { requestTileRefresh(it) }
                try {
                    backend?.stop(TUNNEL_ID)
                } catch (e: Exception) {
                    Log.e(TAG, "disconnect failed", e)
                }
            } finally {
                endStopping()
            }
        }
    }

    fun clearError() {
        _lastError.value = null
    }

    /**
     * Пинг системы, чтобы Quick Settings Tile запросила обновление даже при
     * закрытой шторке.
     */
    internal fun requestTileRefresh(ctx: Context) {
        try {
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.N) {
                android.service.quicksettings.TileService.requestListeningState(
                    ctx,
                    android.content.ComponentName(ctx, VpnTileService::class.java)
                )
            }
        } catch (e: Exception) {
            Log.w(TAG, "requestListeningState failed", e)
        }
    }
}
