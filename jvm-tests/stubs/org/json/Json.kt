// Compile-check stub of the Android org.json API (test-only; real code uses the Android platform).
// Includes a small real JSON parser so Project.fromJson can read the test project on a plain JVM.
package org.json

object JSONObjectNull { override fun toString() = "null" }

class JSONObject internal constructor(private val map: LinkedHashMap<String, Any?>) {
    constructor() : this(LinkedHashMap())
    constructor(raw: String) : this(parseObject(raw))

    companion object {
        @JvmField val NULL: Any = JSONObjectNull

        private fun parseObject(raw: String): LinkedHashMap<String, Any?> {
            val p = Parser(raw)
            val v = p.value()
            @Suppress("UNCHECKED_CAST")
            return (v as? JSONObject)?.map ?: throw IllegalArgumentException("not an object")
        }
    }

    fun keys(): Iterator<String> = map.keys.iterator()
    fun opt(name: String): Any? = if (map.containsKey(name)) map[name] else null
    fun has(name: String) = map.containsKey(name)
    fun isNull(name: String) = map[name] == null || map[name] === NULL
    fun optDouble(name: String, fallback: Double = Double.NaN): Double = (opt(name) as? Number)?.toDouble() ?: fallback
    fun optInt(name: String, fallback: Int = 0): Int = (opt(name) as? Number)?.toInt() ?: fallback
    fun optBoolean(name: String, fallback: Boolean = false): Boolean = (opt(name) as? Boolean) ?: fallback
    fun optString(name: String, fallback: String = ""): String = (opt(name) as? String) ?: fallback
    fun optJSONObject(name: String): JSONObject? = opt(name) as? JSONObject
    fun optJSONArray(name: String): JSONArray? = opt(name) as? JSONArray
    fun put(name: String, value: Any?): JSONObject { map[name] = value; return this }
    fun length() = map.size
    fun toString(indent: Int): String = Writer.write(this, indent, 0)
    override fun toString(): String = Writer.write(this, -1, 0)
    internal fun raw() = map
}

class JSONArray internal constructor(private val list: ArrayList<Any?>) {
    constructor() : this(ArrayList())
    fun length() = list.size
    fun opt(i: Int): Any? = list.getOrNull(i)
    fun optDouble(i: Int, fallback: Double = Double.NaN): Double = (opt(i) as? Number)?.toDouble() ?: fallback
    fun optString(i: Int, fallback: String = ""): String = (opt(i) as? String) ?: fallback
    fun optJSONObject(i: Int): JSONObject? = opt(i) as? JSONObject
    fun optJSONArray(i: Int): JSONArray? = opt(i) as? JSONArray
    fun put(value: Any?): JSONArray { list.add(value); return this }
    internal fun items() = list
    override fun toString(): String = Writer.write(this, -1, 0)
}

private class Parser(private val s: String) {
    private var i = 0
    fun value(): Any? {
        ws()
        return when (s[i]) {
            '{' -> obj()
            '[' -> arr()
            '"' -> str()
            't' -> { i += 4; true }
            'f' -> { i += 5; false }
            'n' -> { i += 4; JSONObject.NULL }
            else -> num()
        }
    }
    private fun ws() { while (i < s.length && s[i].isWhitespace()) i++ }
    private fun obj(): JSONObject {
        val m = LinkedHashMap<String, Any?>()
        i++; ws()
        if (s[i] == '}') { i++; return JSONObject(m) }
        while (true) {
            ws(); val k = str(); ws(); i++ // colon
            m[k] = value(); ws()
            if (s[i] == ',') { i++; continue }
            i++; return JSONObject(m)
        }
    }
    private fun arr(): JSONArray {
        val l = ArrayList<Any?>()
        i++; ws()
        if (s[i] == ']') { i++; return JSONArray(l) }
        while (true) {
            l.add(value()); ws()
            if (s[i] == ',') { i++; continue }
            i++; return JSONArray(l)
        }
    }
    private fun str(): String {
        val sb = StringBuilder(); i++
        while (s[i] != '"') {
            if (s[i] == '\\') {
                i++
                when (s[i]) {
                    'n' -> sb.append('\n'); 't' -> sb.append('\t'); 'r' -> sb.append('\r'); 'b' -> sb.append('\b')
                    'f' -> sb.append('\u000c')
                    'u' -> { sb.append(s.substring(i + 1, i + 5).toInt(16).toChar()); i += 4 }
                    else -> sb.append(s[i])
                }
                i++
            } else sb.append(s[i++])
        }
        i++
        return sb.toString()
    }
    private fun num(): Double {
        val st = i
        while (i < s.length && (s[i].isDigit() || s[i] in "+-.eE")) i++
        return s.substring(st, i).toDouble()
    }
}

private object Writer {
    fun write(v: Any?, indent: Int, depth: Int): String = when (v) {
        null, JSONObject.NULL -> "null"
        is JSONObject -> {
            val parts = v.raw().entries.map { (k, x) -> q(k) + ":" + sp(indent) + write(x, indent, depth + 1) }
            wrap("{", "}", parts, indent, depth)
        }
        is JSONArray -> wrap("[", "]", v.items().map { write(it, indent, depth + 1) }, indent, depth)
        is String -> q(v)
        is Double -> if (v % 1.0 == 0.0 && !v.isInfinite()) v.toLong().toString() else v.toString()
        else -> v.toString()
    }
    private fun sp(indent: Int) = if (indent >= 0) " " else ""
    private fun q(s: String) = "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n") + "\""
    private fun wrap(open: String, close: String, parts: List<String>, indent: Int, depth: Int): String {
        if (parts.isEmpty()) return open + close
        if (indent < 0) return open + parts.joinToString(",") + close
        val pad = " ".repeat(indent * (depth + 1)); val end = " ".repeat(indent * depth)
        return open + "\n" + parts.joinToString(",\n") { pad + it } + "\n" + end + close
    }
}
