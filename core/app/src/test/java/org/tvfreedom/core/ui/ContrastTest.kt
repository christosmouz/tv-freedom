package org.tvfreedom.core.ui

import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/** Every colour of words and of the highlight, on every background and every kind of page, at every point of the screen. */
class ContrastTest {
    private class Rgb(val r: Float, val g: Float, val b: Float) {
        fun under(c: Color, a: Float = c.alpha) = Rgb(c.red * a + r * (1 - a), c.green * a + g * (1 - a), c.blue * a + b * (1 - a))
        val light: Double get() = 0.2126 * linear(r) + 0.7152 * linear(g) + 0.0722 * linear(b)
        private fun linear(v: Float) = if (v <= 0.04045f) v / 12.92 else ((v + 0.055) / 1.055).pow(2.4)
    }

    private fun contrast(a: Rgb, b: Rgb) = (max(a.light, b.light) + 0.05) / (min(a.light, b.light) + 0.05)

    /** What [Backdrop] paints at one point of the screen, from the same numbers. */
    private fun point(look: Look, x: Float, y: Float): Rgb {
        var at = Rgb(look.base.red, look.base.green, look.base.blue)
        for (p in poolsOf(look)) {
            val t = (hypot((x - p.x) * 16f, (y - p.y) * 9f) / (p.radius * 16f)).coerceIn(0f, 1f)
            val a = if (t < 0.55f) p.strength * (1 - 0.65f * t / 0.55f) else p.strength * 0.35f * (1 - (t - 0.55f) / 0.45f)
            at = at.under(p.color, a)
        }
        return at.under(Color.Black, SETTLE * ((y - 0.35f) / 0.65f).coerceIn(0f, 1f))
    }

    /** Everything between the margins that every page keeps: the screen is 960 by 540. */
    private val spots = Tokens.Space.SafeX.value.let { side -> (0..30).map { side + it * (960 - 2 * side) / 30 } }
        .flatMap { x -> Tokens.Space.SafeY.value.let { edge -> (0..18).map { x / 960 to (edge + it * (540 - edge) / 18) / 540 } } }
    private val kinds = listOf(Pages.Color, Pages.Light, Pages.Dark)

    private fun check(what: String, least: Double, contrast: Double) = assertTrue("$what: %.2f, needs %.1f".format(contrast, least), contrast >= least)

    private fun everywhere(block: (String, Rgb, Palette) -> Unit) {
        for (look in Looks.all) for (kind in kinds) for ((x, y) in spots) {
            block("${look.name}, ${kind.title}, at %.2f %.2f".format(x, y), point(look, x, y).under(kind.veil), kind.palette)
        }
    }

    @Test fun `words can be read on the page and on every surface`() = everywhere { where, page, p ->
        for ((ground, back) in listOf("page" to page, "row" to page.under(p.FillSubtle), "strong row" to page.under(p.Fill), "glass" to page.under(p.Glass))) {
            for ((name, ink) in listOf("text" to p.Label, "second text" to p.LabelSecondary, "third text" to p.LabelTertiary)) {
                check("$name on $ground, $where", 4.5, contrast(back.under(ink), back))
            }
        }
        val row = page.under(p.FillSubtle)
        check("warning on row, $where", 4.5, contrast(row.under(p.Warning), row))
    }

    @Test fun `the highlight is clear, and so are the words in it`() = everywhere { where, page, p ->
        for (back in listOf(page, page.under(p.FillSubtle))) {
            check("highlight, $where", 3.0, contrast(back.under(p.Highlight), back))
            check("ring, $where", 3.0, contrast(back.under(p.FocusRing), back))
        }
        val on = page.under(p.Highlight)
        check("text in the highlight, $where", 4.5, contrast(on.under(p.OnHighlight), on))
        check("second text in the highlight, $where", 4.5, contrast(on.under(p.OnHighlightSecondary), on))
    }

    @Test fun `ticks and signs are clear on a row`() = everywhere { where, page, p ->
        val row = page.under(p.FillSubtle)
        check("tick, $where", 3.0, contrast(row.under(p.Protected), row))
    }
}
