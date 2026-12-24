package com.ahmedgeek.quicklaunch.actions

import java.util.Locale

/**
 * "5 miles in km", "72f", "3 cups to ml". Knows the everyday units of length, weight, temperature,
 * volume, area, speed, time and data. A bare amount ("5 miles") converts to its usual counterpart.
 * Pure Kotlin.
 */
object Units {
    class Answer(val result: String, val question: String)

    private enum class Kind { LENGTH, WEIGHT, TEMPERATURE, VOLUME, AREA, SPEED, TIME, DATA }

    /** [factor] to the base unit of its kind; temperatures are handled apart. [other] is the usual counterpart. */
    private class Measure(val kind: Kind, val factor: Double, val one: String, val many: String, val other: String?, vararg val names: String)

    private val ALL = listOf(
        Measure(Kind.LENGTH, 0.001, "mm", "mm", "in", "mm", "millimeter", "millimeters", "millimetre", "millimetres"),
        Measure(Kind.LENGTH, 0.01, "cm", "cm", "in", "cm", "cms", "centimeter", "centimeters", "centimetre", "centimetres"),
        Measure(Kind.LENGTH, 1.0, "m", "m", "ft", "m", "meter", "meters", "metre", "metres"),
        Measure(Kind.LENGTH, 1000.0, "km", "km", "mi", "km", "kms", "kilometer", "kilometers", "kilometre", "kilometres"),
        Measure(Kind.LENGTH, 0.0254, "inch", "inches", "cm", "in", "inch", "inches", "\""),
        Measure(Kind.LENGTH, 0.3048, "foot", "feet", "m", "ft", "foot", "feet", "'"),
        Measure(Kind.LENGTH, 0.9144, "yard", "yards", "m", "yd", "yds", "yard", "yards"),
        Measure(Kind.LENGTH, 1609.344, "mile", "miles", "km", "mi", "mile", "miles"),
        Measure(Kind.LENGTH, 1852.0, "nautical mile", "nautical miles", "km", "nmi", "nautical mile", "nautical miles"),

        Measure(Kind.WEIGHT, 0.001, "mg", "mg", null, "mg", "milligram", "milligrams"),
        Measure(Kind.WEIGHT, 1.0, "g", "g", "oz", "g", "gram", "grams", "gm", "gms"),
        Measure(Kind.WEIGHT, 1000.0, "kg", "kg", "lb", "kg", "kgs", "kilo", "kilos", "kilogram", "kilograms"),
        Measure(Kind.WEIGHT, 1_000_000.0, "tonne", "tonnes", null, "tonne", "tonnes", "metric ton", "metric tons"),
        Measure(Kind.WEIGHT, 907_184.74, "ton", "tons", "kg", "ton", "tons", "short ton", "short tons"),
        Measure(Kind.WEIGHT, 28.349523125, "oz", "oz", "g", "oz", "ounce", "ounces"),
        Measure(Kind.WEIGHT, 453.59237, "lb", "lb", "kg", "lb", "lbs", "pound", "pounds"),
        Measure(Kind.WEIGHT, 6350.29318, "stone", "stone", "kg", "st", "stone", "stones"),

        Measure(Kind.TEMPERATURE, 0.0, "°F", "°F", "c", "f", "°f", "fahrenheit", "degrees f", "degrees fahrenheit", "deg f"),
        Measure(Kind.TEMPERATURE, 0.0, "°C", "°C", "f", "c", "°c", "celsius", "centigrade", "degrees c", "degrees celsius", "deg c"),
        Measure(Kind.TEMPERATURE, 0.0, "K", "K", null, "kelvin", "kelvins"),

        Measure(Kind.VOLUME, 1.0, "ml", "ml", "fl oz", "ml", "milliliter", "milliliters", "millilitre", "millilitres", "cc"),
        Measure(Kind.VOLUME, 1000.0, "liter", "liters", "gal", "l", "liter", "liters", "litre", "litres"),
        Measure(Kind.VOLUME, 4.92892159375, "tsp", "tsp", "ml", "tsp", "teaspoon", "teaspoons"),
        Measure(Kind.VOLUME, 14.78676478125, "tbsp", "tbsp", "ml", "tbsp", "tablespoon", "tablespoons"),
        Measure(Kind.VOLUME, 29.5735295625, "fl oz", "fl oz", "ml", "fl oz", "floz", "fluid ounce", "fluid ounces"),
        Measure(Kind.VOLUME, 236.5882365, "cup", "cups", "ml", "cup", "cups"),
        Measure(Kind.VOLUME, 473.176473, "pint", "pints", "ml", "pt", "pint", "pints"),
        Measure(Kind.VOLUME, 946.352946, "quart", "quarts", "l", "qt", "quart", "quarts"),
        Measure(Kind.VOLUME, 3785.411784, "gallon", "gallons", "l", "gal", "gallon", "gallons"),

        Measure(Kind.AREA, 0.09290304, "sq ft", "sq ft", "m2", "sq ft", "sqft", "ft2", "square foot", "square feet"),
        Measure(Kind.AREA, 1.0, "m²", "m²", "sq ft", "m2", "m²", "sqm", "sq m", "square meter", "square meters", "square metres"),
        Measure(Kind.AREA, 4046.8564224, "acre", "acres", "hectares", "acre", "acres"),
        Measure(Kind.AREA, 10_000.0, "hectare", "hectares", "acres", "ha", "hectare", "hectares"),
        Measure(Kind.AREA, 1_000_000.0, "km²", "km²", "square miles", "km2", "km²", "sq km", "square kilometer", "square kilometers"),
        Measure(Kind.AREA, 2_589_988.110336, "sq mi", "sq mi", "km2", "sq mi", "square mile", "square miles", "mi2"),

        Measure(Kind.SPEED, 0.44704, "mph", "mph", "km/h", "mph", "miles per hour", "mi/h"),
        Measure(Kind.SPEED, 1 / 3.6, "km/h", "km/h", "mph", "km/h", "kmh", "kph", "kmph", "kilometers per hour"),
        Measure(Kind.SPEED, 1.0, "m/s", "m/s", "mph", "m/s", "mps", "meters per second"),
        Measure(Kind.SPEED, 0.514444444444, "knot", "knots", "mph", "knot", "knots", "kt", "kts"),

        Measure(Kind.TIME, 1.0, "second", "seconds", null, "s", "sec", "secs", "second", "seconds"),
        Measure(Kind.TIME, 60.0, "minute", "minutes", null, "min", "mins", "minute", "minutes"),
        Measure(Kind.TIME, 3600.0, "hour", "hours", null, "h", "hr", "hrs", "hour", "hours"),
        Measure(Kind.TIME, 86_400.0, "day", "days", null, "day", "days"),
        Measure(Kind.TIME, 604_800.0, "week", "weeks", null, "week", "weeks", "wk", "wks"),
        Measure(Kind.TIME, 31_557_600.0, "year", "years", null, "year", "years", "yr", "yrs"),

        Measure(Kind.DATA, 1.0, "byte", "bytes", null, "byte", "bytes"),
        Measure(Kind.DATA, 1e3, "KB", "KB", null, "kb", "kilobyte", "kilobytes"),
        Measure(Kind.DATA, 1e6, "MB", "MB", null, "mb", "megabyte", "megabytes"),
        Measure(Kind.DATA, 1e9, "GB", "GB", null, "gb", "gigabyte", "gigabytes"),
        Measure(Kind.DATA, 1e12, "TB", "TB", null, "tb", "terabyte", "terabytes"),
    )
    private val BY_NAME: Map<String, Measure> = HashMap<String, Measure>().apply { for (u in ALL) for (n in u.names) put(n, u) }

