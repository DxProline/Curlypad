package com.dxproline.editor.ui.editor

import org.junit.Test

class DelimitedFolds105Test : FoldCases105() {
    @Test fun lispBlocks() {
        checkBlocks("lisp", "(defun x (a)\n ; )\n (list \"(\"\n   #| ) |# a)\n)", "1-5 3-4")
        checkBlocks("lisp", "; (\n\"(\"\n#\\(\n)", "")
        measure("lisp", "(defun y ()\n (print \"Hi\")\n)")
    }

    @Test fun postscriptBlocks() {
        checkBlocks("postscript", "/proc {\n  (text (}) more) show\n  % }\n  [1\n   2]\n} def", "1-6 4-5")
        checkBlocks("postscript", "% {\n({) show\n}", "")
        measure("postscript", "/x {\n 1 2 add\n} def")
    }
}
