package com.autocaller.app

import android.Manifest
import android.app.Activity
import android.app.AlarmManager
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.ContactsContract
import android.provider.Settings
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.core.content.ContextCompat
import com.autocaller.app.alarm.AlarmCountdown
import com.autocaller.app.alarm.AlarmControlReceiver
import com.autocaller.app.alarm.AlarmScheduler
import com.autocaller.app.alarm.AlarmStore
import com.autocaller.app.alarm.UpcomingAlarmNotification
import com.autocaller.app.alarm.CallAlarm
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.util.UUID
import kotlin.math.abs

class MainActivity : ComponentActivity() {
    override fun onStart() {
        super.onStart()
        isVisible = true
    }

    override fun onStop() {
        isVisible = false
        super.onStop()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(colorScheme = AutoCallerDarkColors) {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = AppBlack
                ) {
                    AutoCallerAppScreen()
                }
            }
        }
    }

    companion object {
        @Volatile
        var isVisible: Boolean = false
            private set
    }
}

private val AppBlack = Color(0xFF000000)
private val AppCard = Color(0xFF1A1A1A)
private val AppWhite = Color(0xFFFFFFFF)
private val AppSoftWhite = Color(0xFFE0E0E0)
private val AppGray = Color(0xFF8E8E93)
private val AppFab = Color(0xFFD4D4D4)

private val AutoCallerDarkColors = darkColorScheme(
    primary = AppFab,
    onPrimary = AppBlack,
    secondary = AppSoftWhite,
    onSecondary = AppBlack,
    background = AppBlack,
    onBackground = AppWhite,
    surface = AppCard,
    onSurface = AppWhite,
    surfaceVariant = Color(0xFF242424),
    onSurfaceVariant = AppGray,
    error = Color(0xFFFF6B6B),
    onError = AppBlack,
    errorContainer = AppCard,
    onErrorContainer = AppSoftWhite
)

private enum class AppScreen { Setup, Schedule }
private data class RingToast(val message: String, val triggerId: Long)

@Composable
private fun AutoCallerAppScreen() {
    val context = LocalContext.current
    val prefs = context.getSharedPreferences("auto_caller_settings", Context.MODE_PRIVATE)
    val coreGrantedInitially = hasPermission(context, Manifest.permission.READ_CONTACTS) &&
        hasPermission(context, Manifest.permission.CALL_PHONE)
    var screen by remember {
        mutableStateOf(
            if (prefs.getBoolean("setup_complete", false) && coreGrantedInitially) AppScreen.Schedule
            else AppScreen.Setup
        )
    }
    var statusTick by remember { mutableIntStateOf(0) }

    if (screen == AppScreen.Setup) {
        SetupPermissionsScreen(
            statusTick = statusTick,
            onStatusChanged = { statusTick++ },
            onContinue = {
                prefs.edit().putBoolean("setup_complete", true).apply()
                screen = AppScreen.Schedule
            }
        )
    } else {
        ScheduleScreen(onOpenSetup = { screen = AppScreen.Setup })
    }
}

private fun hasPermission(context: Context, permission: String): Boolean =
    ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

private fun canScheduleExact(context: Context): Boolean =
    Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
        context.getSystemService(AlarmManager::class.java).canScheduleExactAlarms()

private fun canUseFullScreenIntent(context: Context): Boolean =
    Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE ||
        context.getSystemService(NotificationManager::class.java).canUseFullScreenIntent()

private fun isIgnoringBattery(context: Context): Boolean =
    context.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(context.packageName)

