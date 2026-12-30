package com.dxproline.editor.ui.editor

import org.junit.Test

class AssemblyFolds105Test : FoldCases105() {
    @Test fun asmBlocks() {
        checkBlocks("asm", "foo PROC\n; endp\n.IF ax\n db \"ENDIF\"\n.ENDIF\nfoo ENDP", "1-6 3-5")
        checkBlocks("asm", "%macro a 0\n nop\n%endmacro", "1-3")
        checkBlocks("asm", "; foo PROC\n db \"IF\"\nENDIF\nfoo ENDP", "")
        measure("asm", "foo PROC\n mov ax,bx\nfoo ENDP")
    }
}
