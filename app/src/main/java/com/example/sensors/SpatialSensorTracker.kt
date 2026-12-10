package com.example.sensors

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.hardware.display.DisplayManager
import android.view.Display
import android.view.Surface
import com.example.model.SpatialPose
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.exp
import kotlin.math.sqrt

/**
 * 6DoF Spatial Pose Tracker:
 * - 3DoF orientation via rotation-vector projection onto an orthonormal world-anchor basis
 *   (no Euler gimbal-lock and no pitch sign inversion across portrait/landscape rotations).
 * - 3DoF linear translation (tx, ty, tz in meters) via gravity-free linear acceleration
 *   transformed into the anchor frame with ZUPT stationary damping and elastic drift guard.
 */
class SpatialSensorTracker(context: Context) : SensorEventListener {

  private val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
  private val rotationSensor: Sensor? =
    sensorManager.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR)
      ?: sensorManager.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
  private val linearAccelSensor: Sensor? =
    sensorManager.getDefaultSensor(Sensor.TYPE_LINEAR_ACCELERATION)

  private val _pose =
    MutableStateFlow(
      SpatialPose(
        hasSensor = rotationSensor != null,
        has6DofAccel = linearAccelSensor != null,
      )
    )
  val pose: StateFlow<SpatialPose> = _pose.asStateFlow()

  private val displayManager: DisplayManager? =
    context.getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager

  private val rotationMatrix = FloatArray(9)
  private var hasRotationMatrix = false

  // Orthonormal anchor basis in world coordinates (updated on start & recenter)
  private val originRight = floatArrayOf(1f, 0f, 0f)
  private val originUp = floatArrayOf(0f, 1f, 0f)
  private val originFwd = floatArrayOf(0f, 0f, -1f)
  private var hasInitializedOrigin = false
  private var pendingRecenter = false

  // Latest screen/camera basis in world coordinates
  private val screenRightWorld = FloatArray(3)
  private val screenUpWorld = FloatArray(3)
  private val camFwdWorld = FloatArray(3)

  // Smoothed 3DoF angles (degrees)
  private var smoothYaw = 0f
  private var smoothPitch = 0f
  private var smoothRoll = 0f

  // 6DoF translation state (meters, m/s) in anchor frame
  private var velX = 0f
  private var velY = 0f
  private var velZ = 0f
  private var posX = 0f
  private var posY = 0f
  private var posZ = 0f
  private var lastAccelTimestampNs = 0L

  fun start() {
    lastAccelTimestampNs = 0L
    rotationSensor?.let {
      sensorManager.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME)
    }
    linearAccelSensor?.let {
      sensorManager.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME)
    }
  }

  fun stop() {
    sensorManager.unregisterListener(this)
    lastAccelTimestampNs = 0L
  }

  fun recenter() {
    if (hasRotationMatrix) {
      captureOriginFromCurrent()
    } else {
      pendingRecenter = true
    }
    smoothYaw = 0f
    smoothPitch = 0f
    velX = 0f
    velY = 0f
    velZ = 0f
    posX = 0f
    posY = 0f
    posZ = 0f
    _pose.value =
      _pose.value.copy(
        yawDeg = 0f,
        pitchDeg = 0f,
        txMeters = 0f,
        tyMeters = 0f,
        tzMeters = 0f,
      )
  }

  private fun currentDisplayRotation(): Int {
    return runCatching {
        displayManager?.getDisplay(Display.DEFAULT_DISPLAY)?.rotation
      }
      .getOrNull() ?: Surface.ROTATION_0
  }

  private fun updateWorldBasisFromRotationMatrix() {
    val rot = currentDisplayRotation()
    // Screen Right & Screen Up in device coordinates, Camera Forward = (0, 0, -1)
    val rx: Float
    val ry: Float
    val ux: Float
    val uy: Float
    when (rot) {
      Surface.ROTATION_90 -> {
        rx = 0f; ry = -1f
        ux = 1f; uy = 0f
      }
      Surface.ROTATION_180 -> {
        rx = -1f; ry = 0f
        ux = 0f; uy = -1f
      }
      Surface.ROTATION_270 -> {
        rx = 0f; ry = 1f
        ux = -1f; uy = 0f
      }
      else -> {
        rx = 1f; ry = 0f
        ux = 0f; uy = 1f
      }
    }

    // Row-major R * v_dev
    screenRightWorld[0] = rotationMatrix[0] * rx + rotationMatrix[1] * ry
    screenRightWorld[1] = rotationMatrix[3] * rx + rotationMatrix[4] * ry
    screenRightWorld[2] = rotationMatrix[6] * rx + rotationMatrix[7] * ry

    screenUpWorld[0] = rotationMatrix[0] * ux + rotationMatrix[1] * uy
    screenUpWorld[1] = rotationMatrix[3] * ux + rotationMatrix[4] * uy
    screenUpWorld[2] = rotationMatrix[6] * ux + rotationMatrix[7] * uy

    // Rear camera forward in device coords is (0, 0, -1)
    camFwdWorld[0] = -rotationMatrix[2]
    camFwdWorld[1] = -rotationMatrix[5]
    camFwdWorld[2] = -rotationMatrix[8]
  }

  private fun captureOriginFromCurrent() {
    updateWorldBasisFromRotationMatrix()
    System.arraycopy(screenRightWorld, 0, originRight, 0, 3)
    System.arraycopy(screenUpWorld, 0, originUp, 0, 3)
    System.arraycopy(camFwdWorld, 0, originFwd, 0, 3)
    hasInitializedOrigin = true
    pendingRecenter = false
  }

  override fun onSensorChanged(event: SensorEvent) {
    when (event.sensor.type) {
      Sensor.TYPE_GAME_ROTATION_VECTOR,
      Sensor.TYPE_ROTATION_VECTOR -> handleRotationEvent(event)
      Sensor.TYPE_LINEAR_ACCELERATION -> handleLinearAccelEvent(event)
    }
  }

  private fun handleRotationEvent(event: SensorEvent) {
    SensorManager.getRotationMatrixFromVector(rotationMatrix, event.values)
    hasRotationMatrix = true
    updateWorldBasisFromRotationMatrix()

    if (!hasInitializedOrigin || pendingRecenter) {
      captureOriginFromCurrent()
    }

    // Project camera forward vector into the world-anchored basis:
    // +x = turning RIGHT, +y = tilting UP, +z = looking FORWARD
    val fx = dot(camFwdWorld, originRight)
    val fy = dot(camFwdWorld, originUp).coerceIn(-1f, 1f)
    val fz = dot(camFwdWorld, originFwd)

    val radToDeg = (180.0 / PI).toFloat()
    val rawYawDeg = atan2(fx, fz) * radToDeg
    val rawPitchDeg = asin(fy) * radToDeg
    val rawRollDeg = atan2(-screenRightWorld[2], screenUpWorld[2]) * radToDeg

    val alpha = 0.25f
    smoothYaw = lerpAngle(smoothYaw, rawYawDeg, alpha)
    smoothPitch += (rawPitchDeg - smoothPitch) * alpha
    smoothRoll = lerpAngle(smoothRoll, rawRollDeg, alpha)

    _pose.value =
      _pose.value.copy(
        yawDeg = smoothYaw,
        pitchDeg = smoothPitch,
        rollDeg = smoothRoll,
        hasSensor = true,
      )
  }

  private fun handleLinearAccelEvent(event: SensorEvent) {
    if (!hasRotationMatrix || !hasInitializedOrigin) return
    if (lastAccelTimestampNs == 0L) {
      lastAccelTimestampNs = event.timestamp
      return
    }
    val dt = ((event.timestamp - lastAccelTimestampNs) * 1e-9f).coerceIn(0f, 0.05f)
    lastAccelTimestampNs = event.timestamp
    if (dt <= 0.001f) return

    val axDev = event.values[0]
    val ayDev = event.values[1]
    val azDev = event.values[2]

    // Transform device linear acceleration into world coordinates
    val awx = rotationMatrix[0] * axDev + rotationMatrix[1] * ayDev + rotationMatrix[2] * azDev
    val awy = rotationMatrix[3] * axDev + rotationMatrix[4] * ayDev + rotationMatrix[5] * azDev
    val awz = rotationMatrix[6] * axDev + rotationMatrix[7] * ayDev + rotationMatrix[8] * azDev

    // Project world linear acceleration onto anchor right, up, forward axes
    var aRight = awx * originRight[0] + awy * originRight[1] + awz * originRight[2]
    var aUp = awx * originUp[0] + awy * originUp[1] + awz * originUp[2]
    var aFwd = awx * originFwd[0] + awy * originFwd[1] + awz * originFwd[2]

    val mag = sqrt(aRight * aRight + aUp * aUp + aFwd * aFwd)
    val deadzone = 0.16f
    if (abs(aRight) < deadzone) aRight = 0f
    if (abs(aUp) < deadzone) aUp = 0f
    if (abs(aFwd) < deadzone) aFwd = 0f

    aRight = aRight.coerceIn(-12f, 12f)
    aUp = aUp.coerceIn(-12f, 12f)
    aFwd = aFwd.coerceIn(-12f, 12f)

    // Integrate velocity with ZUPT stationary damping to prevent IMU integration runaway
    velX += aRight * dt
    velY += aUp * dt
    velZ += aFwd * dt

    val velDecay = if (mag < 0.24f) exp(-7.5f * dt) else exp(-2.4f * dt)
    velX *= velDecay
    velY *= velDecay
    velZ *= velDecay

    if (abs(velX) < 0.004f) velX = 0f
    if (abs(velY) < 0.004f) velY = 0f
    if (abs(velZ) < 0.004f) velZ = 0f

    posX = (posX + velX * dt).coerceIn(-0.85f, 0.85f)
    posY = (posY + velY * dt).coerceIn(-0.65f, 0.65f)
    posZ = (posZ + velZ * dt).coerceIn(-0.75f, 0.75f)

    // Gentle elastic room tether so residual IMU bias slowly settles rather than drifting permanently
    val tetherDecay = exp(-0.18f * dt)
    posX *= tetherDecay
    posY *= tetherDecay
    posZ *= tetherDecay

    _pose.value =
      _pose.value.copy(
        txMeters = posX,
        tyMeters = posY,
        tzMeters = posZ,
        has6DofAccel = true,
      )
  }

  override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

  private fun dot(a: FloatArray, b: FloatArray): Float =
    a[0] * b[0] + a[1] * b[1] + a[2] * b[2]

  private fun normalizeAngleDeg(deg: Float): Float {
    var d = deg % 360f
    if (d > 180f) d -= 360f
    if (d < -180f) d += 360f
    return d
  }

  private fun lerpAngle(current: Float, target: Float, alpha: Float): Float {
    val diff = normalizeAngleDeg(target - current)
    return normalizeAngleDeg(current + diff * alpha)
  }
}
