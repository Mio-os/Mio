package com.mine.minechat.feature.chat.message.parts

import androidx.a2ui.compose.ui.catalog.A2uiBasicCatalogV1
import androidx.a2ui.compose.ui.catalog.A2uiBasicCatalogV1.TextField.Variant.LongText
import androidx.a2ui.compose.ui.catalog.A2uiBasicCatalogV1.TextField.Variant.Number
import androidx.a2ui.compose.ui.catalog.A2uiBasicCatalogV1.TextField.Variant.Obscured
import androidx.a2ui.compose.ui.catalog.A2uiBasicCatalogV1.TextField.Variant.ShortText
import androidx.compose.ui.text.input.KeyboardType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

// A2UI TextField 渲染器的纯函数语义（JVM 可测部分）：
// variant → 键盘类型、checks/validationRegexp → 错误文案，两条都与官方反汇编口径对齐。
class A2uiTextFieldTest {

    private fun rule(condition: Boolean, message: String) = A2uiBasicCatalogV1.CheckRule(condition, message)

    @Test
    fun `number variant uses number keyboard`() {
        assertEquals(KeyboardType.Number, a2uiKeyboardType(Number))
    }

    @Test
    fun `obscured variant uses password keyboard`() {
        assertEquals(KeyboardType.Password, a2uiKeyboardType(Obscured))
    }

    @Test
    fun `short and long text use plain keyboard`() {
        assertEquals(KeyboardType.Text, a2uiKeyboardType(ShortText))
        assertEquals(KeyboardType.Text, a2uiKeyboardType(LongText))
    }

    @Test
    fun `failed check wins over regexp and reports its own message`() {
        val error = a2uiFieldError(
            text = "abc",
            variant = ShortText,
            validationRegexp = "^\\d+$",
            checks = listOf(rule(false, "必填")),
        )
        assertEquals("必填", error)
    }

    @Test
    fun `first failing check wins`() {
        val error = a2uiFieldError(
            text = "abc",
            variant = ShortText,
            validationRegexp = null,
            checks = listOf(rule(true, "A"), rule(false, "B"), rule(false, "C")),
        )
        assertEquals("B", error)
    }

    @Test
    fun `regexp mismatch reports format error`() {
        val error = a2uiFieldError(
            text = "abc",
            variant = ShortText,
            validationRegexp = "^\\d+$",
            checks = emptyList(),
        )
        assertEquals("格式不正确", error)
    }

    @Test
    fun `empty text skips regexp check`() {
        assertNull(
            a2uiFieldError(
                text = "",
                variant = ShortText,
                validationRegexp = "^\\d+$",
                checks = emptyList(),
            ),
        )
    }

    @Test
    fun `valid text passes both checks`() {
        assertNull(
            a2uiFieldError(
                text = "123",
                variant = Number,
                validationRegexp = "^\\d+$",
                checks = listOf(rule(true, "ok")),
            ),
        )
    }
}