@Composable
private fun SetupPermissionsScreen(
    statusTick: Int,
    onStatusChanged: () -> Unit,
    onContinue: () -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) onStatusChanged()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    val runtimePermissions = remember {
        buildList {
            add(Manifest.permission.READ_CONTACTS)
            add(Manifest.permission.CALL_PHONE)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                add(Manifest.permission.POST_NOTIFICATIONS)
            }
        }.toTypedArray()
    }
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { onStatusChanged() }

    fun refreshAndRequest() {
        permissionLauncher.launch(runtimePermissions)
    }

    val coreGranted = hasPermission(context, Manifest.permission.READ_CONTACTS) &&
        hasPermission(context, Manifest.permission.CALL_PHONE)

    Surface(Modifier.fillMaxSize(), color = AppBlack) {
        Column(
            Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .imePadding()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 16.dp)
        ) {
            Text(
                "First-time Setup",
                style = MaterialTheme.typography.headlineMedium,
                color = AppWhite,
                fontWeight = FontWeight.Bold
            )
            Text(
                "Grant the core permissions to continue. Optional items improve reliability.",
                style = MaterialTheme.typography.bodyMedium,
                color = AppGray,
                modifier = Modifier.padding(top = 6.dp, bottom = 16.dp)
            )
            statusTick // Recompose key for permission-state refresh

            LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                item {
                    PermissionRow(
                        title = "Contacts",
                        subtitle = "READ_CONTACTS",
                        granted = hasPermission(context, Manifest.permission.READ_CONTACTS),
                        onEnable = ::refreshAndRequest
                    )
                }
                item {
                    PermissionRow(
                        title = "Phone",
                        subtitle = "CALL_PHONE",
                        granted = hasPermission(context, Manifest.permission.CALL_PHONE),
                        onEnable = ::refreshAndRequest
                    )
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    item {
                        PermissionRow(
                            title = "Notifications",
                            subtitle = "POST_NOTIFICATIONS (call and Stop alarm alerts)",
                            granted = hasPermission(context, Manifest.permission.POST_NOTIFICATIONS),
                            onEnable = ::refreshAndRequest
                        )
                    }
                }
                item {
                    PermissionRow(
                        title = "Exact alarms",
                        subtitle = "SCHEDULE_EXACT_ALARM",
                        granted = canScheduleExact(context),
                        onEnable = {
                            val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                                Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM).apply {
                                    data = Uri.parse("package:${context.packageName}")
                                }
                            } else Intent(Settings.ACTION_SETTINGS)
                            context.startActivity(intent)
                        }
                    )
                }
                item {
                    PermissionRow(
                        title = "Display over other apps",
                        subtitle = "Allows background call screen launches on Android 10+",
                        granted = Settings.canDrawOverlays(context),
                        onEnable = {
                            context.startActivity(
                                Intent(
                                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                    Uri.parse("package:${context.packageName}")
                                )
                            )
                        }
                    )
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    item {
                        PermissionRow(
                            title = "Full-screen call alerts",
                            subtitle = "USE_FULL_SCREEN_INTENT",
                            granted = canUseFullScreenIntent(context),
                            onEnable = {
                                context.startActivity(
                                    Intent(
                                        Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT,
                                        Uri.parse("package:${context.packageName}")
                                    )
                                )
                            }
                        )
                    }
                }
                item {
                    PermissionRow(
                        title = "Battery optimization",
                        subtitle = "Ignore battery optimization",
                        granted = isIgnoringBattery(context),
                        onEnable = {
                            context.startActivity(
                                Intent(
                                    Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                                    Uri.parse("package:${context.packageName}")
                                )
                            )
                        }
                    )
                }
            }

            Spacer(Modifier.height(12.dp))
            Button(
                onClick = onContinue,
                enabled = coreGranted,
                modifier = Modifier.fillMaxWidth(),
                shape = CircleShape,
                colors = ButtonDefaults.buttonColors(
                    containerColor = AppFab,
                    contentColor = AppBlack,
                    disabledContainerColor = AppCard,
                    disabledContentColor = AppGray
                )
            ) {
                Text("Continue to App")
            }
        }
    }
}

