package com.mine.mio.feature.chat.viewstate

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.mine.mio.feature.chat.message.SavedBodyBlock
import com.mine.mio.feature.chat.message.SavedScroll
import com.mine.mio.feature.chat.message.document.EndpointAffinity
import com.mine.mio.feature.chat.message.document.PartKey
import com.mine.mio.feature.chat.message.document.SourceSpan
import com.mine.mio.feature.chat.message.presentation.ReadAnchor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ReadAnchorPersistenceTest {
    @Test fun structuredSourceAnchorRoundTripsEveryLogicalPartKeyWithoutChangingLegacyBlock() {
        val keys = listOf(PartKey.Body(7), PartKey.Thinking(2), PartKey.Tool("call,\n工具"),
            PartKey.Attachment("file:///a,b", 1), PartKey.Media("a2ui", "id,{}", 3), PartKey.TransientBlank(5))
        val context = ApplicationProvider.getApplicationContext<Context>()
        context.getSharedPreferences("chat_view_state", Context.MODE_PRIVATE).edit().clear().commit()
        val store = ChatViewStateStore(context)
        val block = SavedBodyBlock(4, 9, 17, 393, 1.25f, 2.75f, true)
        for (expanded in listOf(true, false)) keys.forEach { key ->
            val anchor = ReadAnchor("m,\n文", key, "slot:{}", SourceSpan(12, 17), EndpointAffinity.TRAILING, -7, 53, textPosition = true, expanded = expanded)
            val saved = SavedScroll("m", 99, block, "end", "before", anchor)
            store.writeLastScroll("session", saved)
            assertEquals("session" to saved, ChatViewStateStore(context).readLastScroll())
        }
        val legacy = SavedScroll("old", 8, block)
        store.writeLastScroll("session", legacy)
        val read = ChatViewStateStore(context).readLastScroll()!!.second
        assertNull(read.readAnchor)
        assertEquals(block, read.block)
        assertEquals(legacy, read)
    }
}
