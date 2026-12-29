package `fun`.kitoftorvpn.android

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import `fun`.kitoftorvpn.android.BuildConfig
import `fun`.kitoftorvpn.android.storage.ConfigStore
import `fun`.kitoftorvpn.android.ui.screens.AppExclusionScreen
import `fun`.kitoftorvpn.android.ui.screens.MainScreen
import `fun`.kitoftorvpn.android.ui.screens.SettingsScreen
import `fun`.kitoftorvpn.android.ui.screens.WhitelistScreen
import `fun`.kitoftorvpn.android.update.UpdateChecker
import `fun`.kitoftorvpn.android.update.UpdateDialog
import `fun`.kitoftorvpn.android.update.UpdateInstaller
import `fun`.kitoftorvpn.android.ui.theme.Bg
import `fun`.kitoftorvpn.android.ui.theme.KitoFtorVPNTheme
import `fun`.kitoftorvpn.android.vpn.VpnRepository
import `fun`.kitoftorvpn.android.vpn.VpnState
import kotlinx.coroutines.launch

private val APP_VERSION: String = BuildConfig.VERSION_NAME

private object Routes {
    const val MAIN = "main"
    const val SETTINGS = "settings"
    const val WHITELIST = "whitelist"
    const val APP_EXCLUSIONS = "app_exclusions"
}

/** Переход только если текущий экран полностью показан — защита от быстрых повторных нажатий. */
private fun NavHostController.safeNavigate(route: String) {
    if (currentBackStackEntry?.lifecycle?.currentState == Lifecycle.State.RESUMED) {
        navigate(route) { launchSingleTop = true }
    }
}

/** Возврат назад: не чаще одного раза на экран и никогда не убирает главный экран. */
private fun NavHostController.safePopBack() {
    if (currentBackStackEntry?.lifecycle?.currentState == Lifecycle.State.RESUMED &&
        previousBackStackEntry != null
    ) {
        popBackStack()
    }
}

class MainActivity : ComponentActivity() {

    // Launcher для запроса POST_NOTIFICATIONS (Android 13+). Результат нам
    // не важен — либо юзер разрешил (уведомление покажется), либо нет
    // (приложение всё равно работает, просто без notification).
    private val notificationPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { /* ignore */ }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // На Android 13+ без явного разрешения уведомления не показываются.
        // Спросим при первом запуске (система сама покажет диалог один раз;
        // если юзер откажется — второй раз не покажет, это нормально).
        requestNotificationPermissionIfNeeded()

        setContent {
            KitoFtorVPNTheme {
                Scaffold(
                    modifier = Modifier.fillMaxSize(),
                    containerColor = Bg
                ) { innerPadding ->
                    val navController = rememberNavController()
                    AppNavHost(
                        navController = navController,
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(innerPadding)
                            .background(Bg)
                    )
                }
            }
        }
    }

    private fun requestNotificationPermissionIfNeeded() {
        // До Android 13 разрешение не требуется — уведомления работают из коробки.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        val already = ContextCompat.checkSelfPermission(
            this, Manifest.permission.POST_NOTIFICATIONS
        ) == PackageManager.PERMISSION_GRANTED
        if (already) return
        notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
    }
}

