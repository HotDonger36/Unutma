package com.example.unutma

import com.example.unutma.util.MathEval
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Lines ending in "=" get their answer; decimal commas and points both work. */
class MathEvalTest {
    @Test fun sumsWithDecimalCommasAnswerWithAComma() {
        val line = "Groceries 12,50 + 7,20 + 3 ="
        val r = MathEval.results(line).single()
        assertEquals(" 22,7", r.text)
        assertEquals(line.length, r.insertAt)
    }

    @Test fun precedenceAndBrackets() {
        assertEquals(14.0, MathEval.evaluate("2+3*4")!!, 0.0)
        assertEquals(9.0, MathEval.evaluate("(1+2)×3")!!, 0.0)
        assertEquals(8.0, MathEval.evaluate("2^3")!!, 0.0)
        assertEquals(2.5, MathEval.evaluate("5 ÷ 2")!!, 0.0)
        assertEquals(1.0, MathEval.evaluate("3 − 2")!!, 0.0)
    }

    @Test fun percentAndThousands() {
        assertEquals(0.5, MathEval.evaluate("50%")!!, 0.0)
        assertEquals(1235.0, MathEval.evaluate("1.234,5 + 0,5")!!, 0.0)
        assertEquals(1235.0, MathEval.evaluate("1,234.5 + 0.5")!!, 0.0)
    }

    @Test fun nonsenseGivesNoAnswer() {
        assertNull(MathEval.evaluate("10/0"))
        assertNull(MathEval.evaluate("2+"))
        assertNull(MathEval.evaluate("(1+2"))
        assertTrue(MathEval.results("no maths here =").isEmpty())
        assertTrue(MathEval.results("5 =").isEmpty())
    }

    @Test fun eachLineIsWorkedOutOnItsOwn() {
        val r = MathEval.results("a 1+1 =\nb 2*3 =")
        assertEquals(listOf(" 2", " 6"), r.map { it.text })
    }

    @Test fun answersAreTidy() {
        assertEquals("10", MathEval.format(10.0, false))
        assertEquals("0,3333", MathEval.format(1.0 / 3, true))
        assertEquals("?", MathEval.format(Double.NaN, false))
    }
}
