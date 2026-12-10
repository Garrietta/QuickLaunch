package com.ahmedgeek.quicklaunch.actions

import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode

/**
 * Inline calculator: "12*7", "(3+4)^2", "200 * 15%", "1,250 / 4". Returns null for anything that
 * is not clearly arithmetic, so ordinary queries never turn into a result row. Pure Kotlin.
 */
object Calc {
    fun evaluate(raw: String): String? {
        val s = raw.trim()
        if (s.length < 3 || s.length > 120) return null
        var digits = false
        var ops = false
        for (c in s) {
            when {
                c.isDigit() -> digits = true
                c in "+-*/^×÷xX%" -> ops = true
                c in "()., " -> {}
                else -> return null
            }
        }
        if (!digits || !ops) return null
        // A lone number with a sign ("-5") or a percentage ("50%") is not a calculation.
        val p = P(s.replace(",", "").replace(" ", ""))
        val value = try {
            val v = p.expr()
            if (p.pos != p.s.length) return null
            v
        } catch (e: ArithmeticException) {
            return null
        } catch (e: IllegalStateException) {
            return null
        }
        if (p.operators == 0) return null
        if (value.isNaN() || value.isInfinite()) return null
        return format(value)
    }

    fun format(v: Double): String {
        if (v == 0.0) return "0"
        val bd = BigDecimal(v).round(MathContext(12, RoundingMode.HALF_EVEN)).stripTrailingZeros()
        val plain = if (bd.abs() >= BigDecimal("1e15") || (bd.abs() < BigDecimal("1e-6"))) bd.toString() else bd.toPlainString()
        return plain
    }

    private class P(val s: String) {
        var pos = 0
        var operators = 0

        fun expr(): Double {
            var v = term()
            while (pos < s.length) {
                val c = s[pos]
                if (c == '+' || c == '-') {
                    pos++
                    operators++
                    val r = term()
                    v = if (c == '+') v + r else v - r
                } else {
                    break
                }
            }
            return v
        }

        fun term(): Double {
            var v = power()
            while (pos < s.length) {
                val c = s[pos]
                if (c == '*' || c == '×' || c == 'x' || c == 'X' || c == '/' || c == '÷') {
                    pos++
                    operators++
                    val r = power()
                    v = if (c == '/' || c == '÷') {
                        if (r == 0.0) throw ArithmeticException("division by zero")
                        v / r
                    } else {
                        v * r
                    }
                } else {
                    break
                }
            }
            return v
        }

        fun power(): Double {
            val base = unary()
            if (pos < s.length && s[pos] == '^') {
                pos++
                operators++
                return Math.pow(base, power()) // right associative
            }
            return base
        }

        fun unary(): Double {
            if (pos < s.length && s[pos] == '-') {
                pos++
                return -unary()
            }
            if (pos < s.length && s[pos] == '+') {
                pos++
                return unary()
            }
            return postfix()
        }

        fun postfix(): Double {
            var v = primary()
            while (pos < s.length && s[pos] == '%') {
                pos++
                operators++
                v /= 100.0
            }
            return v
        }

        fun primary(): Double {
            check(pos < s.length) { "unexpected end" }
            if (s[pos] == '(') {
                pos++
                val v = expr()
                check(pos < s.length && s[pos] == ')') { "missing )" }
                pos++
                return v
            }
            val start = pos
            while (pos < s.length && (s[pos].isDigit() || s[pos] == '.')) pos++
            check(pos > start) { "number expected" }
            return s.substring(start, pos).toDoubleOrNull() ?: throw IllegalStateException("bad number")
        }
    }
}
