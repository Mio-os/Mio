package com.mine.mio.core.designsystem.icon

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class MioIconPackTest {

    @Test
    fun retiredL2aIconClassesArePhysicallyDeleted() {
        val retired = listOf(
            "com.mine.mio.core.designsystem.icon.AppIcons",
            "com.mine.mio.core.designsystem.icon.DefaultMioIconPack",
            "com.mine.mio.core.designsystem.icon.DelegatingMioIconPack",
        )
        for (fqcn in retired) {
            assertThrows(
                "Wave 6: $fqcn must be physically deleted from :client:designsystem",
                ClassNotFoundException::class.java,
            ) {
                Class.forName(fqcn)
            }
        }
    }

    @Test
    fun mioIconKeyCatalogContainsAll100UniqueKeysAndCustomIconPackResolvesEveryKey() {
        assertEquals(
            "Expected canonical 100 MioIconKey entries",
            100,
            MioIconKey.entries.size,
        )
        assertEquals(
            MioIconKey.entries.size,
            MioIconKey.entries.map { it.name }.toSet().size,
        )

        val fallbackVectors = MioIconKey.entries.associateWith { key ->
            ImageVector.Builder(
                name = "Stub_${key.name}",
                defaultWidth = 24.dp,
                defaultHeight = 24.dp,
                viewportWidth = 24f,
                viewportHeight = 24f,
            ).apply {
                path(fill = SolidColor(Color.Black)) {
                    moveTo(2f, 2f)
                    lineTo(22f, 22f)
                    close()
                }
            }.build()
        }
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

        val pack = object : MioIconPack {
            override fun resolve(key: MioIconKey): ImageVector =
                if (key == MioIconKey.Check) customCheck else fallbackVectors.getValue(key)
        }

        assertSame(customCheck, pack.resolve(MioIconKey.Check))
        for (key in MioIconKey.entries) {
            val vector = pack.resolve(key)
            assertTrue("Expected non-blank icon name for $key", vector.name.isNotBlank())
            if (key != MioIconKey.Check) {
                assertSame(fallbackVectors.getValue(key), vector)
            }
        }
    }
}
