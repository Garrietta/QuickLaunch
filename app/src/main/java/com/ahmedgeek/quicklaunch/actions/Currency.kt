package com.ahmedgeek.quicklaunch.actions

import java.util.Locale

/** "100 usd to eur", "$50 in pounds", "1000 yen". Reads the question; rates come from elsewhere. Pure Kotlin. */
object Currency {
    class Ask(val amount: Double, val from: String, val to: String)

    private val NAMES = mapOf(
        "$" to "USD", "us$" to "USD", "dollar" to "USD", "dollars" to "USD", "buck" to "USD", "bucks" to "USD", "us dollars" to "USD", "us dollar" to "USD",
        "€" to "EUR", "euro" to "EUR", "euros" to "EUR",
        "£" to "GBP", "quid" to "GBP", "sterling" to "GBP", "pound sterling" to "GBP", "pounds sterling" to "GBP", "british pounds" to "GBP", "british pound" to "GBP",
        "¥" to "JPY", "yen" to "JPY", "₩" to "KRW", "won" to "KRW", "₹" to "INR", "rupee" to "INR", "rupees" to "INR",
        "yuan" to "CNY", "rmb" to "CNY", "renminbi" to "CNY", "peso" to "MXN", "pesos" to "MXN", "mexican pesos" to "MXN", "mexican peso" to "MXN",
        "canadian dollars" to "CAD", "canadian dollar" to "CAD", "c$" to "CAD", "ca$" to "CAD", "australian dollars" to "AUD", "australian dollar" to "AUD", "a$" to "AUD",
        "swiss francs" to "CHF", "swiss franc" to "CHF", "franc" to "CHF", "francs" to "CHF", "₺" to "TRY", "lira" to "TRY", "real" to "BRL", "reais" to "BRL", "r$" to "BRL",
        "shekel" to "ILS", "shekels" to "ILS", "₪" to "ILS", "ruble" to "RUB", "rubles" to "RUB", "₽" to "RUB", "zloty" to "PLN", "dirham" to "AED", "dirhams" to "AED",
        "baht" to "THB", "฿" to "THB", "dong" to "VND", "₫" to "VND", "rand" to "ZAR", "krona" to "SEK", "kronor" to "SEK", "krone" to "NOK", "kroner" to "NOK",
        "₱" to "PHP", "₴" to "UAH", "hryvnia" to "UAH", "hk$" to "HKD", "s$" to "SGD", "nz$" to "NZD",
    )

    /** "pounds" is a weight unless the other side of the question is money. */
    private val MONEY_IF_PAIRED = mapOf("pound" to "GBP", "pounds" to "GBP")

    /** Codes that are also everyday words, taken as money only when typed with an amount and a target. */
    private val CODES = setOf(
        "AED", "ARS", "AUD", "BDT", "BGN", "BHD", "BRL", "CAD", "CHF", "CLP", "CNY", "COP", "CRC", "CZK", "DKK", "DOP", "EGP", "EUR", "GBP", "GEL",
        "GHS", "GTQ", "HKD", "HNL", "HUF", "IDR", "ILS", "INR", "ISK", "JMD", "JOD", "JPY", "KES", "KRW", "KWD", "KZT", "LBP", "LKR", "MAD", "MXN",
        "MYR", "NGN", "NOK", "NZD", "OMR", "PEN", "PHP", "PKR", "PLN", "PYG", "QAR", "RON", "RSD", "RUB", "SAR", "SEK", "SGD", "THB", "TND", "TRY",
        "TWD", "UAH", "USD", "UYU", "UZS", "VND", "XOF", "ZAR",
    )

    private val JOIN = Regex("""\s+(?:in|to|into|as)\s+|\s*(?:=|->|→)\s*""")
    private val LEADING = Regex("""^((?:us|c|ca|a|hk|s|nz|r)?[$]|[€£¥₩₹₺₪₽฿₫₱₴])\s*(\d[\d,]*(?:\.\d+)?|\.\d+)\s*(k|m)?$""")
    private val TRAILING = Regex("""^(\d[\d,]*(?:\.\d+)?|\.\d+)\s*(k|m)?\s*(\D+)$""")

    /** [home] is the currency a bare amount in another one converts to. */
    fun parse(raw: String, home: String): Ask? {
        val s = raw.trim().lowercase(Locale.ROOT).removePrefix("convert ").removePrefix("what is ").removePrefix("what's ").removeSuffix("?").trim()
        if (s.length !in 2..50) return null
        val parts = JOIN.split(s, 2).map { it.trim() }
        val paired = parts.size == 2 && parts[1].isNotEmpty()
        val to = if (paired) code(parts[1], true) ?: return null else home
        val left = parts[0]
        LEADING.matchEntire(left)?.let { m ->
            val from = NAMES[m.groupValues[1]] ?: return null
            return ask(m.groupValues[2], m.groupValues[3], from, to)
        }
        TRAILING.matchEntire(left)?.let { m ->
            val from = code(m.groupValues[3].trim(), paired) ?: return null
            return ask(m.groupValues[1], m.groupValues[2], from, to)
        }
        // "usd to eur": one of them.
        if (paired) code(left, true)?.let { return ask("1", "", it, to) }
        return null
    }

    private fun ask(amount: String, scale: String, from: String, to: String): Ask? {
        val v = (amount.replace(",", "").toDoubleOrNull() ?: return null) * (when (scale) { "k" -> 1e3; "m" -> 1e6; else -> 1.0 })
        return if (from == to) null else Ask(v, from, to)
    }

    private fun code(word: String, paired: Boolean): String? {
        NAMES[word]?.let { return it }
        if (paired) MONEY_IF_PAIRED[word]?.let { return it }
        val up = word.uppercase(Locale.ROOT)
        return if (up in CODES) up else null
    }

    fun format(v: Double, code: String): String {
        val whole = code in setOf("JPY", "KRW", "VND", "CLP", "HUF", "IDR", "PYG", "UZS")
        val places = if (whole || Math.abs(v) >= 100_000) 0 else if (Math.abs(v) < 0.1) 4 else 2
        return String.format(Locale.US, "%,.${places}f", v) + " " + code
    }
}
