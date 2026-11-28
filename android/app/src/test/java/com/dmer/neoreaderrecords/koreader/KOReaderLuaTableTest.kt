package com.dmer.neoreaderrecords.koreader

import org.junit.Assert.*
import org.junit.Test

class KOReaderLuaTableTest {
    @Test fun readsNestedLiteralTablesAndKeepsTopLevelFieldsSeparate() {
        val data = KOReaderLuaTable("""-- metadata
            return { ["percent_finished"] = 1, summary = { status = "reading" },
            annotations = { { text = 'summary = {status = "complete"}' } }, flag=true, absent=nil, small=2.5e-3 }
        """.trimIndent()).read()
        assertEquals(1.0, data["percent_finished"])
        assertEquals("reading", (data["summary"] as Map<*, *>)["status"])
        assertEquals(0.0025, data["small"])
        assertEquals(true, data["flag"])
        assertNull(data["absent"])
    }

    @Test fun handlesQuotedEscapesChineseByteEscapesAndLongStringsAndComments() {
        val data = KOReaderLuaTable("""--[=[ comment { } ]=]
            return { path="a\\b\"c", title="\228\184\173\230\150\135", text=[=[
            summary = {status="complete"}
            ]=], newline="a\
b" }
        """).read()
        assertEquals("a\\b\"c", data["path"])
        assertEquals("中文", data["title"])
        assertEquals("a\nb", data["newline"])
        assertTrue((data["text"] as String).contains("status=\"complete\""))
    }

    @Test fun rejectsExecutableExpressionsTrailingCodeDuplicateKeysAndMalformedData() {
        for (text in listOf("return os.execute('anything')", "return {x=function() end}", "return {}; print('x')",
            "return {x=1+1}", "return {x='a'..'b'}", "return {x=1,x=2}", "return {x='unfinished}", "return {x=0/0}")) {
            try { KOReaderLuaTable(text).read(); fail(text) } catch (_: IllegalArgumentException) { } catch (_: IllegalStateException) { }
        }
    }

    @Test fun rejectsDeepNesting() {
        try { KOReaderLuaTable("return " + "{".repeat(70) + "}".repeat(70)).read(); fail() }
        catch (_: IllegalArgumentException) { }
    }
}
