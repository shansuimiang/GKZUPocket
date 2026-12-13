package com.zzupocket.app.express.platform.sf

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SfAdapterTest {

    @Test
    fun `完整身份码可以取出十位静态段`() {
        assertEquals("2853414300", SfAdapter.staticSegmentOf("150610521ACS2853414300"))
        assertEquals("0123456789", SfAdapter.staticSegmentOf("1ACS0123456789"))
    }

    @Test
    fun `异常身份码不会当成永久静态段保存`() {
        assertNull(SfAdapter.staticSegmentOf("2853414300"))
        assertNull(SfAdapter.staticSegmentOf("150610521ACS123"))
        assertNull(SfAdapter.staticSegmentOf("150610521ACS12345678901"))
        assertNull(SfAdapter.staticSegmentOf("150610521ACS12345ABCDE"))
        assertNull(SfAdapter.staticSegmentOf(""))
    }
}
