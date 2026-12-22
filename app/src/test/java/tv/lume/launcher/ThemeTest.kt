package tv.lume.launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ThemeTest {
    @Test fun `text can be read on every background in every style`() {
        for (p in Preset.entries) for (style in Style.entries) {
            val look = Palette.of(style, p.low, p.high, p.vivid or (0xFF shl 24))
            val grounds = listOf(p.low, p.high, Tone.over(look.card, p.high), Tone.over(look.panel, p.high), Tone.over(look.card, p.low), Tone.over(look.panel, p.low))
            for (g in grounds) for ((what, c) in listOf("text" to -1, "muted" to look.muted, "faint" to look.faint, "accent" to look.accent, "focus" to look.focus))
                assertTrue("$p $style $what ${Tone.contrast(c, g)}", Tone.contrast(c, g) >= 4.45)
            assertTrue("$p $style focused row ${Tone.contrast(look.onFocus, look.focus)}", Tone.contrast(look.onFocus, look.focus) >= 4.5)
        }
    }

    @Test fun `any photo is dimmed until white can be read on it`() {
        for (c in listOf(-1, 0xFFFFFF00.toInt(), 0xFF808080.toInt(), 0xFF101010.toInt())) {
            val dimmed = Tone.mix(c, 0xFF shl 24, Tone.veil(c))
            assertTrue(Tone.contrast(-1, dimmed) >= 7)
            for (style in Style.entries) Palette.of(style, 0xFF101010.toInt(), dimmed, c).let { assertTrue(Tone.contrast(it.muted, dimmed) >= 4.5) }
        }
    }

    @Test fun `known contrasts`() { assertEquals(21.0, Tone.contrast(-1, 0xFF shl 24), 0.01); assertEquals(1.0, Tone.contrast(-1, -1), 0.0) }
}
