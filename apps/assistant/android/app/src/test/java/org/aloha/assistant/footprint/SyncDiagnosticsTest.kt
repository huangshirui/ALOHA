package org.aloha.assistant.footprint

import org.junit.Assert.*
import org.junit.Test

class SyncDiagnosticsTest {
    @Test fun exceptionMessagesNeverExported() {
        val error=IllegalStateException("synthetic-secret",IllegalArgumentException("synthetic-private-url"))
        val row=SyncDiagnostics.errorFields(error)
        assertEquals("java.lang.IllegalStateException",row.getString("type"))
        assertEquals("java.lang.IllegalArgumentException",row.getString("causeType"))
        assertTrue(row.getJSONArray("frames").length()<=12)
        assertFalse(row.toString().contains("synthetic-secret"))
        assertFalse(row.toString().contains("synthetic-private-url"))
    }
}
