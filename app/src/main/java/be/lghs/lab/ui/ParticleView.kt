package be.lghs.lab.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.util.AttributeSet
import android.view.View
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.random.Random

/**
 * Étincelles de l'accueil : une gerbe qui part du nom, puis des paillettes qui montent
 * doucement. Ronds simples dessinés sur le canvas (pas de flou), ~200 au maximum : léger
 * pour le GPU de la box. Ne redessine que tant qu'il reste des particules.
 */
class ParticleView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {

    private class Particle(
        var x: Float, var y: Float, var vx: Float, var vy: Float,
        val size: Float, val color: Int, val life: Float, val gravity: Float,
        var age: Float = 0f,
    )

    private val particles = mutableListOf<Particle>()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val dp = resources.displayMetrics.density
    private var lastFrameNs = 0L
    private var sparkleUntilNs = 0L
    private var sparkleCarry = 0f

    /** Gerbe depuis ([cx], [cy]), puis paillettes pendant [sparkleMs]. */
    fun burst(cx: Float, cy: Float, sparkleMs: Long) {
        repeat(BURST) {
            val angle = Random.nextFloat() * 2 * Math.PI.toFloat()
            val speed = (120 + Random.nextFloat() * 560) * dp
            particles += Particle(
                x = cx + (Random.nextFloat() - 0.5f) * 240 * dp, y = cy + (Random.nextFloat() - 0.5f) * 60 * dp,
                vx = cos(angle) * speed, vy = sin(angle) * speed * 0.7f,
                size = (1.5f + Random.nextFloat() * 3.5f) * dp, color = COLORS.random(),
                life = 1.4f + Random.nextFloat() * 1.8f, gravity = 90 * dp,
            )
        }
        sparkleUntilNs = System.nanoTime() + sparkleMs * 1_000_000
        lastFrameNs = 0L
        postInvalidateOnAnimation()
    }

    fun clear() {
        particles.clear()
        sparkleUntilNs = 0L
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val now = System.nanoTime()
        val dt = if (lastFrameNs == 0L) 0f else ((now - lastFrameNs) / 1e9f).coerceAtMost(0.1f)
        lastFrameNs = now

        // Paillettes : quelques-unes par image, du bas de l'écran vers le haut
        if (now < sparkleUntilNs && width > 0) {
            sparkleCarry += dt * SPARKLES_PER_SEC
            val count = sparkleCarry.toInt()
            sparkleCarry -= count
            repeat(count) {
                particles += Particle(
                    x = Random.nextFloat() * width, y = height + 10 * dp,
                    vx = (Random.nextFloat() - 0.5f) * 30 * dp, vy = -(40 + Random.nextFloat() * 90) * dp,
                    size = (1f + Random.nextFloat() * 2.5f) * dp, color = COLORS.random(),
                    life = 3f + Random.nextFloat() * 3f, gravity = 0f,
                )
            }
        }

        val drag = 0.9f.pow(dt * 10)
        val it = particles.iterator()
        while (it.hasNext()) {
            val p = it.next()
            p.age += dt
            if (p.age >= p.life) { it.remove(); continue }
            p.vx *= drag
            p.vy = p.vy * drag + p.gravity * dt
            p.x += p.vx * dt
            p.y += p.vy * dt
            // Apparition rapide, extinction progressive, léger scintillement
            val t = p.age / p.life
            val fade = (if (t < 0.1f) t / 0.1f else 1 - (t - 0.1f) / 0.9f).coerceIn(0f, 1f)
            val twinkle = 0.75f + 0.25f * sin(p.age * 18 + p.x)
            paint.color = p.color
            paint.alpha = (255 * fade * twinkle).toInt().coerceIn(0, 255)
            canvas.drawCircle(p.x, p.y, p.size, paint)
        }

        if (particles.isNotEmpty() || now < sparkleUntilNs) postInvalidateOnAnimation() else lastFrameNs = 0L
    }

    private companion object {
        const val BURST = 140
        const val SPARKLES_PER_SEC = 18f
        val COLORS = listOf(
            Color.rgb(0xF5, 0xC5, 0x18), Color.rgb(0xF5, 0xC5, 0x18), Color.rgb(0xFF, 0xE0, 0x7A),
            Color.WHITE, Color.rgb(0xFF, 0x9A, 0x3C),
        )
    }
}
