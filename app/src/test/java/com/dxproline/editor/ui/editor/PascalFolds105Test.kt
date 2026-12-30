package com.dxproline.editor.ui.editor

import org.junit.Test

class PascalFolds105Test : FoldCases105() {
    @Test fun pascalBlocks() {
        checkBlocks("pascal", "BEGIN\n (* begin\n end *)\n if ok then begin\n writeln('end');\n end;\nEND.", "1-7 4-6")
        checkBlocks("pascal", "// begin\n{ begin }\n'end'\nend.", "")
        measure("pascal", "begin\n  x := 1;\nend;")
    }

    @Test fun innoBlocks() {
        checkBlocks("inno", "[Setup]\nAppName=X\n;[Code]\n[Code]\nprocedure X;\nbegin\n  MsgBox('end');\nend;", "1-3 4-8 6-8")
        checkBlocks("inno", ";[Setup]\n\"begin\"\nend;", "")
        measure("inno", "[Setup]\nAppName=Hi")
    }
}