@Composable
private fun AppNavHost(
    navController: NavHostController,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current

    // Проверка обновления через GitHub Releases API. Запускается при первом запуске
    // приложения (один раз). Если найдена более новая версия — показывается диалог.
    var updateInfo by androidx.compose.runtime.remember {
        androidx.compose.runtime.mutableStateOf<UpdateChecker.UpdateInfo?>(null)
    }
    var updateDismissed by androidx.compose.runtime.remember {
        androidx.compose.runtime.mutableStateOf(false)
    }
    LaunchedEffect(Unit) {
        val latest = UpdateChecker.fetchLatest() ?: return@LaunchedEffect
        if (UpdateChecker.isNewer(APP_VERSION, latest.versionName)) {
            updateInfo = latest
        }
    }

    val info = updateInfo
    if (info != null && !updateDismissed) {
        val scope = rememberCoroutineScope()
        UpdateDialog(
            info = info,
            currentVersion = APP_VERSION,
            onUpdate = {
                scope.launch {
                    val file = UpdateInstaller.download(context, info.apkUrl)
                    if (file != null) {
                        UpdateInstaller.install(context, file)
                    }
                }
            },
            onDismiss = {
                updateDismissed = true
                UpdateInstaller.reset()
            }
        )
    }
    NavHost(
        navController = navController,
        startDestination = Routes.MAIN,
        modifier = modifier
    ) {
        composable(Routes.MAIN) {
            MainScreen(
                appVersion = APP_VERSION,
                onOpenSettings = { navController.safeNavigate(Routes.SETTINGS) },
            )
        }

        composable(Routes.SETTINGS) {
            SettingsScreen(
                appVersion = APP_VERSION,
                onBack = { navController.safePopBack() },
                onOpenWhitelist = { navController.safeNavigate(Routes.WHITELIST) },
                onOpenAppExclusions = { navController.safeNavigate(Routes.APP_EXCLUSIONS) }
            )
        }

        composable(Routes.WHITELIST) {
            val context = LocalContext.current
            val scope = rememberCoroutineScope()
            WhitelistScreen(
                onBack = { navController.safePopBack() },
                onSaved = { entries ->
                    // После сохранения — если VPN активен, переподключаем с новым whitelist.
                    scope.launch {
                        if (VpnRepository.state.value == VpnState.ON) {
                            VpnRepository.disconnect()
                            val raw = ConfigStore.loadConfig(context)
                            if (!raw.isNullOrBlank()) {
                                val withWl = if (entries.isEmpty()) raw else {
                                    try {
                                        `fun`.kitoftorvpn.android.whitelist.WhitelistEngine
                                            .applyToConfig(raw, entries)
                                    } catch (_: Exception) { raw }
                                }
                                val exclusions = `fun`.kitoftorvpn.android.perapp.AppExclusionStore.load(context)
                                val finalConf = applyExclusions(withWl, exclusions)
                                VpnRepository.connect(context, finalConf)
                            }
                        }
                    }
                    navController.safePopBack()
                }
            )
        }

        composable(Routes.APP_EXCLUSIONS) {
            val context = LocalContext.current
            val scope = rememberCoroutineScope()
            AppExclusionScreen(
                onBack = { navController.safePopBack() },
                onChanged = {
                    // Если VPN активен — переподключаем с новыми исключениями.
                    scope.launch {
                        if (VpnRepository.state.value == VpnState.ON) {
                            VpnRepository.disconnect()
                            val raw = ConfigStore.loadConfig(context)
                            if (!raw.isNullOrBlank()) {
                                val entries = `fun`.kitoftorvpn.android.whitelist.WhitelistStore.load(context)
                                val withWl = if (entries.isEmpty()) raw else {
                                    try {
                                        `fun`.kitoftorvpn.android.whitelist.WhitelistEngine
                                            .applyToConfig(raw, entries)
                                    } catch (_: Exception) { raw }
                                }
                                val exclusions = `fun`.kitoftorvpn.android.perapp.AppExclusionStore.load(context)
                                val finalConf = applyExclusions(withWl, exclusions)
                                VpnRepository.connect(context, finalConf)
                            }
                        }
                    }
                }
            )
        }
    }
}

/**
 * Вставляет ExcludedApplications = pkg1, pkg2 в секцию [Interface] конфига.
 * Движок парсит это поле и применяет через VpnService.Builder.addDisallowedApplication.
 */
internal fun applyExclusions(confText: String, excluded: Set<String>): String {
    if (excluded.isEmpty()) return confText
    val lines = confText.split(Regex("""\r?\n""")).toMutableList()
    // Убираем существующую строку, если была.
    lines.removeAll { it.trim().startsWith("ExcludedApplications", ignoreCase = true) }
    // Находим конец секции [Interface] — это первая строка [Peer] или конец файла.
    var interfaceStart = -1
    var insertAt = lines.size
    for (i in lines.indices) {
        val t = lines[i].trim()
        if (t.equals("[Interface]", ignoreCase = true)) interfaceStart = i
        else if (interfaceStart >= 0 && t.startsWith("[")) { insertAt = i; break }
    }
    if (interfaceStart < 0) return confText
    lines.add(insertAt, "ExcludedApplications = " + excluded.joinToString(", "))
    return lines.joinToString("\n")
}
