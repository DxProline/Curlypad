package com.dxproline.editor.ui.editor

import org.junit.Test

class ScientificFolds105Test : FoldCases105() {
    @Test fun matlabBlocks() {
        checkBlocks("matlab", "function y = f(x)\nif x > 0\ny = 'end'; % end\nelse\ny = a(end);\nend\nend", "1-7 2-6")
        checkBlocks("matlab", "% if\nx = \"if\";\nend", "")
        measure("matlab", "if flag\n x = 1;\nend")
    }

    @Test fun fortranBlocks() {
        checkBlocks("fortran", "program X\n do i = 1, 4\n if (a) then\n print *, \"end if\"\n end if\n enddo\nend program X", "1-7 2-6 3-5")
        checkBlocks("fortran", "! do i=1,2\nprint *, 'if (a) then'\nenddo\nendif", "")
        measure("fortran", "do i=1,2\n x=i\nend do")
    }

    @Test fun fortran77Blocks() {
        checkBlocks("fortran77", "      PROGRAM HELLO\nC     END\n      DO 10 I=1,4\n      PRINT *,I\n   10 CONTINUE\n      END", "1-6 3-5")
        checkBlocks("fortran77", "C     PROGRAM BAD\n*     DO I=1,4\n      END", "")
        measure("fortran77", "      PROGRAM P\n      PRINT *,1\n      END")
    }
}
