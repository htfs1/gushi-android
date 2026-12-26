package com.gushiin.app.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 2.2.5：帖子页被盖住时记下、返回时放回的规则 */
class TopicKeepTest {
    private val a = Screen.Topic(447)
    private val b = Screen.Topic(1439)

    @Test fun coveredOnlyWhenStillInPlaceWithSomethingOnTop() {
        assertTrue(KeepStore.covered(listOf(a, Screen.Stock("600519")), 1, a))
        assertTrue(KeepStore.covered(listOf(a, Screen.Web("https://www.gushi.in/x", "网页"), Screen.User(1, null)), 1, a))
        assertFalse("返回掉了：不记", KeepStore.covered(emptyList(), 1, a))
        assertFalse("自己就是最上面：不是被盖住", KeepStore.covered(listOf(a), 1, a))
        assertFalse("被 replaceTop 换掉了", KeepStore.covered(listOf(b, Screen.Search), 1, a))
        assertFalse(KeepStore.covered(listOf(a, Screen.Search), 0, a))
    }

    @Test fun takeReturnsOnceAndOnlyForSameDepthAndScreen() {
        val st = KeepStore<String>()
        st.put(1, a, "snap", 7, 1000)
        assertNull("别的层不算", st.take(2, a, 7, 1000))
        assertNull("别的帖子不算", st.take(1, b, 7, 1000))
        assertEquals("snap", st.take(1, a, 7, 2000))
        assertNull("取一次就没了", st.take(1, a, 7, 2000))
    }

    @Test fun staleOrOtherAccountReloads() {
        val st = KeepStore<String>()
        st.put(1, a, "snap", 7, 0)
        assertNull("停太久：重新加载", st.take(1, a, 7, KeepStore.MAX_AGE_MS + 1))
        st.put(1, a, "snap", 7, 0)
        assertNull("登录或换了账号：重新加载", st.take(1, a, null, 10))
        st.put(1, a, "snap", 7, 0)
        assertEquals("snap", st.take(1, a, 7, KeepStore.MAX_AGE_MS))
    }

    @Test fun pruneDropsPagesNoLongerInStack() {
        val st = KeepStore<String>()
        st.put(1, a, "a", null, 0); st.put(2, b, "b", null, 0)
        st.prune(listOf(a, b, Screen.Search))
        assertEquals(2, st.size())
        st.prune(listOf(a, Screen.Search))
        assertEquals(1, st.size())
        assertEquals("a", st.take(1, a, null, 0))
        st.put(1, a, "a", null, 0)
        st.prune(emptyList())
        assertEquals("切底栏清空栈：全丢", 0, st.size())
    }

    @Test fun editInvalidatesThatTopicOnly() {
        TopicKeep.store.clear()
        fun snap(id: Long) = TopicSnap(id, null, emptyList(), 1, false, null, null, true, 0, 0, emptyMap(), emptyMap(), emptyMap(), 0,
            androidx.compose.ui.text.input.TextFieldValue(""), null, false, false)
        TopicKeep.store.put(1, a, snap(447), null, 0); TopicKeep.store.put(2, b, snap(1439), null, 0)
        TopicKeep.invalidate(447)
        assertNull(TopicKeep.store.take(1, a, null, 0))
        assertEquals(1439L, TopicKeep.store.take(2, b, null, 0)?.topicId)
    }
}
