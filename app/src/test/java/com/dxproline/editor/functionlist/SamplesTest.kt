package com.dxproline.editor.functionlist

import com.dxproline.editor.syntax.Languages
import java.io.File
import org.junit.Assert.*
import org.junit.Test

// Letters with accents are here on purpose: they take more than one byte and have their own upper case.
/** The functions of the samples in the folder samples. */
class SamplesTest {
    @Test fun functionsOfTheSamples() {
        val expected = mapOf(
            "sample.cpp" to "increase report main", "Sample.java" to "addUp report main", "sample.py" to "increase report", "sample.js" to "increase report",
            "sample.php" to "increase report", "sample.sh" to "increase report", "sample.lua" to "increase report", "sample.rb" to "increase report",
            "sample.ini" to "Général Editor Editor.Advancéd")
        val wrong = expected.mapNotNull { (file, names) ->
            val found = Outline.of(File("src/test/resources/samples/$file").readText(), Languages.detect(file).id)?.entries?.map { it.name }.orEmpty()
            val missing = names.split(" ").filterNot { name -> found.any { name in it } }
            if (missing.isEmpty()) null else "$file: $missing not in $found"
        }
        assertEquals(emptyList<String>(), wrong)
    }
}
