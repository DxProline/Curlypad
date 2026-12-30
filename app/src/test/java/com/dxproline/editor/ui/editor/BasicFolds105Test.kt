package com.dxproline.editor.ui.editor

import org.junit.Assert.assertEquals
import org.junit.Test

class BasicFolds105Test : FoldCases105() {
    @Test fun vbBlocks() {
        checkBlocks("vb", "Public Class C\n Public Sub Test()\n If yes Then\n  Print \"End If\"\n ' End Sub\n End If\n End Sub\nEnd Class", "1-8 2-7 3-6")
        checkBlocks("vb", "REM If ok Then\n' For i = 1 To 2\nIf x Then foo()\nEnd If\nNext", "")
        measure("vb", "Sub Test()\n Dim n = 1\nEnd Sub")
    }

    @Test fun startWithoutEndKeepsTheOuterBlocks() {
        checkBlocks("vb", "Class A\n Public Property Name As String\n Sub B()\n End Sub\nEnd Class", "1-5 3-4")
        checkBlocks("vb", "Class A\n Property Get N()\n End Property\n Property M As Long\n Sub B()\n For x\n End Sub\nEnd Class", "1-8 2-3 5-7")
        checkBlocks("pascal", "procedure A;\nbegin\n repeat\n  x := 1;\nend;", "2-5")
        checkBlocks("cobol", "PROCEDURE DIVISION.\n IF A = 1\n READ F\n DISPLAY B\n END-IF\n DISPLAY C.", "1-6 2-5")
    }

    @Test fun lettersWithALongerSmallFormKeepPositions() {
        val text = "(\n\u0130\u0130\u0130 2)"
        val folds = findFolds(LineIndex(text), "lisp")!!
        assertEquals(1, folds.size)
        assertEquals(text.length, folds.to[0])
    }

    @Test fun autoitBlocks() {
        checkBlocks("autoit", "Func Run()\nIf \$x Then\n#cs\nEndIf\n#ce\nMsgBox(0, \"\", \"EndFunc\")\nEndIf\nEndFunc", "1-8 2-7")
        checkBlocks("autoit", "; Func Test()\n\$x = \"While\"\nWEnd\nEndFunc", "")
        measure("autoit", "Func Run()\n \$x = 1\nEndFunc")
    }
}
