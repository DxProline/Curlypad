package com.dxproline.editor.ui.editor

import org.junit.Assert.*
import org.junit.Test

// Letters with accents are here on purpose: they take more than one byte and have their own upper case.
class WordFoldsTest {
    /** Blocks as "first-last:level", lines from 1. */
    private fun folds(language: String, vararg lines: String, newline: String = "\n"): String {
        val index = LineIndex(lines.joinToString(newline))
        val found = findFolds(index, language)!!
        return (0 until found.size).joinToString(" ") { "${index.lineAt(found.from[it]) + 1}-${index.lineAt(found.to[it]) + 1}:${found.levels[it]}" }
    }
    private fun bash(vararg lines: String) = folds("bash", *lines)
    private fun ruby(vararg lines: String) = folds("ruby", *lines)
    private fun sql(vararg lines: String) = folds("sql", *lines)

    @Test fun shellBlocks() {
        for (newline in listOf("\n", "\r\n", "\r")) assertEquals("1-15:1 2-5:2 6-14:2 7-13:3 9-11:4",
            folds("bash", "f() {", "if [ -n \"$1\" ]; then", "  echo čau", "else echo no", "fi", "for a in 1 2; do", $$"case $a in", "1) while read x", "do", $$"  echo $x",
                "done ;;", "*) echo;;", "esac", "done", "}", newline = newline))
        assertEquals("2-3:1", bash("until false", "do", "done"))
        assertEquals("1-3:1", bash("function f {", "echo", "}"))
        assertEquals("1-3:1", bash("for i do", $$"echo $i", "done"))
        assertEquals("1-3:1", bash("for ((i=0; i<3; i++)) {", $$"echo $i", "}"))
        assertEquals("1-3:1", bash("{ if a; then", "b", "fi }"))
        assertEquals("1-3:1", bash("x=$(if a; then", "b", "fi)"))
    }

    @Test fun shellWordsThatAreNoCommands() {
        assertEquals("", bash("echo if", "echo do {", "echo done fi }"))
        assertEquals("", bash("# if", "echo 'if", "do {'", "x=\"$(", "case", "\"", "if=1", "diff ./if"))
        assertEquals("", bash("find . -exec do {} \\; if", "fi"))
        assertEquals("1-4:1", bash("while a; do", "echo x \\", "done", "done"))
        assertEquals("1-4:1", bash($$"case $a in", "if|fi) echo;;", "done) echo;;", "esac"))
        assertEquals("1-3:1", bash($$"case $a in", "(do) echo;;", "esac"))
        assertEquals("1-3:1", bash("a && {", $$"echo ${x:-${y}} {1,2}", "}"))
        // A missing end takes nothing from the outer blocks.
        assertEquals("1-5:1", bash("f() {", "if a; then", "while b; do", "echo", "}"))
        assertEquals("", bash("fi", "done", "}", "esac"))
    }

    @Test fun shellHereDocuments() {
        assertEquals("1-5:1 2-4:2", bash("if a; then", "cat <<-'EOF' >x", "if fi { <<A", "\tEOF", "fi"))
        assertEquals("1-3:1", bash("cat <<A", "x", "A"))
        assertEquals("1-2:1 3-4:1", bash("cat <<A", "A", "cat <<B", "B"))
        assertEquals("", bash("cat <<<if", "x", "((a<<b))", "cat <<A", "x"))
        assertEquals("1-4:1", bash("while cat <<A; do", "x", "A", "done"))
    }

    @Test fun rubyBlocks() {
        assertEquals("1-13:1 2-12:2 3-11:3 4-6:4 7-9:4", ruby("module Č", "class A < B", "def f?(x) # end", "x.each do |y|", "puts y if y", "end", "x.map {", "|z| z", "}",
            "return 1 unless x", "end", "end", "end"))
        assertEquals("1-5:1 2-4:2", ruby("x = if a then", "case b", "when 1 then 2", "end", "end"))
        assertEquals("1-3:1", ruby("while a do", "b", "end"))
        assertEquals("1-4:1", ruby("until a &&", "b do", "c", "end"))
        assertEquals("1-3:1", ruby("for a in b do", "c", "end"))
        assertEquals("1-3:1", ruby("begin", "a", "end while b"))
        assertEquals("1-6:1 2-5:2", ruby("a = [", "{", "if: 1,", "end: 2", "}", "]"))
    }

