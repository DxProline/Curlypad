package com.dxproline.editor.utils

import org.junit.Assert.assertEquals
import org.junit.Test

class PositionTest {
    @Test fun emptyFile() = assertEquals(1 to 1, position("", 0))
    @Test fun newLine() = assertEquals(2 to 1, position("abc\n", 4))
    @Test fun middle() = assertEquals(2 to 3, position("x\nabc", 4))
}
