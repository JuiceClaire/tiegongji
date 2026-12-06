package com.tiegongji.capture.importbill

import org.junit.Assert.assertEquals
import org.junit.Test

class CsvTest {

    @Test
    fun parsesQuotedFields() {
        val fields = Csv.parseLine("a,\"b,c\",\"d\"\"e\",f")
        assertEquals(listOf("a", "b,c", "d\"e", "f"), fields)
    }

    @Test
    fun joinsAndEscapes() {
        val line = Csv.join(listOf("a", "b,c", "d\"e"))
        assertEquals("a,\"b,c\",\"d\"\"e\"", line)
        assertEquals(listOf("a", "b,c", "d\"e"), Csv.parseLine(line))
    }

    @Test
    fun handlesEmptyFields() {
        assertEquals(listOf("", "x", ""), Csv.parseLine(",x,"))
    }
}
