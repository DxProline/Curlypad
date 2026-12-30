package com.dxproline.editor.ui.editor

import org.junit.Assert.*
import org.junit.Test
import com.dxproline.editor.data.model.Document
import com.dxproline.editor.data.model.ScrollPlace
import com.dxproline.editor.data.storage.SessionFile

class SessionScrollTest {
    @Test fun sessionScrollIncludesFirstLine() {
        val tab = Document("x", "normal", "a".repeat(300) + "\nsecond")
        val index = LineIndex(tab.value.text)
        val session = SessionFile.Content(listOf(SessionFile.Tab("x", firstLine = 0, xOffset = 123)), 0)
        val saved = SessionFile.read(SessionFile.write(session))!!.tabs.single()
        tab.restoreSessionScroll(index, saved)
        assertEquals(ScrollPlace(0f, 123), tab.place)
        tab.restoreSessionScroll(index, SessionFile.Tab("x", firstLine = 1, xOffset = 7))
        assertEquals(2, tab.sessionScroll)
        assertEquals(301, tab.top)
        assertEquals(ScrollPlace(1f, 7), tab.place)
    }
}
