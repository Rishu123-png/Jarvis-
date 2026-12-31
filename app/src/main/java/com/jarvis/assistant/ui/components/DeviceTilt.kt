package com.jarvis.assistant.ui.components

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.provider.Settings
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.offset
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlin.math.abs

/**
 * How far the phone is tipped in the hand, normalised to roughly -1..1 on each axis.
 *
 * `x` is left/right lean, `y` is forward/back lean from upright. Zero when the phone cannot be
 * read as upright (flat on a table, sideways) — the HUD simply sits still then, which is the
 * correct behaviour: a depth effect that pins itself at full tilt on a desk would be infuriating.
 */
data class DeviceTilt(val x: Float = 0f, val y: Float = 0f)

/**
 * True while the system animator-duration setting allows animation.
 *
 * JARVIS's motion (tilt, floating cards) is decoration layered over a layout that is complete
 * without it. An operator who turned system animations off in developer options — or who uses
 * reduced-motion accessibility settings — gets the static HUD, exactly as designed.
 */
@Composable
private fun rememberAnimationsOn(): Boolean {
    val context = LocalContext.current
    return remember {
        runCatching {
            Settings.Global.getFloat(
                context.contentResolver,
                Settings.Global.ANIMATOR_DURATION_SCALE,
                1f,
            )
        }.getOrDefault(1f) > 0f
    }
}

/**
 * Live device tilt from the accelerometer, low-pass filtered and throttled.
 *
 * Deliberately boring engineering, because this runs all the time the home screen is up:
 *
 *  - the sensor is registered **only while resumed** ([rememberIsResumed]) and unregistered in
 *    `onDispose`, so a backgrounded or locked phone costs exactly nothing;
 *  - events are capped at ~30 Hz and smoothed, and state only changes when the value actually
 *    moved — a still hand produces no recomposition at all;
 *  - no sensor on the device (or animations switched off) means a permanent, honest zero.
 *
 * The caller decides what the numbers mean (a few degrees of rotation, a few dp of parallax).
 * Nothing here touches layout, so the worst case is a layer leaning a degree too far.
 */
@Composable
fun rememberDeviceTilt(enabled: Boolean = true): DeviceTilt {
    val context = LocalContext.current
    val resumed = rememberIsResumed()
    val animationsOn = rememberAnimationsOn()
    val active = enabled && resumed && animationsOn

    var tilt by remember { mutableStateOf(DeviceTilt()) }

    LaunchedEffect(active) {
        if (!active) tilt = DeviceTilt()
    }

    DisposableEffect(context, active) {
        if (!active) {
            onDispose { }
        } else {
            val manager =
                context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
            val sensor = manager?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
            if (manager == null || sensor == null) {
                onDispose { }
            } else {
                var gx = 0f
                var gy = 0f
                var lastNs = 0L
                val listener = object : SensorEventListener {
                    override fun onSensorChanged(event: SensorEvent) {
                        // ~30 Hz is plenty for a lean, and a third of the GAME rate.
                        if (event.timestamp - lastNs < 33_000_000L) return
                        lastNs = event.timestamp
                        gx += (event.values[0] - gx) * 0.18f
                        gy += (event.values[1] - gy) * 0.18f

                        // Upright portrait reads gy ≈ +9.81. Near-flat or sideways the upright
                        // factor collapses to zero and the tilt fades out instead of pinning.
                        val upFactor = (gy / 9.81f).coerceIn(0f, 1f)
                        val tx = (gx / 9.81f).coerceIn(-1f, 1f)
                        val ty = ((9.81f - gy) / 9.81f)
                            .coerceIn(-0.7f, 0.7f) * upFactor
                        val next = DeviceTilt(tx, ty)
                        if (abs(next.x - tilt.x) > 0.01f || abs(next.y - tilt.y) > 0.01f) {
                            tilt = next
                        }
                    }

                    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
                }
                manager.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_GAME)
                onDispose { manager.unregisterListener(listener) }
            }
        }
    }
    return tilt
}

/**
 * A gentle vertical bob — the "floating card" from the HUD concept work: a couple of dp up and
 * down on a slow loop, each card on its own phase so nothing moves in lockstep.
 *
 * This is an offset, nothing more: no size change, no layout change, and it stops dead when
 * system animations are off. Amplitude is deliberately tiny — this is buoyancy, not bouncing.
 */
@Composable
fun Modifier.floatY(index: Int = 0, amplitude: Dp = 2.dp): Modifier {
    if (!rememberAnimationsOn()) return this
    val transition = rememberInfiniteTransition(label = "hudFloat$index")
    val v by transition.animateFloat(
        initialValue = -1f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(
                durationMillis = 2400 + index * 380,
                easing = FastOutSlowInEasing,
            ),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "hudFloatY",
    )
    return this.offset { IntOffset(0, (amplitude * v).roundToPx()) }
}