    private val AMOUNT = Regex("""^(-?\d[\d,]*(?:\.\d+)?|-?\.\d+)\s*(.+)$""")
    private val JOIN = Regex("""\s+(?:in|to|into|as|=)\s+|\s*(?:=|->|→)\s*""")

    fun convert(raw: String): Answer? {
        val s = raw.trim().lowercase(Locale.ROOT).removePrefix("convert ").removePrefix("what is ").removePrefix("what's ").removeSuffix("?").trim()
        if (s.length > 60) return null
        // "how many ml in a cup", "how many feet in 2 miles"
        Regex("""^how many (.+?) (?:are |is )?in (?:an? |one )?(.+)$""").matchEntire(s)?.let { m ->
            val to = BY_NAME[m.groupValues[1].trim()] ?: return null
            val rest = m.groupValues[2].trim()
            val a = AMOUNT.matchEntire(rest)
            val from = BY_NAME[(a?.groupValues?.get(2) ?: rest).trim()] ?: return null
            return answer(a?.groupValues?.get(1)?.replace(",", "")?.toDoubleOrNull() ?: 1.0, from, to)
        }
        val m = AMOUNT.matchEntire(s) ?: return null
        val amount = m.groupValues[1].replace(",", "").toDoubleOrNull() ?: return null
        val rest = m.groupValues[2].trim()
        BY_NAME[rest]?.let { from ->
            // "5g" and "3m" are rarely about grams and meters; "5 g" is.
            if (rest.length == 1 && rest !in "fc" && !s[s.length - 2].isWhitespace()) return null
            val to = BY_NAME[from.other ?: return null] ?: return null
            return answer(amount, from, to)
        }
        for (j in JOIN.findAll(" $rest ")) {
            val padded = " $rest "
            val from = BY_NAME[padded.substring(0, j.range.first).trim()] ?: continue
            val to = BY_NAME[padded.substring(j.range.last + 1).trim()] ?: continue
            return answer(amount, from, to)
        }
        return null
    }

