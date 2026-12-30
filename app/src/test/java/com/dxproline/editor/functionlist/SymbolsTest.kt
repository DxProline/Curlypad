package com.dxproline.editor.functionlist

import org.junit.Assert.*
import org.junit.Test

// Letters with accents are here on purpose: they take more than one byte and have their own upper case.
class SymbolsTest {
    private fun expect(lang: SourceLanguage, body: String, vararg names: String) {
        val list = Symbols.scan(body,lang)
        assertEquals(lang.name,names.toList(),list.map { it.name })
        list.forEach { assertTrue(body.startsWith(it.name,it.offset)) }
    }
    @Test fun c() = expect(SourceLanguage.C,"int sum(int a) { if (a) {} }","sum")
    @Test fun cpp() = expect(SourceLanguage.CPP,"struct Foo {\n int sum() const { return 1; }\n};","Foo","sum")
    @Test fun cs() = expect(SourceLanguage.CS,"class Čóunt { public int Get() => 5; }","Čóunt","Get")
    @Test fun java() = expect(SourceLanguage.JAVA,"public class Demo {\n void run()\n { }\n}","Demo","run")
    @Test fun script() = expect(SourceLanguage.JAVASCRIPT,"function foo() {}\r\nconst bar = (x) => x\nclass C { test() {} }","foo","bar","C","test")
    @Test fun python() = expect(SourceLanguage.PYTHON,"class Mačaw:\r\n  async def rúns(self): pass\n# def hidden():","Mačaw","rúns")
    @Test fun php() = expect(SourceLanguage.PHP,"<?php class A { function &render() {} }","A","render")
    @Test fun kotlin() = expect(SourceLanguage.KOTLIN,"/* class Fake */ class Box {\r fun <T> T.test() = 0\n}","Box","test")
    @Test fun sql() = expect(SourceLanguage.SQL,"-- create procedure bad\nCREATE OR REPLACE FUNCTION dbo.Čost()","dbo.Čost")
    @Test fun ini() = expect(SourceLanguage.INI,"; [x]\n[č😀]\na=1","č😀")
    @Test fun bash() = expect(SourceLanguage.BASH,"foo() {\n}\rfunction run { :; }","foo","run")
    @Test fun position() {
        val s = "// 😀\r\n/* fun bad() */\r\n\"fun nope()\"\n  fun ř() = 1"
        assertEquals(Symbol("ř",Kind.FUNCTION,s.indexOf('ř'),3,6), Symbols.scan(s,SourceLanguage.KOTLIN).single())
    }
    @Test fun largeAndEmpty() {
        SourceLanguage.entries.forEach { assertTrue(Symbols.scan("",it).isEmpty()) }
        val text = "val x = \"ř😀\"\r\n".repeat(89999)+"fun close() {}"
        assertEquals(89999,Symbols.scan(text,SourceLanguage.KOTLIN).single().line)
    }
}
