package com.autocaller.app

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Alarm
import androidx.compose.material.icons.filled.AlarmOff
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import com.autocaller.app.alarm.AlarmControlReceiver
import com.autocaller.app.alarm.AlarmRetryScheduler
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

class AlarmRingingActivity : ComponentActivity() {
    private var alarmId: String? = null
    private var sessionId: String? = null
    private var displayLabel by mutableStateOf("Alarm")
    private var clockText by mutableStateOf("")
    private var dateText by mutableStateOf("")
    private var closeReceiverRegistered = false

    private val closeReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val closingSession = intent.getStringExtra(AlarmRetryScheduler.EXTRA_SESSION_ID)
            if (closingSession == sessionId) finish()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ContextCompat.registerReceiver(
            this,
            closeReceiver,
            IntentFilter(ACTION_CLOSE),
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
        closeReceiverRegistered = true
        keepScreenAwake()
        showWallpaperBehindWindow()
        updateFromIntent(intent)
        val currentAlarmId = alarmId
        val currentSessionId = sessionId
        if (
            currentAlarmId == null ||
            currentSessionId == null ||
            !AlarmRetryScheduler.isSessionActive(this, currentAlarmId, currentSessionId)
        ) {
            finish()
            return
        }

        updateClock()
        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(
                    background = Color.Black,
                    surface = Color(0xFF1A1A1A),
                    onBackground = Color.White,
                    onSurface = Color.White,
                    primary = Color(0xFFD4D4D4),
                    onPrimary = Color.Black
                )
            ) {
                AlarmRingingContent(
                    time = clockText,
                    date = dateText,
                    label = displayLabel,
                    onTick = ::updateClock,
                    onSnooze = { performAction(AlarmControlReceiver.ACTION_SNOOZE) },
                    onStop = { performAction(AlarmControlReceiver.ACTION_STOP) }
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        updateFromIntent(intent)
        val currentAlarmId = alarmId
        val currentSessionId = sessionId
        if (
            currentAlarmId == null ||
            currentSessionId == null ||
            !AlarmRetryScheduler.isSessionActive(this, currentAlarmId, currentSessionId)
        ) {
            finish()
        }
    }

    override fun onStart() {
        super.onStart()
    }

    override fun onResume() {
        super.onResume()
        val currentAlarmId = alarmId
        val currentSessionId = sessionId
        if (
            currentAlarmId == null ||
            currentSessionId == null ||
            !AlarmRetryScheduler.isSessionActive(this, currentAlarmId, currentSessionId)
        ) {
            finish()
        }
    }

    override fun onDestroy() {
        if (closeReceiverRegistered) {
            unregisterReceiver(closeReceiver)
            closeReceiverRegistered = false
        }
        super.onDestroy()
    }

    private fun keepScreenAwake() {
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                    WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
            )
        }
    }

    private fun showWallpaperBehindWindow() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.setBackgroundDrawableResource(android.R.color.transparent)
        window.statusBarColor = android.graphics.Color.TRANSPARENT
        window.navigationBarColor = android.graphics.Color.TRANSPARENT
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = false
            isAppearanceLightNavigationBars = false
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WALLPAPER)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            window.addFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
            window.setBackgroundBlurRadius(WALLPAPER_BLUR_RADIUS)
            window.attributes = window.attributes.apply {
                blurBehindRadius = WALLPAPER_BLUR_RADIUS
            }
        }
    }

    private fun updateFromIntent(intent: Intent?) {
        alarmId = intent?.getStringExtra(AlarmConstants.EXTRA_ALARM_ID)
        sessionId = intent?.getStringExtra(AlarmRetryScheduler.EXTRA_SESSION_ID)
        displayLabel = intent?.getStringExtra(EXTRA_LABEL).orEmpty().ifBlank { "Alarm" }
    }

    private fun updateClock() {
        val now = Date()
        clockText = SimpleDateFormat("h:mm", Locale.getDefault()).format(now)
        dateText = SimpleDateFormat("EEE, MMM d", Locale.getDefault()).format(now)
    }

    private fun performAction(action: String) {
        val currentAlarmId = alarmId ?: return
        val currentSessionId = sessionId ?: return
        AlarmControlReceiver.send(this, action, currentAlarmId, currentSessionId)
        finish()
    }

    companion object {
        const val ACTION_CLOSE = "com.autocaller.app.action.CLOSE_RINGING_SCREEN"
        const val EXTRA_LABEL = "extra_ring_label"
        private const val WALLPAPER_BLUR_RADIUS = 80
    }
}

@Composable
private fun AlarmRingingContent(
    time: String,
    date: String,
    label: String,
    onTick: () -> Unit,
    onSnooze: () -> Unit,
    onStop: () -> Unit
) {
    LaunchedEffect(Unit) {
        while (true) {
            onTick()
            delay(1_000)
        }
    }

    Box(Modifier.fillMaxSize()) {
        Box(
            Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.58f))
        )
        Column(
            Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 24.dp, vertical = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                time,
                color = Color.White,
                fontSize = 64.sp,
                lineHeight = 72.sp,
                fontWeight = FontWeight.Light
            )
            Text(
                date,
                modifier = Modifier.padding(top = 2.dp),
                color = Color(0xFFD0D0D0),
                style = MaterialTheme.typography.titleMedium
            )

            Spacer(Modifier.weight(1f))
            Text(
                label,
                color = Color.White,
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.weight(1f))

            AlarmSlideControl(
                onSnooze = onSnooze,
                onStop = onStop,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(12.dp))
        }
    }
}

