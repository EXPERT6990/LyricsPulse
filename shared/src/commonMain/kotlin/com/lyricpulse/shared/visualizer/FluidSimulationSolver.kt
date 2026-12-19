package com.lyricpulse.shared.visualizer

import androidx.compose.ui.graphics.Color
import com.lyricpulse.shared.model.FluidSimConfig
import com.lyricpulse.shared.model.FluidVisualPreset
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Lightweight, zero-allocation 2D Eulerian Stable Fluids (Navier-Stokes) solver
 * sized dynamically (Eco 48x32, Balanced 68x44, Ultra 92x60) for smooth 60-120 FPS
 * rendering with negligible CPU/GPU overhead.
 */
class FluidSimulationSolver(
    initialWidth: Int = 68,
    initialHeight: Int = 44
) {
    var width: Int = initialWidth.coerceIn(24, 160)
        private set
    var height: Int = initialHeight.coerceIn(16, 120)
        private set

    private var cellCount: Int = width * height
    private var u = FloatArray(cellCount)
    private var v = FloatArray(cellCount)
    private var uPrev = FloatArray(cellCount)
    private var vPrev = FloatArray(cellCount)
    private var curl = FloatArray(cellCount)
    private var div = FloatArray(cellCount)
    private var pressure = FloatArray(cellCount)

    private var dyeR = FloatArray(cellCount)
    private var dyeG = FloatArray(cellCount)
    private var dyeB = FloatArray(cellCount)
    private var dyeRPrev = FloatArray(cellCount)
    private var dyeGPrev = FloatArray(cellCount)
    private var dyeBPrev = FloatArray(cellCount)

    val pixels: IntArray
        get() = pixelBuffer
    private var pixelBuffer = IntArray(cellCount)

    private var prevBeat: Float = 0f
    private var emitterPhase: Float = 0f

    fun resizeIfNeeded(newWidth: Int, newHeight: Int) {
        val w = newWidth.coerceIn(24, 160)
        val h = newHeight.coerceIn(16, 120)
        if (w == width && h == height) return
        width = w
        height = h
        cellCount = w * h
        u = FloatArray(cellCount)
        v = FloatArray(cellCount)
        uPrev = FloatArray(cellCount)
        vPrev = FloatArray(cellCount)
        curl = FloatArray(cellCount)
        div = FloatArray(cellCount)
        pressure = FloatArray(cellCount)
        dyeR = FloatArray(cellCount)
        dyeG = FloatArray(cellCount)
        dyeB = FloatArray(cellCount)
        dyeRPrev = FloatArray(cellCount)
        dyeGPrev = FloatArray(cellCount)
        dyeBPrev = FloatArray(cellCount)
        pixelBuffer = IntArray(cellCount)
    }

    /**
     * Injects directional velocity and colored dye at normalized coordinates [0..1].
     */
    fun splat(
        normX: Float,
        normY: Float,
        velX: Float,
        velY: Float,
        r: Float,
        g: Float,
        b: Float,
        radiusCells: Float = 3.2f
    ) {
        val cx = normX.coerceIn(0.03f, 0.97f) * (width - 1)
        val cy = normY.coerceIn(0.03f, 0.97f) * (height - 1)
        val rad = radiusCells.coerceIn(1.2f, 10f)
        val radSq = rad * rad

        val minX = max(1, (cx - rad * 2f).toInt())
        val maxX = min(width - 2, (cx + rad * 2f).toInt())
        val minY = max(1, (cy - rad * 2f).toInt())
        val maxY = min(height - 2, (cy + rad * 2f).toInt())

        for (y in minY..maxY) {
            val dy = y - cy
            val row = y * width
            for (x in minX..maxX) {
                val dx = x - cx
                val dSq = dx * dx + dy * dy
                if (dSq > radSq * 3.6f) continue
                val falloff = exp(-dSq / radSq)
                val idx = row + x
                u[idx] = (u[idx] + velX * falloff).coerceIn(-18f, 18f)
                v[idx] = (v[idx] + velY * falloff).coerceIn(-18f, 18f)
                dyeR[idx] = (dyeR[idx] + r * falloff).coerceIn(0f, 3.5f)
                dyeG[idx] = (dyeG[idx] + g * falloff).coerceIn(0f, 3.5f)
                dyeB[idx] = (dyeB[idx] + b * falloff).coerceIn(0f, 3.5f)
            }
        }
    }

    fun step(
        dtSec: Float,
        timeSec: Float,
        spectrum: ProcessedSpectrum,
        config: FluidSimConfig,
        palette: List<Color>,
        strength: Float,
        bassReactivity: Float,
        isPlaying: Boolean,
        isAodMode: Boolean
    ) {
        val dt = dtSec.coerceIn(0.004f, 0.033f)
        val driveStrength = strength.coerceIn(0.4f, 2.2f)
        val bassBoost = bassReactivity.coerceIn(0.5f, 2.2f)
        val activityScale = if (isPlaying) 1f else 0.28f
        val energy = ((spectrum.overallIntensity * 0.65f + spectrum.beatPulse * 0.55f) * driveStrength)
            .coerceIn(0.06f, 2.2f) * activityScale

        emitterPhase += dt * (0.65f + energy * 1.15f)
        injectAudioEmitters(
            timeSec = timeSec,
            spectrum = spectrum,
            config = config,
            palette = palette,
            energy = energy,
            bassBoost = bassBoost,
            isPlaying = isPlaying
        )

        // 1. Vorticity confinement adds crisp curling fluid plumes
        val vorticityAmount = config.vorticity.coerceIn(0.1f, 3.0f) * (if (isAodMode) 0.75f else 1f)
        applyVorticityConfinement(dt, vorticityAmount)

        // 2. Swap & advect velocity
        swapVelocity()
        advectField(u, uPrev, uPrev, vPrev, dt, 0.988f)
        advectField(v, vPrev, uPrev, vPrev, dt, 0.988f)

        // 3. Projection (make velocity field incompressible)
        project(iterations = if (isAodMode) 3 else 4)

        // 4. Swap & advect RGB dye channels with exponential decay
        swapDye()
        val decay = config.dyeDecay.coerceIn(0.88f, 0.994f)
        advectRgbDye(dt, decay)

        // 5. Pack tone-mapped luminous ARGB pixels (zero allocation)
        packArgbPixels(bloomIntensity = config.bloomIntensity.coerceIn(0.4f, 1.9f))
    }

    private fun injectAudioEmitters(
        timeSec: Float,
        spectrum: ProcessedSpectrum,
        config: FluidSimConfig,
        palette: List<Color>,
        energy: Float,
        bassBoost: Float,
        isPlaying: Boolean
    ) {
        val c0 = palette.getOrElse(0) { Color(0xFF38BDF8) }
        val c1 = palette.getOrElse(palette.size / 2) { Color(0xFFF59E0B) }
        val c2 = palette.lastOrNull() ?: Color(0xFFEC4899)

        val beatDelta = (spectrum.beatPulse - prevBeat).coerceAtLeast(0f)
        prevBeat = spectrum.beatPulse
        val beatTrigger = if (isPlaying && (beatDelta > 0.08f || spectrum.beatPulse > 0.58f)) {
            (0.45f + spectrum.beatPulse * 0.75f) * bassBoost
        } else {
            0.18f
        }

        when (config.preset) {
            FluidVisualPreset.VORTEX_PLUMES -> {
                // Counter-rotating colliding twin plumes inspired by dual mushroom vortex reference
                val angle = emitterPhase * 0.35f + 0.65f
                val dist = 0.27f
                val dx = cos(angle) * dist
                val dy = sin(angle) * dist
                val jetSpeed = (2.8f + energy * 5.2f + beatTrigger * 3.8f)

                val dyeScale = (0.14f + energy * 0.26f)
                splat(
                    normX = 0.5f - dx,
                    normY = 0.5f - dy,
                    velX = cos(angle) * jetSpeed,
                    velY = sin(angle) * jetSpeed,
                    r = c0.red * dyeScale,
                    g = c0.green * dyeScale,
                    b = c0.blue * dyeScale,
                    radiusCells = 3.2f
                )
                splat(
                    normX = 0.5f + dx,
                    normY = 0.5f + dy,
                    velX = -cos(angle) * jetSpeed,
                    velY = -sin(angle) * jetSpeed,
                    r = c1.red * dyeScale,
                    g = c1.green * dyeScale,
                    b = c1.blue * dyeScale,
                    radiusCells = 3.2f
                )
            }

            FluidVisualPreset.GLOWING_TENDRILS -> {
                // Agile glowing tendrils weaving smoky trails across dark space
                val count = 5
                for (i in 0 until count) {
                    val p = emitterPhase * (0.8f + i * 0.14f) + i * (2f * PI.toFloat() / count)
                    val x = 0.5f + 0.34f * cos(p * 1.1f + sin(p * 0.5f))
                    val y = 0.5f + 0.34f * sin(p * 0.9f - cos(p * 0.6f))
                    val vx = -sin(p * 1.1f) * (2.6f + energy * 4.5f)
                    val vy = cos(p * 0.9f) * (2.6f + energy * 4.5f)
                    val col = palette[i % palette.size]
                    val lum = 0.12f + spectrum.bands[(i * spectrum.bands.size / count).coerceIn(0, spectrum.bands.lastIndex)] * 0.28f
                    splat(
                        normX = x,
                        normY = y,
                        velX = vx,
                        velY = vy,
                        r = col.red * lum,
                        g = col.green * lum,
                        b = col.blue * lum,
                        radiusCells = 2.1f
                    )
                }
            }

            FluidVisualPreset.PLASMA_SWIRL -> {
                // Dense layered color-ink swirls with counter-rotating eddies
                val swirl1 = timeSec * 0.72f
                val swirl2 = -timeSec * 0.58f
                val speed = 2.4f + energy * 4.2f
                val dyeScale = 0.16f + energy * 0.24f

                splat(
                    normX = 0.5f + 0.24f * cos(swirl1),
                    normY = 0.5f + 0.24f * sin(swirl1),
                    velX = -sin(swirl1) * speed + cos(swirl1 * 2f) * beatTrigger * 2.5f,
                    velY = cos(swirl1) * speed + sin(swirl1 * 2f) * beatTrigger * 2.5f,
                    r = c0.red * dyeScale,
                    g = c0.green * dyeScale,
                    b = c0.blue * dyeScale,
                    radiusCells = 3.8f
                )
                splat(
                    normX = 0.5f + 0.24f * cos(swirl2 + 2.1f),
                    normY = 0.5f + 0.24f * sin(swirl2 + 2.1f),
                    velX = sin(swirl2) * speed,
                    velY = -cos(swirl2) * speed,
                    r = c1.red * dyeScale,
                    g = c1.green * dyeScale,
                    b = c1.blue * dyeScale,
                    radiusCells = 3.8f
                )
                splat(
                    normX = 0.5f + 0.18f * cos(swirl1 * 1.4f + 4.2f),
                    normY = 0.5f + 0.18f * sin(swirl1 * 1.4f + 4.2f),
                    velX = cos(swirl2 * 1.3f) * speed * 0.8f,
                    velY = sin(swirl2 * 1.3f) * speed * 0.8f,
                    r = c2.red * dyeScale,
                    g = c2.green * dyeScale,
                    b = c2.blue * dyeScale,
                    radiusCells = 3.4f
                )
            }

            FluidVisualPreset.PRISM_BOKEH -> {
                // High-contrast rainbow fluid currents paired with crisp bokeh sparkles in Canvas
                for (i in 0 until 3) {
                    val phase = emitterPhase * (0.95f + i * 0.22f) + i * 2.09f
                    val hue = ((timeSec * 52f + i * 115f) % 360f + 360f) % 360f
                    val col = Color.hsv(hue, 0.94f, 1f)
                    val x = 0.5f + 0.30f * cos(phase)
                    val y = 0.5f + 0.30f * sin(phase * 1.25f)
                    val vx = -sin(phase) * (2.8f + energy * 4.6f)
                    val vy = cos(phase * 1.25f) * (2.8f + energy * 4.6f)
                    val lum = 0.14f + (spectrum.midEnergy + spectrum.trebleEnergy) * 0.20f
                    splat(
                        normX = x,
                        normY = y,
                        velX = vx,
                        velY = vy,
                        r = col.red * lum,
                        g = col.green * lum,
                        b = col.blue * lum,
                        radiusCells = 2.8f
                    )
                }
            }
        }
    }

    private fun applyVorticityConfinement(dt: Float, eps: Float) {
        val w = width
        val h = height
        for (y in 1 until h - 1) {
            val row = y * w
            for (x in 1 until w - 1) {
                val idx = row + x
                val dvdx = v[idx + 1] - v[idx - 1]
                val dudy = u[idx + w] - u[idx - w]
                curl[idx] = 0.5f * (dvdx - dudy)
            }
        }

        val scale = eps * dt
        for (y in 2 until h - 2) {
            val row = y * w
            for (x in 2 until w - 2) {
                val idx = row + x
                val dx = abs(curl[idx + 1]) - abs(curl[idx - 1])
                val dy = abs(curl[idx + w]) - abs(curl[idx - w])
                val len = sqrt(dx * dx + dy * dy) + 1e-5f
                val nx = dx / len
                val ny = dy / len
                val c = curl[idx]
                u[idx] += ny * c * scale
                v[idx] -= nx * c * scale
            }
        }
    }

    private fun project(iterations: Int) {
        val w = width
        val h = height
        for (y in 1 until h - 1) {
            val row = y * w
            for (x in 1 until w - 1) {
                val idx = row + x
                div[idx] = -0.5f * (
                    (u[idx + 1] - u[idx - 1]) +
                        (v[idx + w] - v[idx - w])
                    )
                pressure[idx] = 0f
            }
        }

        for (iter in 0 until iterations) {
            for (y in 1 until h - 1) {
                val row = y * w
                for (x in 1 until w - 1) {
                    val idx = row + x
                    pressure[idx] = 0.25f * (
                        div[idx] +
                            pressure[idx - 1] + pressure[idx + 1] +
                            pressure[idx - w] + pressure[idx + w]
                        )
                }
            }
        }

        for (y in 1 until h - 1) {
            val row = y * w
            for (x in 1 until w - 1) {
                val idx = row + x
                u[idx] = (u[idx] - 0.5f * (pressure[idx + 1] - pressure[idx - 1])).coerceIn(-20f, 20f)
                v[idx] = (v[idx] - 0.5f * (pressure[idx + w] - pressure[idx - w])).coerceIn(-20f, 20f)
            }
        }
    }

    private fun advectField(
        dst: FloatArray,
        src: FloatArray,
        velX: FloatArray,
        velY: FloatArray,
        dt: Float,
        dissipation: Float
    ) {
        val w = width
        val h = height
        val maxX = w - 1.001f
        val maxY = h - 1.001f
        val dtX = dt * (w * 0.42f)
        val dtY = dt * (h * 0.42f)

        for (y in 1 until h - 1) {
            val row = y * w
            for (x in 1 until w - 1) {
                val idx = row + x
                val px = (x - dtX * velX[idx]).coerceIn(0.5f, maxX - 0.5f)
                val py = (y - dtY * velY[idx]).coerceIn(0.5f, maxY - 0.5f)
                val x0 = px.toInt()
                val y0 = py.toInt()
                val x1 = x0 + 1
                val y1 = y0 + 1
                val sx = px - x0
                val sy = py - y0
                val row0 = y0 * w
                val row1 = y1 * w

                val v00 = src[row0 + x0]
                val v10 = src[row0 + x1]
                val v01 = src[row1 + x0]
                val v11 = src[row1 + x1]

                val top = v00 + sx * (v10 - v00)
                val bot = v01 + sx * (v11 - v01)
                dst[idx] = (top + sy * (bot - top)) * dissipation
            }
        }
    }

    private fun advectRgbDye(dt: Float, decay: Float) {
        val w = width
        val h = height
        val maxX = w - 1.001f
        val maxY = h - 1.001f
        val dtX = dt * (w * 0.42f)
        val dtY = dt * (h * 0.42f)

        for (y in 1 until h - 1) {
            val row = y * w
            for (x in 1 until w - 1) {
                val idx = row + x
                val px = (x - dtX * u[idx]).coerceIn(0.5f, maxX - 0.5f)
                val py = (y - dtY * v[idx]).coerceIn(0.5f, maxY - 0.5f)
                val x0 = px.toInt()
                val y0 = py.toInt()
                val x1 = x0 + 1
                val y1 = y0 + 1
                val sx = px - x0
                val sy = py - y0
                val oneMinusSx = 1f - sx
                val oneMinusSy = 1f - sy

                val w00 = oneMinusSx * oneMinusSy
                val w10 = sx * oneMinusSy
                val w01 = oneMinusSx * sy
                val w11 = sx * sy

                val i00 = y0 * w + x0
                val i10 = i00 + 1
                val i01 = y1 * w + x0
                val i11 = i01 + 1

                dyeR[idx] = (dyeRPrev[i00] * w00 + dyeRPrev[i10] * w10 + dyeRPrev[i01] * w01 + dyeRPrev[i11] * w11) * decay
                dyeG[idx] = (dyeGPrev[i00] * w00 + dyeGPrev[i10] * w10 + dyeGPrev[i01] * w01 + dyeGPrev[i11] * w11) * decay
                dyeB[idx] = (dyeBPrev[i00] * w00 + dyeBPrev[i10] * w10 + dyeBPrev[i01] * w01 + dyeBPrev[i11] * w11) * decay
            }
        }
    }

    private fun packArgbPixels(bloomIntensity: Float) {
        for (i in 0 until cellCount) {
            val rawR = dyeR[i] * bloomIntensity
            val rawG = dyeG[i] * bloomIntensity
            val rawB = dyeB[i] * bloomIntensity

            val peak = max(rawR, max(rawG, rawB))
            if (peak <= 0.004f) {
                pixelBuffer[i] = 0
                continue
            }

            // Luminous white-core bloom shoulder: bright overlapping fluids naturally glow hot
            val coreBoost = (peak - 0.85f).coerceAtLeast(0f) * 0.42f
            val r = ((rawR + coreBoost) / (1f + (rawR + coreBoost) * 0.35f)).coerceIn(0f, 1f)
            val g = ((rawG + coreBoost) / (1f + (rawG + coreBoost) * 0.35f)).coerceIn(0f, 1f)
            val b = ((rawB + coreBoost) / (1f + (rawB + coreBoost) * 0.35f)).coerceIn(0f, 1f)
            val alpha = (peak * 1.35f).coerceIn(0f, 1f)

            val ai = (alpha * 255f + 0.5f).toInt().coerceIn(0, 255)
            val ri = (r * 255f + 0.5f).toInt().coerceIn(0, 255)
            val gi = (g * 255f + 0.5f).toInt().coerceIn(0, 255)
            val bi = (b * 255f + 0.5f).toInt().coerceIn(0, 255)
            pixelBuffer[i] = (ai shl 24) or (ri shl 16) or (gi shl 8) or bi
        }
    }

    private fun swapVelocity() {
        val tmpU = u; u = uPrev; uPrev = tmpU
        val tmpV = v; v = vPrev; vPrev = tmpV
    }

    private fun swapDye() {
        val tr = dyeR; dyeR = dyeRPrev; dyeRPrev = tr
        val tg = dyeG; dyeG = dyeGPrev; dyeGPrev = tg
        val tb = dyeB; dyeB = dyeBPrev; dyeBPrev = tb
    }
}
