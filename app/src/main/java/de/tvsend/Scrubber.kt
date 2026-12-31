package de.tvsend

import kotlin.math.max

/**
 * Spulen wie mit einem Schieberegler: Tippen springt 10 Sekunden, Halten läuft immer schneller über die Leiste.
 * Erst nach dem Loslassen springt das Video dorthin. Zeiten in Millisekunden, Positionen in Sekunden.
 */
class Scrubber {
    var active = false
        private set
    /** Die Taste wird gehalten, nicht nur getippt. */
    var held = false
        private set
    var target = 0.0
        private set
    private var length = 0.0
    private var direction = 0
    private var pressedAt = 0L
    private var lastTick = 0L

    fun press(direction: Int, position: Double, length: Double, now: Long) {
        if (!active) { target = position; held = false }
        active = true
        this.length = length
        this.direction = direction
        pressedAt = now
        lastTick = now
        move(direction * STEP)
    }

    /** Regelmäßig aufrufen, solange die Taste unten ist. */
    fun tick(now: Long) {
        if (!active || direction == 0) return
        val since = now - pressedAt - HOLD_AFTER
        if (since > 0) {
            held = true
            val ramp = (since / 8000.0).coerceAtMost(1.0)
            // Acht Sekunden lang gleichmäßig schneller, bei langen Videos bis höchstens drei Minuten je Sekunde.
            val speed = SLOW + ((length / 30).coerceIn(2 * SLOW, FAST) - SLOW) * ramp
            move(direction * speed * (now - lastTick) / 1000.0)
        }
        lastTick = now
    }

    fun release() { direction = 0 }

    fun stop() { active = false; held = false; direction = 0 }

    val pressed get() = direction != 0

    private fun move(by: Double) { target = (target + by).coerceIn(0.0, max(0.0, length - 1)) }

    companion object {
        const val STEP = 10.0
        const val HOLD_AFTER = 400L
        private const val SLOW = 10.0
        private const val FAST = 180.0
    }
}
