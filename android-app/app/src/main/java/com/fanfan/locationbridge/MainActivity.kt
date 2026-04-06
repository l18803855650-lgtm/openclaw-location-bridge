package ai.openclaw.locationbridge

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import ai.openclaw.locationbridge.ui.theme.LocationBridgeTheme
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            LocationBridgeTheme {
                Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    LocationBridgeScreen()
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LocationBridgeScreen() {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var config by remember { mutableStateOf(BridgePrefs.loadConfig(context)) }
    var serverUrl by remember { mutableStateOf(config.baseUrl) }
    var token by remember { mutableStateOf(config.token) }
    var deviceId by remember { mutableStateOf(config.deviceId) }
    var lastStatus by remember { mutableStateOf(BridgePrefs.getLastStatus(context)) }
    var serviceEnabled by remember { mutableStateOf(BridgePrefs.isServiceEnabled(context)) }
    var lastLocation by remember { mutableStateOf(BridgePrefs.loadLastLocation(context)) }

    fun refresh() {
        config = BridgePrefs.loadConfig(context)
        serverUrl = config.baseUrl
        token = config.token
        deviceId = config.deviceId
        lastStatus = BridgePrefs.getLastStatus(context)
        serviceEnabled = BridgePrefs.isServiceEnabled(context)
        lastLocation = BridgePrefs.loadLastLocation(context)
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) {
        val hint = if (!context.hasBackgroundLocationPermission()) {
            "前台权限已申请；后台定位请到系统权限里改成“始终允许”"
        } else {
            "权限状态已刷新"
        }
        BridgePrefs.setLastStatus(context, hint)
        refresh()
    }

    LaunchedEffect(Unit) { refresh() }

    DisposableEffect(lifecycleOwner) {
        val observer = object : DefaultLifecycleObserver {
            override fun onResume(owner: LifecycleOwner) {
                refresh()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    Scaffold(
        topBar = {
            TopAppBar(title = { Text("定位桥") })
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(16.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("当前状态", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text(if (serviceEnabled) "服务：运行中" else "服务：未启动")
                    Text("最近状态：$lastStatus")
                    PermissionLine("前台定位", context.hasFineLocationPermission())
                    PermissionLine("后台定位", context.hasBackgroundLocationPermission())
                    PermissionLine("通知", context.hasNotificationPermission())
                }
            }

            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("连接配置", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    OutlinedTextField(
                        value = serverUrl,
                        onValueChange = { serverUrl = it },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("服务器地址") },
                        singleLine = true,
                    )
                    OutlinedTextField(
                        value = token,
                        onValueChange = { token = it },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("令牌") },
                        singleLine = true,
                    )
                    OutlinedTextField(
                        value = deviceId,
                        onValueChange = { deviceId = it },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("设备 ID") },
                        singleLine = true,
                    )
                    Text(
                        "公开版默认不预填服务器地址和令牌；你需要填自己的服务地址、令牌和设备 ID。",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }

            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("操作", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Button(onClick = {
                            BridgePrefs.saveConfig(context, BridgeConfig(serverUrl.trim(), token.trim(), deviceId.trim()))
                            BridgePrefs.setServiceEnabled(context, true)
                            startBridgeService(context, LocationBridgeService.ACTION_START)
                            refresh()
                        }) {
                            Text("保存并启动")
                        }
                        Button(onClick = {
                            BridgePrefs.saveConfig(context, BridgeConfig(serverUrl.trim(), token.trim(), deviceId.trim()))
                            startBridgeService(context, LocationBridgeService.ACTION_FORCE_PRECISE)
                            refresh()
                        }) {
                            Text("立即精确定位")
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        TextButton(onClick = {
                            val perms = mutableListOf(
                                Manifest.permission.ACCESS_FINE_LOCATION,
                                Manifest.permission.ACCESS_COARSE_LOCATION,
                            )
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                perms += Manifest.permission.POST_NOTIFICATIONS
                            }
                            permissionLauncher.launch(perms.toTypedArray())
                        }) {
                            Text("申请权限")
                        }
                        TextButton(onClick = {
                            val intent = Intent(
                                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                Uri.parse("package:${context.packageName}"),
                            )
                            context.startActivity(intent)
                        }) {
                            Text("系统权限页")
                        }
                        TextButton(onClick = {
                            val intent = Intent(context, LocationBridgeService::class.java)
                                .setAction(LocationBridgeService.ACTION_STOP)
                            context.startService(intent)
                            refresh()
                        }) {
                            Text("停止")
                        }
                    }
                    Text(
                        "要想后台稳定可用，系统里必须把定位权限改成“始终允许”，并关闭电池优化。",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }

            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("最近一次定位", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    if (lastLocation == null) {
                        Text("还没有成功上传的位置")
                    } else {
                        Text("坐标：${lastLocation!!.lat}, ${lastLocation!!.lon}")
                        Text("精度：${lastLocation!!.accuracy?.let { String.format(Locale.US, "%.1f 米", it) } ?: "未知"}")
                        Text("来源：${lastLocation!!.provider ?: "unknown"} / ${lastLocation!!.source ?: "-"}")
                        Text("时间：${formatTime(lastLocation!!.timestamp)}")
                        if (!lastLocation!!.address.isNullOrBlank()) {
                            Text("地址：${lastLocation!!.address}")
                        }
                    }
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        "我后面读取的是你这台手机最新上传的位置，再在服务器端做中文地址反解。",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        }
    }
}

@Composable
private fun PermissionLine(label: String, granted: Boolean) {
    Row(modifier = Modifier.fillMaxWidth()) {
        Text(label, modifier = Modifier.width(72.dp))
        Text(if (granted) "已开" else "未开", fontWeight = FontWeight.Medium)
    }
}

private fun formatTime(timestamp: Long): String {
    return SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.CHINA).format(Date(timestamp))
}