@Composable
private fun AlarmSlideControl(
    onSnooze: () -> Unit,
    onStop: () -> Unit,
    modifier: Modifier = Modifier
) {
    val density = androidx.compose.ui.platform.LocalDensity.current
    val scope = rememberCoroutineScope()
    var dragOffset by remember { mutableFloatStateOf(0f) }
    var isDragging by remember { mutableStateOf(false) }
    var snapBackJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    val pulse = rememberInfiniteTransition(label = "alarm-handle-pulse")
    val pulseScale by pulse.animateFloat(
        initialValue = 0.9f,
        targetValue = 1.35f,
        animationSpec = infiniteRepeatable(
            animation = tween(1_500),
            repeatMode = RepeatMode.Restart
        ),
        label = "alarm-halo-scale"
    )
    val pulseAlpha by pulse.animateFloat(
        initialValue = 0.24f,
        targetValue = 0f,
        animationSpec = infiniteRepeatable(
            animation = tween(1_500),
            repeatMode = RepeatMode.Restart
        ),
        label = "alarm-halo-alpha"
    )

    BoxWithConstraints(modifier.height(104.dp)) {
        val maxDragPx = with(density) {
            (maxWidth / 2 - 80.dp).coerceAtLeast(0.dp).toPx()
        }
        val dragProgress = if (maxDragPx > 0f) {
            (abs(dragOffset) / maxDragPx).coerceIn(0f, 1f)
        } else {
            0f
        }
        val leftProgress = if (dragOffset < 0f) dragProgress else 0f
        val rightProgress = if (dragOffset > 0f) dragProgress else 0f

        Text(
            "Zzz",
            modifier = Modifier
                .align(Alignment.CenterStart)
                .padding(start = 16.dp)
                .graphicsLayer {
                    alpha = 0.72f + 0.28f * leftProgress
                    scaleX = 1f + 0.22f * leftProgress
                    scaleY = 1f + 0.22f * leftProgress
                },
            color = Color.White,
            fontWeight = FontWeight.SemiBold,
            fontSize = 15.sp
        )
        Icon(
            Icons.Filled.AlarmOff,
            contentDescription = null,
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .padding(end = 16.dp)
                .size(24.dp)
                .graphicsLayer {
                    alpha = 0.72f + 0.28f * rightProgress
                    scaleX = 1f + 0.22f * rightProgress
                    scaleY = 1f + 0.22f * rightProgress
                },
            tint = Color.White
        )

        val haloOpacity = if (isDragging || dragProgress > 0f) 0f else pulseAlpha
        Box(
            Modifier
                .align(Alignment.Center)
                .size(76.dp)
                .graphicsLayer {
                    scaleX = pulseScale
                    scaleY = pulseScale
                    alpha = haloOpacity
                }
                .border(1.dp, Color.White.copy(alpha = 0.5f), CircleShape)
        )

        Box(
            Modifier
                .align(Alignment.Center)
                .offset { androidx.compose.ui.unit.IntOffset(dragOffset.roundToInt(), 0) }
                .size(64.dp)
                .background(Color.White, CircleShape)
                .pointerInput(maxDragPx) {
                    detectHorizontalDragGestures(
                        onDragStart = {
                            snapBackJob?.cancel()
                            isDragging = true
                        },
                        onHorizontalDrag = { change, amount ->
                            change.consume()
                            dragOffset = (dragOffset + amount).coerceIn(-maxDragPx, maxDragPx)
                        },
                        onDragEnd = {
                            isDragging = false
                            when {
                                maxDragPx > 0f &&
                                    dragOffset <= -maxDragPx * SNOOZE_THRESHOLD -> onSnooze()
                                maxDragPx > 0f &&
                                    dragOffset >= maxDragPx * STOP_THRESHOLD -> onStop()
                                else -> {
                                    snapBackJob = scope.launch {
                                        val animation = Animatable(dragOffset)
                                        animation.animateTo(
                                            targetValue = 0f,
                                            animationSpec = spring(
                                                dampingRatio = Spring.DampingRatioMediumBouncy,
                                                stiffness = Spring.StiffnessLow
                                            )
                                        ) {
                                            dragOffset = value
                                        }
                                    }
                                }
                            }
                        },
                        onDragCancel = {
                            isDragging = false
                            snapBackJob = scope.launch {
                                val animation = Animatable(dragOffset)
                                animation.animateTo(0f, spring()) { dragOffset = value }
                            }
                        }
                    )
                }
                .semantics {
                    contentDescription = "Alarm controls. Swipe left to snooze, right to dismiss."
                    role = Role.Button
                    customActions = listOf(
                        CustomAccessibilityAction("Snooze alarm") {
                            onSnooze()
                            true
                        },
                        CustomAccessibilityAction("Dismiss alarm") {
                            onStop()
                            true
                        }
                    )
                },
            contentAlignment = Alignment.Center
        ) {
            Icon(
                Icons.Filled.Alarm,
                contentDescription = null,
                tint = Color(0xFF1A1A1A),
                modifier = Modifier.size(30.dp)
            )
        }
    }
}

private const val SNOOZE_THRESHOLD = 0.6f
private const val STOP_THRESHOLD = 0.6f
