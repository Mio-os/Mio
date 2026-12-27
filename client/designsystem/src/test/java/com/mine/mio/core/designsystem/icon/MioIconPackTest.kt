package com.mine.mio.core.designsystem.icon

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class MioIconPackTest {

    @Test
    fun allIconKeysResolveCleanlyInDefaultPack() {
        for (key in MioIconKey.entries) {
            val vector = DefaultMioIconPack.resolve(key)
            assertTrue("Expected non-blank icon name for $key", vector.name.isNotBlank())
        }
        assertEquals(AppIcons.Back, DefaultMioIconPack.resolve(MioIconKey.Back))
        assertEquals(AppIcons.Close, DefaultMioIconPack.resolve(MioIconKey.Close))
        assertEquals(AppIcons.Settings_Check, DefaultMioIconPack.resolve(MioIconKey.Check))
        assertEquals(AppIcons.More_Vertical, DefaultMioIconPack.resolve(MioIconKey.MoreVertical))
        assertEquals(AppIcons.Add, DefaultMioIconPack.resolve(MioIconKey.Add))
        assertEquals(AppIcons.Search, DefaultMioIconPack.resolve(MioIconKey.Search))
        assertEquals(AppIcons.Chat_CopyOutline, DefaultMioIconPack.resolve(MioIconKey.Copy))
        assertEquals(AppIcons.Home_Tab, DefaultMioIconPack.resolve(MioIconKey.HomeTab))
        assertEquals(AppIcons.Home_Pets, DefaultMioIconPack.resolve(MioIconKey.HomePets))
        assertEquals(AppIcons.Home_Generation, DefaultMioIconPack.resolve(MioIconKey.HomeCreation))
        assertEquals(AppIcons.Settings_Preference, DefaultMioIconPack.resolve(MioIconKey.HomeSettings))
        assertEquals(AppIcons.Chat_Text, DefaultMioIconPack.resolve(MioIconKey.ChatText))
    }

    @Test
    fun customIconPackOverridesCheckAndFallsBackForAllOtherKeys() {
        val customCheck = ImageVector.Builder(
            name = "CustomCheck",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply {
            path(fill = SolidColor(Color.Black)) {
                moveTo(0f, 0f)
                lineTo(24f, 24f)
                close()
            }
        }.build()

        val customPack = object : MioIconPack {
            override fun resolve(key: MioIconKey): ImageVector = when (key) {
                MioIconKey.Check -> customCheck
                else -> DefaultMioIconPack.resolve(key)
            }
        }

        assertSame(customCheck, customPack.resolve(MioIconKey.Check))
        for (key in MioIconKey.entries) {
            if (key != MioIconKey.Check) {
                assertSame(
                    "Expected fallback to DefaultMioIconPack for $key",
                    DefaultMioIconPack.resolve(key),
                    customPack.resolve(key),
                )
            }
        }
    }
}
