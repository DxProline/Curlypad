package com.dxproline.editor.ui.editor

import org.junit.Test

class LatexFolds105Test : FoldCases105() {
    @Test fun latexBlocks() {
        checkBlocks("latex", "\\begin{document}\n% \\end{document}\n\\begin{itemize}\n\\item X\n\\end{itemize}\n\\end{document}", "1-6 3-5")
        checkBlocks("latex", "\\section{One}\nintro\n\\subsection{Two}\nbody\n\\section{Three}\nend", "1-4 3-4 5-6")
        checkBlocks("latex", "% \\begin{x}\n\\verb|\\begin{x}|\n\\end{x}", "")
        measure("latex", "\\begin{itemize}\n\\item Text\n\\end{itemize}")
    }
}