@Composable
private fun PermissionRow(
    title: String,
    subtitle: String,
    granted: Boolean,
    onEnable: () -> Unit
) {
    Card(
        Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = AppCard)
    ) {
        Row(
            Modifier.padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    title,
                    style = MaterialTheme.typography.titleMedium,
                    color = AppWhite,
                    fontWeight = FontWeight.SemiBold
                )
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = AppGray)
            }
            Text(
                if (granted) "Granted" else "Needed",
                color = if (granted) AppSoftWhite else AppGray,
                style = MaterialTheme.typography.labelLarge
            )
            if (!granted) {
                OutlinedButton(
                    onClick = onEnable,
                    shape = CircleShape,
                    colors = ButtonDefaults.outlinedButtonColors(
                        contentColor = AppSoftWhite
                    )
                ) { Text("Enable") }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ScheduleScreen(onOpenSetup: () -> Unit) {
    val context = LocalContext.current
    val store = remember { AlarmStore(context) }
    val scheduler = remember { AlarmScheduler(context) }
    var alarms by remember { mutableStateOf(store.load()) }
    var showEditor by remember { mutableStateOf(false) }
    var editingAlarm by remember { mutableStateOf<CallAlarm?>(null) }
    var exactAllowed by remember { mutableStateOf(canScheduleExact(context)) }
    var overlayAllowed by remember { mutableStateOf(Settings.canDrawOverlays(context)) }
    var ringToast by remember { mutableStateOf<RingToast?>(null) }
    var ringToastMessage by remember { mutableStateOf("") }
    var ringToastTriggerId by remember { mutableLongStateOf(0L) }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                exactAllowed = canScheduleExact(context)
                overlayAllowed = Settings.canDrawOverlays(context)
                alarms = store.load()
                UpcomingAlarmNotification.update(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(ringToast?.triggerId) {
        val activeToast = ringToast ?: return@LaunchedEffect
        delay(2_800L)
        if (ringToast?.triggerId == activeToast.triggerId) ringToast = null
    }

    fun persistAndReschedule(updated: List<CallAlarm>) {
        store.save(updated)
        alarms = store.load()
        updated.forEach { scheduler.schedule(it) }
        UpcomingAlarmNotification.update(context)
    }

    fun showRingToast(message: String) {
        ringToastTriggerId = maxOf(System.currentTimeMillis(), ringToastTriggerId + 1)
        ringToastMessage = message
        ringToast = RingToast(message, ringToastTriggerId)
    }

    fun showRingCountdown(alarm: CallAlarm) {
        showRingToast(AlarmCountdown.textFor(alarm, scheduler, System.currentTimeMillis()))
    }

    BackHandler(enabled = showEditor) {
        showEditor = false
        editingAlarm = null
    }

    if (showEditor) {
        AlarmEditorScreen(
            initialAlarm = editingAlarm,
            onDismiss = {
                showEditor = false
                editingAlarm = null
            },
            onSave = { alarm ->
                val existingId = editingAlarm?.id
                if (existingId != null) {
                    scheduler.cancel(existingId)
                    AlarmControlReceiver.cancelAlarm(context, existingId)
                    persistAndReschedule(alarms.map { if (it.id == alarm.id) alarm else it })
                } else {
                    persistAndReschedule(alarms + alarm)
                }
                showRingCountdown(alarm)
                showEditor = false
                editingAlarm = null
            }
        )
    } else {
    Box(Modifier.fillMaxSize().background(AppBlack)) {
    Scaffold(
        contentWindowInsets = WindowInsets.safeDrawing,
        topBar = {
            Column(Modifier.fillMaxWidth().background(AppBlack)) {
                TopAppBar(
                    title = {
                        Text(
                            "Auto Caller",
                            color = AppWhite,
                            fontWeight = FontWeight.Bold,
                            fontSize = 24.sp
                        )
                    },
                    actions = {
                        TextButton(
                            onClick = onOpenSetup,
                            shape = CircleShape,
                            colors = ButtonDefaults.textButtonColors(contentColor = AppSoftWhite)
                        ) {
                            Text("Permissions")
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = AppBlack,
                        titleContentColor = AppWhite,
                        actionIconContentColor = AppSoftWhite
                    )
                )
                if (alarms.none { it.enabled }) {
                    Text(
                        "All calls off",
                        modifier = Modifier.fillMaxWidth()
                            .padding(start = 16.dp, end = 16.dp, bottom = 18.dp),
                        color = AppSoftWhite,
                        fontWeight = FontWeight.SemiBold,
                        textAlign = TextAlign.Center,
                        style = MaterialTheme.typography.titleMedium
                    )
                }
            }
        },
        floatingActionButtonPosition = FabPosition.Center,
        floatingActionButton = {
            FloatingActionButton(onClick = {
                editingAlarm = null
                showEditor = true
            },
                modifier = Modifier.size(62.dp),
                shape = CircleShape,
                containerColor = AppFab,
                contentColor = AppWhite,
                elevation = FloatingActionButtonDefaults.elevation(
                    defaultElevation = 10.dp,
                    pressedElevation = 14.dp,
                    focusedElevation = 12.dp,
                    hoveredElevation = 12.dp
                )
            ) {
                Icon(Icons.Filled.Add, contentDescription = "Add call alarm", modifier = Modifier.size(32.dp))
            }
        },
        containerColor = AppBlack,
        contentColor = AppWhite
    ) { padding ->
        Column(
            Modifier
                .padding(padding)
                .consumeWindowInsets(padding)
                .fillMaxSize()
        ) {
            if (!exactAllowed) {
                PermissionAlert(
                    message = "Exact alarms are disabled. Saved calls won't trigger until enabled.",
                    actionLabel = "Enable",
                    onAction = {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                            context.startActivity(
                                Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM).apply {
                                    data = Uri.parse("package:${context.packageName}")
                                }
                            )
                        }
                    }
                )
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && !overlayAllowed) {
                PermissionAlert(
                    message = "Background call launches may be blocked. The notification's Call Now action remains available.",
                    actionLabel = "Enable",
                    onAction = {
                        context.startActivity(
                            Intent(
                                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                Uri.parse("package:${context.packageName}")
                            )
                        )
                    }
                )
            }
            if (alarms.isEmpty()) {
                Column(
                    Modifier.weight(1f).fillMaxWidth().padding(bottom = 54.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    Text(
                        "No calls scheduled",
                        color = AppSoftWhite,
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        "Tap + to add your first call",
                        color = AppGray,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(top = 8.dp)
                    )
                }
            } else {
                LazyColumn(
                    Modifier.weight(1f).fillMaxWidth(),
                    contentPadding = PaddingValues(start = 16.dp, top = 8.dp, end = 16.dp, bottom = 96.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    items(alarms, key = { it.id }) { alarm ->
                        AlarmCard(
                            alarm = alarm,
                            onEdit = {
                                editingAlarm = alarm
                                showEditor = true
                            },
                            onToggle = { enabled ->
                                if (!enabled) AlarmControlReceiver.cancelAlarm(context, alarm.id)
                                val updatedAlarm = alarm.copy(enabled = enabled)
                                val updatedAlarms =
                                    alarms.map { if (it.id == alarm.id) updatedAlarm else it }
                                persistAndReschedule(updatedAlarms)
                                if (enabled) {
                                    showRingCountdown(updatedAlarm)
                                } else {
                                    val nextAlarm = updatedAlarms.asSequence()
                                        .filter { it.enabled }
                                        .minByOrNull { scheduler.nextTriggerMillis(it) }
                                    if (nextAlarm != null) {
                                        showRingCountdown(nextAlarm)
                                    } else {
                                        showRingToast("All calls off")
                                    }
                                }
                            },
                            onDelete = {
                                scheduler.cancel(alarm.id)
                                AlarmControlReceiver.cancelAlarm(context, alarm.id)
                                persistAndReschedule(alarms.filter { it.id != alarm.id })
                            }
                        )
                    }
                }
            }
        }
    }
            AnimatedVisibility(
                visible = ringToast != null,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(bottom = 104.dp)
                    .zIndex(10f),
                enter = fadeIn() + slideInVertically { it / 2 },
                exit = fadeOut() + slideOutVertically { it / 2 }
            ) {
                RingInToast(ringToastMessage)
            }
    }
    }
}

@Composable
private fun PermissionAlert(message: String, actionLabel: String, onAction: () -> Unit) {
    Card(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = AppCard)
    ) {
        Row(
            Modifier.padding(start = 12.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                message,
                Modifier.weight(1f),
                style = MaterialTheme.typography.bodySmall,
                color = AppSoftWhite
            )
            TextButton(
                onClick = onAction,
                shape = CircleShape,
                colors = ButtonDefaults.textButtonColors(contentColor = AppSoftWhite)
            ) { Text(actionLabel) }
        }
    }
}

@Composable
private fun RingInToast(message: String) {
    Surface(
        shape = RoundedCornerShape(24.dp),
        color = Color(0xFF2C2C2E),
        contentColor = AppWhite,
        border = BorderStroke(1.dp, Color(0xFF3A3A3A)),
        tonalElevation = 4.dp,
        shadowElevation = 8.dp
    ) {
        Row(
            Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                Icons.Filled.Schedule,
                contentDescription = null,
                tint = AppWhite,
                modifier = Modifier.size(20.dp)
            )
            Spacer(Modifier.width(8.dp))
            Text(
                message,
                color = AppWhite,
                fontWeight = FontWeight.Medium,
                style = MaterialTheme.typography.bodySmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun AlarmCard(
    alarm: CallAlarm,
    onEdit: () -> Unit,
    onToggle: (Boolean) -> Unit,
    onDelete: () -> Unit
) {
    Card(
        Modifier.fillMaxWidth().clickable(onClick = onEdit),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = AppCard)
    ) {
        Column(Modifier.padding(horizontal = 20.dp, vertical = 14.dp)) {
            Row(verticalAlignment = Alignment.Top) {
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.Bottom) {
                        Text(
                            formatAlarmHour(alarm.hour, alarm.minute),
                            color = if (alarm.enabled) AppWhite else AppGray,
                            fontSize = 38.sp,
                            lineHeight = 42.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            formatAmPm(alarm.hour, alarm.minute),
                            modifier = Modifier.padding(start = 7.dp, bottom = 6.dp),
                            color = if (alarm.enabled) AppSoftWhite else AppGray,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                    Text(
                        "${alarm.contactName}  ·  ${alarm.phoneNumber}",
                        modifier = Modifier.padding(top = 4.dp),
                        color = AppGray,
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        listOf(alarm.label.takeIf { it.isNotBlank() }, repeatText(alarm.repeatDays))
                            .filterNotNull()
                            .joinToString("  ·  "),
                        modifier = Modifier.padding(top = 2.dp),
                        color = AppGray,
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
            }
                Switch(
                    checked = alarm.enabled,
                    onCheckedChange = onToggle,
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = AppBlack,
                        checkedTrackColor = AppSoftWhite,
                        checkedBorderColor = AppSoftWhite,
                        uncheckedThumbColor = AppGray,
                        uncheckedTrackColor = AppCard,
                        uncheckedBorderColor = AppGray
                    )
                )
            }
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onEdit, modifier = Modifier.size(36.dp)) {
                    Icon(
                        Icons.Filled.Edit,
                        contentDescription = "Edit ${alarm.contactName}",
                        tint = AppGray,
                        modifier = Modifier.size(18.dp)
                    )
                }
                IconButton(onClick = onDelete, modifier = Modifier.size(36.dp)) {
                    Icon(
                        Icons.Filled.Delete,
                        contentDescription = "Delete ${alarm.contactName}",
                        tint = AppGray,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }
    }
}

private fun formatAlarmHour(hour: Int, minute: Int): String {
    val calendar = Calendar.getInstance().apply {
        set(Calendar.HOUR_OF_DAY, hour)
        set(Calendar.MINUTE, minute)
    }
    return SimpleDateFormat("h:mm", Locale.getDefault()).format(calendar.time)
}

private fun formatAmPm(hour: Int, minute: Int): String {
    val calendar = Calendar.getInstance().apply {
        set(Calendar.HOUR_OF_DAY, hour)
        set(Calendar.MINUTE, minute)
    }
    return SimpleDateFormat("a", Locale.getDefault()).format(calendar.time)
}

private fun repeatText(days: Set<Int>): String {
    if (days.isEmpty()) return "Once"
    if (days.size == 7) return "Every day"
    val names = mapOf(
        Calendar.SUNDAY to "Sun",
        Calendar.MONDAY to "Mon",
        Calendar.TUESDAY to "Tue",
        Calendar.WEDNESDAY to "Wed",
        Calendar.THURSDAY to "Thu",
        Calendar.FRIDAY to "Fri",
        Calendar.SATURDAY to "Sat"
    )
    return names.filterKeys { it in days }.values.joinToString(", ")
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AlarmEditorScreen(
    initialAlarm: CallAlarm?,
    onDismiss: () -> Unit,
    onSave: (CallAlarm) -> Unit
) {
    val context = LocalContext.current
    val now = remember { Calendar.getInstance() }
    var hour by remember(initialAlarm?.id) {
        mutableIntStateOf(initialAlarm?.hour ?: now.get(Calendar.HOUR_OF_DAY))
    }
    var minute by remember(initialAlarm?.id) {
        mutableIntStateOf(initialAlarm?.minute ?: now.get(Calendar.MINUTE))
    }
    var repeatDays by remember(initialAlarm?.id) {
        mutableStateOf(initialAlarm?.repeatDays ?: emptySet())
    }
    var contactName by remember(initialAlarm?.id) {
        mutableStateOf(initialAlarm?.contactName.orEmpty())
    }
    var phoneNumber by remember(initialAlarm?.id) {
        mutableStateOf(initialAlarm?.phoneNumber.orEmpty())
    }
    var label by remember(initialAlarm?.id) { mutableStateOf(initialAlarm?.label.orEmpty()) }
    var ringtoneEnabled by remember(initialAlarm?.id) {
        mutableStateOf(initialAlarm?.ringtoneEnabled ?: false)
    }
    var ringtoneUri by remember(initialAlarm?.id) {
        mutableStateOf(initialAlarm?.ringtoneUri)
    }
    var ringtoneName by remember(initialAlarm?.id) {
        mutableStateOf(initialAlarm?.ringtoneName ?: defaultAlarmRingtoneName(context))
    }
    var deleteAfterRuns by remember(initialAlarm?.id) {
        mutableStateOf(initialAlarm?.deleteAfterRuns ?: false)
    }

    var showRepeatDialog by remember { mutableStateOf(false) }
    var repeatDraft by remember { mutableStateOf(repeatDays) }
    var showContactDialog by remember { mutableStateOf(false) }
    var contactDraftName by remember { mutableStateOf(contactName) }
    var contactDraftNumber by remember { mutableStateOf(phoneNumber) }
    var showLabelDialog by remember { mutableStateOf(false) }
    var labelDraft by remember { mutableStateOf(label) }

    val contactPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.PickContact()
    ) { uri ->
        if (uri != null) {
            val nameCursor = context.contentResolver.query(uri, null, null, null, null)
            nameCursor?.use {
                if (it.moveToFirst()) {
                    val nameIndex = it.getColumnIndex(ContactsContract.Contacts.DISPLAY_NAME)
                    if (nameIndex >= 0) contactDraftName = it.getString(nameIndex)
                }
            }
            val idCursor = context.contentResolver.query(
                uri,
                arrayOf(ContactsContract.Contacts._ID),
                null,
                null,
                null
            )
            idCursor?.use {
                if (it.moveToFirst()) {
                    val idIndex = it.getColumnIndex(ContactsContract.Contacts._ID)
                    val contactId = it.getLong(idIndex).toString()
                    val phoneCursor = context.contentResolver.query(
                        ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                        arrayOf(ContactsContract.CommonDataKinds.Phone.NUMBER),
                        "${ContactsContract.CommonDataKinds.Phone.CONTACT_ID} = ?",
                        arrayOf(contactId),
                        null
                    )
                    phoneCursor?.use { phones ->
                        if (phones.moveToFirst()) {
                            val numberIndex = phones.getColumnIndex(
                                ContactsContract.CommonDataKinds.Phone.NUMBER
                            )
                            if (numberIndex >= 0) {
                                contactDraftNumber = phones.getString(numberIndex).trim()
                            }
                        }
                    }
                }
            }
        }
    }

    val ringtonePicker = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val selectedUri = result.data
                ?.getParcelableExtra<Uri>(RingtoneManager.EXTRA_RINGTONE_PICKED_URI)
            ringtoneUri = selectedUri?.toString()
            ringtoneName = selectedUri?.let { uri ->
                RingtoneManager.getRingtone(context, uri)?.getTitle(context)
            } ?: defaultAlarmRingtoneName(context)
        }
    }

    fun openRingtonePicker() {
        val intent = Intent(RingtoneManager.ACTION_RINGTONE_PICKER).apply {
            putExtra(RingtoneManager.EXTRA_RINGTONE_TYPE, RingtoneManager.TYPE_ALARM)
            putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_DEFAULT, true)
            putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_SILENT, false)
            putExtra(
                RingtoneManager.EXTRA_RINGTONE_DEFAULT_URI,
                RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
            )
            putExtra(
                RingtoneManager.EXTRA_RINGTONE_EXISTING_URI,
                ringtoneUri?.let { Uri.parse(it) }
            )
        }
        ringtonePicker.launch(intent)
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(AppBlack)
            .statusBarsPadding()
            .imePadding()
            .navigationBarsPadding()
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onDismiss, modifier = Modifier.size(48.dp)) {
                Icon(Icons.Filled.Close, contentDescription = "Cancel", tint = AppSoftWhite)
            }
            Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                Text(
                    if (initialAlarm == null) "New call alarm" else "Edit call alarm",
                    color = AppWhite,
                    fontWeight = FontWeight.Bold,
                    style = MaterialTheme.typography.titleLarge,
                    maxLines = 1
                )
            }
            IconButton(
                onClick = {
                    onSave(
                        CallAlarm(
                            id = initialAlarm?.id ?: UUID.randomUUID().toString(),
                            contactName = contactName.trim().ifEmpty { "Unknown" },
                            phoneNumber = phoneNumber.trim(),
                            hour = hour,
                            minute = minute,
                            repeatDays = repeatDays,
                            enabled = true,
                            label = label.trim(),
                            ringtoneEnabled = ringtoneEnabled,
                            ringtoneUri = ringtoneUri,
                            ringtoneName = ringtoneName,
                            deleteAfterRuns = deleteAfterRuns
                        )
                    )
                },
                enabled = phoneNumber.isNotBlank(),
                modifier = Modifier.size(48.dp)
            ) {
                Icon(
                    Icons.Filled.Check,
                    contentDescription = "Save alarm",
                    tint = if (phoneNumber.isNotBlank()) AppWhite else AppGray
                )
            }
        }

        Column(
            Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
        ) {
            Spacer(Modifier.height(12.dp))
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                NumberWheel(
                    title = "HOUR",
                    values = (1..12).toList(),
                    selectedValue = ((hour + 11) % 12) + 1,
                    label = { it.toString() },
                    onValueSelected = { value ->
                        hour = (if (hour >= 12) 12 else 0) + (value % 12)
                    },
                    modifier = Modifier.weight(1.2f)
                )
                NumberWheel(
                    title = "MIN",
                    values = (0..59).toList(),
                    selectedValue = minute,
                    label = { it.toString().padStart(2, '0') },
                    onValueSelected = { minute = it },
                    modifier = Modifier.weight(1.2f)
                )
                NumberWheel(
                    title = "AM/PM",
                    values = listOf(0, 1),
                    selectedValue = if (hour >= 12) 1 else 0,
                    label = { if (it == 0) "AM" else "PM" },
                    onValueSelected = { period ->
                        hour = if (period == 1) {
                            if (hour < 12) hour + 12 else hour
                        } else {
                            if (hour >= 12) hour - 12 else hour
                        }
                    },
                    modifier = Modifier.weight(1f)
                )
            }

            Spacer(Modifier.height(24.dp))
            Text(
                "SCHEDULE",
                color = AppGray,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(start = 4.dp, bottom = 8.dp)
            )
            EditorGroupCard {
                EditorActionRow(
                    title = "Repeat",
                    summary = repeatText(repeatDays),
                    onClick = {
                        repeatDraft = repeatDays
                        showRepeatDialog = true
                    }
                )
                HorizontalDivider(color = Color(0xFF303030), thickness = 1.dp)
                EditorActionRow(
                    title = "Contact & number",
                    summary = listOf(contactName.ifBlank { "Choose contact" }, phoneNumber)
                        .filter { it.isNotBlank() }
                        .joinToString("\n"),
                    onClick = {
                        contactDraftName = contactName
                        contactDraftNumber = phoneNumber
                        showContactDialog = true
                    }
                )
            }

            Spacer(Modifier.height(24.dp))
            Text(
                "ALERT",
                color = AppGray,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(start = 4.dp, bottom = 8.dp)
            )
            EditorGroupCard {
                EditorActionRow(
                    title = "Label",
                    summary = label.ifBlank { contactName.ifBlank { "Add a note" } },
                    onClick = {
                        labelDraft = label
                        showLabelDialog = true
                    }
                )
                HorizontalDivider(color = Color(0xFF303030), thickness = 1.dp)
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clickable {
                            if (!ringtoneEnabled) ringtoneEnabled = true
                            openRingtonePicker()
                        }
                        .padding(horizontal = 18.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            "Ringtone & vibration",
                            color = AppWhite,
                            style = MaterialTheme.typography.bodyLarge,
                            fontWeight = FontWeight.Medium
                        )
                        Text(
                            if (ringtoneEnabled) ringtoneName else "Off",
                            color = AppGray,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(top = 3.dp),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Switch(
                        checked = ringtoneEnabled,
                        onCheckedChange = { enabled ->
                            ringtoneEnabled = enabled
                            if (enabled) openRingtonePicker()
                        },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = AppBlack,
                            checkedTrackColor = AppSoftWhite,
                            checkedBorderColor = AppSoftWhite,
                            uncheckedThumbColor = AppGray,
                            uncheckedTrackColor = AppCard,
                            uncheckedBorderColor = AppGray
                        )
                    )
                }
                HorizontalDivider(color = Color(0xFF303030), thickness = 1.dp)
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            "Delete this alarm after it runs",
                            color = AppWhite,
                            style = MaterialTheme.typography.bodyLarge,
                            fontWeight = FontWeight.Medium
                        )
                        Text(
                            "Removes one-time alarms after firing",
                            color = AppGray,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(top = 3.dp)
                        )
                    }
                    Switch(
                        checked = deleteAfterRuns,
                        onCheckedChange = { deleteAfterRuns = it },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = AppBlack,
                            checkedTrackColor = AppSoftWhite,
                            checkedBorderColor = AppSoftWhite,
                            uncheckedThumbColor = AppGray,
                            uncheckedTrackColor = AppCard,
                            uncheckedBorderColor = AppGray
                        )
                    )
                }
            }
            Spacer(Modifier.height(30.dp))
        }
    }

    if (showRepeatDialog) {
        RepeatDaysDialog(
            initialSelection = repeatDraft,
            onDismiss = { showRepeatDialog = false },
            onSave = {
                repeatDays = it
                showRepeatDialog = false
            }
        )
    }

    if (showContactDialog) {
        AlertDialog(
            onDismissRequest = { showContactDialog = false },
            shape = RoundedCornerShape(24.dp),
            containerColor = AppCard,
            titleContentColor = AppWhite,
            textContentColor = AppSoftWhite,
            title = { Text("Contact & number", fontWeight = FontWeight.Bold) },
            text = {
                Column(
                    Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    OutlinedButton(
                        onClick = { contactPicker.launch(null) },
                        modifier = Modifier.fillMaxWidth(),
                        shape = CircleShape,
                        border = BorderStroke(1.dp, AppGray),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = AppSoftWhite)
                    ) {
                        Text("Choose contact")
                    }
                    OutlinedTextField(
                        value = contactDraftName,
                        onValueChange = { contactDraftName = it },
                        label = { Text("Contact name") },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp),
                        colors = darkOutlinedFieldColors()
                    )
                    OutlinedTextField(
                        value = contactDraftNumber,
                        onValueChange = { contactDraftNumber = it },
                        label = { Text("Phone number") },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp),
                        colors = darkOutlinedFieldColors()
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        contactName = contactDraftName.trim()
                        phoneNumber = contactDraftNumber.trim()
                        showContactDialog = false
                    },
                    enabled = contactDraftNumber.isNotBlank(),
                    shape = CircleShape,
                    colors = ButtonDefaults.textButtonColors(
                        contentColor = AppSoftWhite,
                        disabledContentColor = AppGray
                    )
                ) {
                    Text("Done")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { showContactDialog = false },
                    shape = CircleShape,
                    colors = ButtonDefaults.textButtonColors(contentColor = AppGray)
                ) {
                    Text("Cancel")
                }
            }
        )
    }

    if (showLabelDialog) {
        AlertDialog(
            onDismissRequest = { showLabelDialog = false },
            shape = RoundedCornerShape(24.dp),
            containerColor = AppCard,
            titleContentColor = AppWhite,
            textContentColor = AppSoftWhite,
            title = { Text("Alarm label", fontWeight = FontWeight.Bold) },
            text = {
                OutlinedTextField(
                    value = labelDraft,
                    onValueChange = { labelDraft = it.take(48) },
                    label = { Text("Optional note") },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    colors = darkOutlinedFieldColors()
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        label = labelDraft.trim()
                        showLabelDialog = false
                    },
                    shape = CircleShape,
                    colors = ButtonDefaults.textButtonColors(contentColor = AppSoftWhite)
                ) {
                    Text("Done")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { showLabelDialog = false },
                    shape = CircleShape,
                    colors = ButtonDefaults.textButtonColors(contentColor = AppGray)
                ) {
                    Text("Cancel")
                }
            }
        )
    }
}