    private fun answer(amount: Double, from: Measure, to: Measure): Answer? {
        if (from === to) return null
        if (from.kind != to.kind) {
            // "8 oz in ml", "3 oz to cups": an ounce of a liquid.
            if (from.names[0] == "oz" && to.kind == Kind.VOLUME) return answer(amount, BY_NAME.getValue("fl oz"), to)
            if (to.names[0] == "oz" && from.kind == Kind.VOLUME) return answer(amount, from, BY_NAME.getValue("fl oz"))
            return null
        }
        val v = if (from.kind == Kind.TEMPERATURE) temperature(amount, from.one, to.one) else amount * from.factor / to.factor
        return Answer(show(v, to), show(amount, from))
    }

    private fun temperature(v: Double, from: String, to: String): Double {
        val c = when (from) {
            "°F" -> (v - 32) * 5 / 9
            "K" -> v - 273.15
            else -> v
        }
        return when (to) {
            "°F" -> c * 9 / 5 + 32
            "K" -> c + 273.15
            else -> c
        }
    }

    private fun show(v: Double, u: Measure): String {
        val number = number(v, if (u.kind == Kind.TEMPERATURE) 1 else null)
        val name = if (number == "1" || number == "-1") u.one else u.many
        return if (name.startsWith("°")) number + name else "$number $name"
    }

    /** Four significant digits is plenty for reading; more only when the number itself is long. */
    internal fun number(v: Double, decimals: Int? = null): String {
        val a = Math.abs(v)
        val places = decimals ?: when {
            a == 0.0 || a >= 1000 -> if (a % 1.0 == 0.0) 0 else 1
            a >= 100 -> 1
            a >= 1 -> 2
            a >= 0.1 -> 3
            a >= 0.01 -> 4
            else -> 6
        }
        val s = String.format(Locale.US, "%,.${places}f", v)
        return if (s.contains('.')) s.trimEnd('0').trimEnd('.') else s
    }
}
