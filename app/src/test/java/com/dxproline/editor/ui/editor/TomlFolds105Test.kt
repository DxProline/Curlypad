package com.dxproline.editor.ui.editor

import org.junit.Test

class TomlFolds105Test : FoldCases105() {
    @Test fun tomlBlocks() {
        checkBlocks("toml", "[one]\nx = \"\"\"\n[fake]\n\"\"\"\n# [fake]\n[two]\ny = 1", "1-5 6-7")
        checkBlocks("toml", "[[items]]\nvalues = [\n1, 2,\n3]\n[[items]]\nb=true", "1-4 2-4 5-6")
        checkBlocks("toml", "# [bad]\ns = \"[x]\"\nq = 0", "")
        measure("toml", "[a]\nx = 1")
    }
}
