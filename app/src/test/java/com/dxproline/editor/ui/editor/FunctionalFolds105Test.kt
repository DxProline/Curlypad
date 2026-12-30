package com.dxproline.editor.ui.editor

import org.junit.Test

class FunctionalFolds105Test : FoldCases105() {
    @Test fun erlangBlocks() {
        checkBlocks("erlang", "f(X) ->\n case X of\n a -> \"end\";\n _ -> fun(Y) ->\n Y\n end\n end.", "2-7 4-6")
        checkBlocks("erlang", "% begin\n'case'\nfun mod:f/2\nend.", "")
        measure("erlang", "case X of\n a -> ok\nend.")
    }

    @Test fun haskellBlocks() {
        checkBlocks("haskell", "f x = do\n  putStrLn \"where\"\n  let y = x\n  print y\ng x = x", "1-4")
        checkBlocks("haskell", "-- f = do\n  {- where -}\n  \"do\"\nx = 1", "")
        measure("haskell", "f = do\n  putStrLn \"x\"\n  pure ()")
    }
}
