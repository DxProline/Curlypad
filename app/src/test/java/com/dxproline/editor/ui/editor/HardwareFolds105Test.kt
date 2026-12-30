package com.dxproline.editor.ui.editor

import org.junit.Test

class HardwareFolds105Test : FoldCases105() {
    @Test fun verilogBlocks() {
        checkBlocks("verilog", "module test;\nalways @(a) begin\n/* end\nendmodule */\n\$display(\"end\");\nend\nendmodule", "1-7 2-6")
        checkBlocks("verilog", "// module bad\n\"begin\"\nend\nendmodule", "")
        measure("verilog", "module a;\nwire x;\nendmodule")
    }

    @Test fun vhdlBlocks() {
        checkBlocks("vhdl", "architecture rtl of top is\nbegin\np: process(clk)\nbegin\nif rising_edge(clk) then\nq <= '1'; -- end if;\nend if;\nend process;\nend architecture;", "1-9 3-8 5-7")
        checkBlocks("vhdl", "-- process\nreport \"if a then\";\nend if;\nend process;", "")
        measure("vhdl", "entity demo is\nport(x: in bit);\nend demo;")
    }
}