@Composable
private fun EditorGroupCard(content: @Composable ColumnScope.() -> Unit) {
    Card(
        Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = AppCard)
    ) {
        Column(content = content)
    }
}

@Composable
private fun EditorActionRow(title: String, summary: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 18.dp, vertical = 16.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, color = AppWhite, style = MaterialTheme.typography.bodyLarge)
            if (summary.isNotBlank()) {
                Text(
                    summary,
                    modifier = Modifier.padding(top = 3.dp),
                    color = AppGray,
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        Icon(
            Icons.Filled.ChevronRight,
            contentDescription = null,
            tint = AppGray
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun NumberWheel(
    title: String,
    values: List<Int>,
    selectedValue: Int,
    label: (Int) -> String,
    onValueSelected: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val selectedIndex = values.indexOf(selectedValue).coerceAtLeast(0)
    val itemCount = values.size * 200
    val listState = rememberLazyListState(
        initialFirstVisibleItemIndex = values.size * 100 + selectedIndex
    )
    val centerIndex by remember(listState) {
        derivedStateOf {
            val layout = listState.layoutInfo
            val center = (layout.viewportStartOffset + layout.viewportEndOffset) / 2
            layout.visibleItemsInfo.minByOrNull {
                abs(it.offset + it.size / 2 - center)
            }?.index ?: listState.firstVisibleItemIndex
        }
    }

    LaunchedEffect(listState) {
        snapshotFlow { centerIndex }
            .distinctUntilChanged()
            .collect { index -> onValueSelected(values[index % values.size]) }
    }

    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            title,
            color = AppGray,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold
        )
        Spacer(Modifier.height(8.dp))
        Box(Modifier.fillMaxWidth().height(180.dp)) {
            Box(
                Modifier
                    .align(Alignment.Center)
                    .fillMaxWidth()
                    .height(48.dp)
                    .background(AppCard, RoundedCornerShape(14.dp))
            )
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(vertical = 66.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
                flingBehavior = rememberSnapFlingBehavior(lazyListState = listState)
            ) {
                items(itemCount, key = { it }) { index ->
                    val value = values[index % values.size]
                    val isSelected = index == centerIndex
                    Box(
                        Modifier.fillMaxWidth().height(44.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            label(value),
                            color = if (isSelected) AppWhite else AppGray,
                            fontSize = if (isSelected) 32.sp else 23.sp,
                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                            maxLines = 1
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun RepeatDaysDialog(
    initialSelection: Set<Int>,
    onDismiss: () -> Unit,
    onSave: (Set<Int>) -> Unit
) {
    var selectedDays by remember(initialSelection) { mutableStateOf(initialSelection) }
    val dayOptions = listOf(
        Calendar.SUNDAY,
        Calendar.MONDAY,
        Calendar.TUESDAY,
        Calendar.WEDNESDAY,
        Calendar.THURSDAY,
        Calendar.FRIDAY,
        Calendar.SATURDAY
    )

    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(24.dp),
        containerColor = AppCard,
        titleContentColor = AppWhite,
        textContentColor = AppSoftWhite,
        title = { Text("Repeat", fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                dayOptions.chunked(4).forEach { rowDays ->
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        rowDays.forEach { day ->
                            val selected = day in selectedDays
                            FilterChip(
                                selected = selected,
                                onClick = {
                                    selectedDays = if (selected) selectedDays - day
                                    else selectedDays + day
                                },
                                modifier = Modifier.weight(1f),
                                shape = CircleShape,
                                colors = FilterChipDefaults.filterChipColors(
                                    containerColor = AppCard,
                                    labelColor = AppSoftWhite,
                                    selectedContainerColor = AppFab,
                                    selectedLabelColor = AppBlack
                                ),
                                label = {
                                    Text(
                                        repeatText(setOf(day)),
                                        maxLines = 1,
                                        softWrap = false,
                                        style = MaterialTheme.typography.labelSmall
                                    )
                                }
                            )
                        }
                        repeat(4 - rowDays.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onSave(selectedDays) },
                shape = CircleShape,
                colors = ButtonDefaults.textButtonColors(contentColor = AppSoftWhite)
            ) { Text("Done") }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                shape = CircleShape,
                colors = ButtonDefaults.textButtonColors(contentColor = AppGray)
            ) { Text("Cancel") }
        }
    )
}

private fun defaultAlarmRingtoneName(context: Context): String {
    val uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
    return uri?.let { RingtoneManager.getRingtone(context, it)?.getTitle(context) }
        ?: "Default alarm"
}

@Composable
private fun darkOutlinedFieldColors() = OutlinedTextFieldDefaults.colors(
    focusedTextColor = AppWhite,
    unfocusedTextColor = AppWhite,
    focusedContainerColor = AppCard,
    unfocusedContainerColor = AppCard,
    focusedBorderColor = AppSoftWhite,
    unfocusedBorderColor = AppGray,
    focusedLabelColor = AppSoftWhite,
    unfocusedLabelColor = AppGray,
    cursorColor = AppWhite
)
