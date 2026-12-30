package com.dxproline.editor.ui.editor

import org.junit.Test

class DiffFolds105Test : FoldCases105() {
    @Test fun diffBlocks() {
        checkBlocks("diff", "diff --git a/a b/a\n--- a/a\n+++ b/a\n@@ -1 +1 @@\n-hello\n+world\n@@ -3 +3 @@\n-aaa\n+bbb", "1-9 4-6 7-9")
        checkBlocks("diff", "+@@ -1 +1 @@\n-diff --git a b\n same", "")
        measure("diff", "@@ -1 +1 @@\n-one\n+two")
    }
}
