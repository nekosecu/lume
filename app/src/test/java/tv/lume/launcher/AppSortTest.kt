package tv.lume.launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppSortTest {
    @Test fun `apps go to their section unless the user moved them`() {
        fun kind(name: String, category: Int = -1, isTv: Boolean = true, system: Boolean = false, chosen: AppKind? = null) = AppSort.kind(name, category, isTv, system, chosen)
        assertEquals(AppKind.WATCH, kind("SmartTube org.smarttube.stable")); assertEquals(AppKind.WATCH, kind("HDRezka com.falcofemoralis.hdrezkaapp"))
        assertEquals(AppKind.WATCH, kind("Wholphin com.github.damontecres.wholphin")); assertEquals(AppKind.WATCH, kind("Something New org.example.tv"))
        assertEquals(AppKind.MUSIC, kind("AuraMusic com.auramusic.app")); assertEquals(AppKind.MUSIC, kind("YT Music app.morphe.android.apps.youtube.music", isTv = false))
        assertEquals(AppKind.GAMES, kind("Pong org.pong", category = 0))
        assertEquals(AppKind.TOOLS, kind("LocalSend org.localsend.localsend_app")); assertEquals(AppKind.TOOLS, kind("Settings com.android.tv.settings", system = true))
        assertEquals(AppKind.TOOLS, kind("MT Manager bin.mt.plus", isTv = false))
        assertEquals(AppKind.WATCH, kind("Settings com.android.tv.settings", system = true, chosen = AppKind.WATCH))
    }

    @Test fun `moving steps over what is on screen, not over pins that are not installed`() {
        val pins = listOf("a", "gone", "b", "c")
        assertEquals(listOf("gone", "b", "a", "c"), AppSort.move(pins, listOf("a", "b", "c"), "a", 1))
        assertEquals(listOf("a", "gone", "c", "b"), AppSort.move(pins, listOf("a", "b", "c"), "c", -1))
        assertEquals(pins, AppSort.move(pins, listOf("a", "b", "c"), "c", 1))
        assertEquals(pins, AppSort.move(pins, listOf("a", "b", "c"), "a", -1))
    }

    @Test fun `YouTube apps are recognised under all their names`() {
        listOf("org.smarttube.stable", "app.smarttube.fdroid", "com.teamsmart.videomanager.tv", "com.liskovsoft.smartyoutubetv2", "com.google.android.youtube.tv").forEach { assertTrue(it, Opener.isYouTube(it)) }
        assertFalse(Opener.isYouTube("org.videolan.vlc"))
    }
}
