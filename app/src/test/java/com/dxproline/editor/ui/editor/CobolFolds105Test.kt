package com.dxproline.editor.ui.editor

import org.junit.Test

class CobolFolds105Test : FoldCases105() {
    @Test fun cobolBlocks() {
        checkBlocks("cobol", "       PROCEDURE DIVISION.\n       IF X = 1\n       DISPLAY \"END-IF\"\n      *END-IF\n       END-IF.\n       STOP RUN.", "1-6 2-5")
        checkBlocks("cobol", "      *IF X\n       *> PERFORM\n       DISPLAY \"IF\"\n       END-IF.", "")
        measure("cobol", "       IF A = B\n       DISPLAY A\n       END-IF.")
    }
}
