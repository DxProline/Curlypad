package com.dxproline.editor

import android.content.res.AssetManager
import androidx.test.platform.app.InstrumentationRegistry
import java.util.regex.Pattern
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Android refuses some regular expressions that a computer accepts, for example a } without a backslash. The sources of the app are the assets of this test. */
class PatternsTest {
    private fun files(assets: AssetManager, folder: String): List<String> = assets.list(folder).orEmpty().flatMap {
        val path = "$folder/$it"
        if (it.endsWith(".kt")) listOf(path) else files(assets, path)
    }

    private val written = Pattern.compile("(?:Regex|Pattern\\.compile)\\(\\s*(?:\"\"\"(.*?)\"\"\"(?!\")|\"((?:[^\"\\\\\\n]|\\\\.)*)\")", Pattern.DOTALL)
    private val template = Pattern.compile("(?<!\\\\)\\$[A-Za-z_\\{]")

    /** An ordinary string of Kotlin as the app sees it. */
    private fun plain(text: String) = StringBuilder().apply {
        var i = 0
        while (i < text.length) {
            if (text[i] != '\\') { append(text[i++]); continue }
            when (val c = text[i + 1]) {
                'n' -> append('\n'); 'r' -> append('\r'); 't' -> append('\t'); 'b' -> append('\b')
                'u' -> { append(text.substring(i + 2, i + 6).toInt(16).toChar()); i += 4 }
                else -> append(c)
            }
            i += 2
        }
    }.toString()

    @Test fun androidTakesEveryPatternInTheSources() {
        val assets = InstrumentationRegistry.getInstrumentation().context.assets
        val wrong = ArrayList<String>()
        var count = 0
        for (file in files(assets, "com")) {
            val source = assets.open(file).use { it.readBytes().decodeToString() }
            val found = written.matcher(source)
            while (found.find()) {
                val raw = found.group(1)
                val text = raw ?: found.group(2)!!
                // The ones with a template are built by the test below.
                if (template.matcher(text).find()) continue
                count++
                runCatching { Pattern.compile(raw ?: plain(text)) }.onFailure { wrong += "$file: ${it.message}" }
            }
        }
        assertEquals(emptyList<String>(), wrong)
        assertTrue("only $count patterns", count > 20)
    }

    /** Creates everything that the files and objects of the app hold from the start, also the patterns made of parts. */
    @Suppress("DEPRECATION")
    @Test fun everyClassStarts() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val wrong = ArrayList<String>()
        var count = 0
        for (name in dalvik.system.DexFile(app.packageCodePath).entries()) {
            if (!name.startsWith("com.dxproline.editor.")) continue
            count++
            try { Class.forName(name, true, app.classLoader) } catch (e: Throwable) {
                // The compiler leaves these behind for inline functions, nobody starts them.
                if ("reified type parameter" !in "${e.cause}") wrong += "$name: ${e.cause ?: e}"
            }
        }
        assertEquals(emptyList<String>(), wrong)
        assertTrue("only $count classes", count > 200)
    }
}
