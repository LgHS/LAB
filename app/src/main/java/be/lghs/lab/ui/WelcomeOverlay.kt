package be.lghs.lab.ui

import android.view.View
import android.view.animation.AccelerateInterpolator
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.TextView

/**
 * « WELCOME » plein écran à l'ouverture de la porte : le voile apparaît en fondu, le titre
 * monte, le trait s'étire, le nom apparaît avec un léger rebond et une gerbe d'étincelles,
 * puis le texte s'efface avant le voile. Plusieurs personnes à la suite : une annonce après
 * l'autre. Uniquement des propriétés de vue animées et des ronds dessinés : léger pour le
 * GPU de la box. Un nom long rétrécit, jusqu'à passer sur deux lignes (voir activity_main).
 */
class WelcomeOverlay(
    private val root: View,
    private val particles: ParticleView,
    private val title: TextView,
    private val line: View,
    private val name: TextView,
) {
    private val queue = ArrayDeque<String>()
    private var playing = false
    private val density = root.resources.displayMetrics.density
    private val texts get() = listOf(title, line, name)

    fun show(person: String) {
        queue.addLast(person)
        if (!playing) next()
    }

    private fun next() {
        val person = queue.removeFirstOrNull() ?: run { playing = false; return }
        playing = true
        name.text = person

        (texts + root).forEach { it.animate().cancel() }
        particles.clear()
        root.alpha = 0f
        root.visibility = View.VISIBLE
        title.alpha = 0f
        title.translationY = 40 * density
        line.alpha = 1f
        line.scaleX = 0f
        name.alpha = 0f
        name.scaleX = 0.6f
        name.scaleY = 0.6f

        root.animate().alpha(1f).setStartDelay(0).setDuration(FADE_IN_MS)
            .setInterpolator(DecelerateInterpolator()).start()
        title.animate().alpha(1f).translationY(0f).setStartDelay(300).setDuration(700)
            .setInterpolator(DecelerateInterpolator()).start()
        line.animate().scaleX(1f).setStartDelay(550).setDuration(700)
            .setInterpolator(DecelerateInterpolator()).start()
        name.animate().alpha(1f).scaleX(1f).scaleY(1f).setStartDelay(800).setDuration(900)
            .setInterpolator(OvershootInterpolator(1.4f)).start()

        // Gerbe au moment où le nom apparaît, centrée sur lui
        root.postDelayed({
            val nameLoc = IntArray(2).also(name::getLocationInWindow)
            val viewLoc = IntArray(2).also(particles::getLocationInWindow)
            particles.burst(
                cx = nameLoc[0] - viewLoc[0] + name.width / 2f,
                cy = nameLoc[1] - viewLoc[1] + name.height / 2f,
                sparkleMs = SHOWN_MS - 1_000,
            )
        }, 900)

        // Le texte s'efface d'abord, puis le voile (les étincelles restantes avec lui)
        root.postDelayed({
            texts.forEach {
                it.animate().alpha(0f).setStartDelay(0).setDuration(TEXT_FADE_OUT_MS)
                    .setInterpolator(AccelerateInterpolator()).start()
            }
            root.animate().alpha(0f).setStartDelay(TEXT_FADE_OUT_MS / 2).setDuration(FADE_OUT_MS)
                .setInterpolator(AccelerateInterpolator()).withEndAction {
                    root.visibility = View.GONE
                    particles.clear()
                    next()
                }.start()
        }, SHOWN_MS)
    }

    private companion object {
        const val FADE_IN_MS = 700L
        const val TEXT_FADE_OUT_MS = 600L
        const val FADE_OUT_MS = 900L
        /** Temps à l'écran avant le fondu de sortie. */
        const val SHOWN_MS = 6_500L
    }
}