    @Test fun rubyWordsThatAreNoBlocks() {
        assertEquals("", ruby("a.class", "b :if", "c&.end", $$"@if = $do", "x.begin", "Foo::module", "do_it", "end?"))
        assertEquals("1-4:1", ruby("def a", "raise 'x' \\", " if b", "end"))
        assertEquals("1-3:1", ruby("def class", "\"if\"", "end"))
        assertEquals("1-3:1", ruby("def self.end(x = ')')", "%w[if end] ", "end"))
        assertEquals("1-3:1", ruby("def a=(v)", "@a = v", "end"))
        assertEquals("1-3:1", ruby("def ==(o)", "true", "end"))
        assertEquals("4-6:1", ruby("def a = 1", "def b(x, y = (1)) = x + y", "def c() = begin; 1; end", "def d", "a % (b) if c", "end"))
        assertEquals("1-5:1 2-4:2", ruby("def a", "x = %w[", "if do {", "]", "end"))
        assertEquals("1-3:1", ruby("def a", "b", "end", "__END__", "if", "do"))
        assertEquals("4-5:1", ruby("=begin", "if", "=end", "def a", "end"))
    }

    @Test fun rubyHereDocuments() {
        assertEquals("1-5:1 2-4:2", ruby("def a", "raise <<~MSG unless b", "if end {", "  MSG", "end"))
        assertEquals("", ruby("a << b if c", "x = \"", "<<~A\""))
    }

    @Test fun sqlBlocks() {
        assertEquals("3-10:1 4-9:2 5-8:3", sql("CREATE PROCEDURE p() IS", "a INT;", "BEGIN", "FOR i IN 1..3 LOOP", "IF i > 1 AND", "i < 3 THEN", "DBMS.put('END; ž');", "END IF;", "END LOOP;", "END p;"))
        assertEquals("1-5:1 2-4:2", sql("SELECT (", "CASE WHEN a THEN 1", "ELSE 2", "END AS b", ") FROM c"))
        assertEquals("1-3:1", sql("CREATE TABLE IF NOT EXISTS t (", "a INT, [end] INT", ");"))
        assertEquals("1-5:1 2-4:2", sql("begin", "while a do", "set a = 1;", "end while;", "end"))
        assertEquals("1-5:1 2-4:2", sql("begin", "repeat", "set a = repeat('x', 3);", "until a end repeat;", "end"))
        assertEquals("1-3:1", sql("$$ begin", "null;", "end $$"))
        assertEquals("1-6:1 2-5:2", sql("begin", "if a then", "x;", "elsif b then", "end if;", "end;"))
    }

    @Test fun sqlWordsThatAreNoBlocks() {
        assertEquals("", sql("BEGIN;", "SELECT 1;", "COMMIT;", "BEGIN TRANSACTION;", "END TRANSACTION;"))
        assertEquals("", sql("-- BEGIN", "/* CASE", "END */", "SELECT 'BEGIN", "END', a.begin, @case", "END"))
        // Transact-SQL has no THEN and no END IF.
        assertEquals("1-8:1 3-4:2 5-7:2", folds("mssql", "CREATE PROC p AS BEGIN", "IF @a = 1", "BEGIN", "SET @a = 2", "END ELSE BEGIN", "SET @a = 3", "END", "END", "GO")
            )
        assertEquals("1-3:1 4-6:1", folds("mssql", "BEGIN TRY", "BEGIN TRAN", "END TRY", "BEGIN CATCH", "ROLLBACK", "END CATCH"))
        assertEquals("3-4:1", folds("mssql", "BEGIN", "GO", "BEGIN", "END"))
    }

    @Test fun manyBlocks() {
        for ((id, open, close) in listOf(Triple("bash", "if a; then", "fi"), Triple("ruby", "begin", "end"), Triple("sql", "begin", "end;"))) {
            val index = LineIndex("$open\n".repeat(45000) + "$close\n".repeat(45000))
            val started = System.nanoTime()
            val found = findFolds(index, id)!!
            assertEquals(45000, found.size)
            assertEquals(45000, found.levels.last())
            findFolds(LineIndex("$open {\n".repeat(45000) + "done ) $close\n".repeat(45000)), id)
            assertTrue((System.nanoTime() - started) / 1_000_000 < 5_000)
        }
    }
}
