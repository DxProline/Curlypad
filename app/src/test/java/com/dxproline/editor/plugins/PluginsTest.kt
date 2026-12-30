package com.dxproline.editor.plugins

import org.junit.Assert.assertEquals
import org.junit.Test

class PluginsTest {
    @Test fun everyNameOfAVersionBecomesThreeNumbers() {
        for ((name, wanted) in listOf("2.0" to "2.0.0", "2.0.1" to "2.0.1", "2.1.0-beta" to "2.1.0", "x" to "0.0.0", null to "0.0.0", "99999999999.1" to "0.1.0"))
            assertEquals(wanted, Plugins.threeNumbers(name))
    }
}
