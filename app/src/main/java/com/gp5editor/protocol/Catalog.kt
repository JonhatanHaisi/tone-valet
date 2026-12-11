package com.gp5editor.protocol

/**
 * Catálogo de efeitos do GP-5 (209 efeitos, 825 parâmetros — SPEC §5).
 *
 * Fonte dos dados: `catalog-gp5.csv` / `catalog-gp5-params.csv`, extraídos do
 * `module_data.json` do app oficial. São dados funcionais (nomes, faixas,
 * valores padrão), não código nem assets proprietários.
 *
 * O JSON (`assets/catalog-gp5.json`) é lido com um parser mínimo próprio,
 * sem dependências — o pacote `protocol` é Kotlin puro e roda nos testes JVM.
 */
data class EffectParam(
    val name: String,
    val algId: Int,
    val min: Float,
    val max: Float,
    val default: Float,
    val step: Float,
    val display: String,
    val widget: Int,
) {
    /** Parâmetro liga/desliga (widget 1) ou de escolha (widget 2)? */
    val isToggle: Boolean get() = widget == 1 && min == 0f && max == 1f
    fun clamp(value: Float): Float = value.coerceIn(min, max)
}

data class Effect(
    val module: String,
    val moduleId: Int,
    val fxid: Int,
    val fxidHex: String,
    val title: String,
    val name: String,
    val type: String,
    val origin: String,
    val params: List<EffectParam>,
)

object Catalog {
    val MODULES: List<Pair<Int, String>> = listOf(
        0 to "NR", 1 to "PRE", 2 to "DST", 3 to "AMP", 4 to "CAB",
        5 to "EQ", 6 to "MOD", 7 to "DLY", 8 to "RVB", 9 to "N→S",
    )
    val MODULE_NAMES_PT: Map<String, String> = mapOf(
        "NR" to "Noise Gate", "PRE" to "Pré-efeitos", "DST" to "Distorção",
        "AMP" to "Amplificador", "CAB" to "Caixa", "EQ" to "Equalizador",
        "MOD" to "Modulação", "DLY" to "Delay", "RVB" to "Reverb",
        "N→S" to "SnapTone",
    )

    fun load(json: String): List<Effect> {
        val root = JsonParser(json).parseObject()
        val effects = root["effects"] as? List<*> ?: error("catálogo sem 'effects'")
        return effects.map { raw ->
            val e = raw as Map<*, *>
            val params = (e["params"] as? List<*> ?: emptyList<Any>()).map { pRaw ->
                val p = pRaw as Map<*, *>
                EffectParam(
                    name = p["name"] as String,
                    algId = (p["algId"] as Number).toInt(),
                    min = (p["min"] as Number).toFloat(),
                    max = (p["max"] as Number).toFloat(),
                    default = (p["default"] as Number).toFloat(),
                    step = (p["step"] as Number).toFloat(),
                    display = p["display"] as String,
                    widget = (p["widget"] as Number).toInt(),
                )
            }
            Effect(
                module = e["module"] as String,
                moduleId = (e["moduleId"] as Number).toInt(),
                fxid = (e["fxid"] as Number).toInt(),
                fxidHex = e["fxidHex"] as String,
                title = e["title"] as String,
                name = e["name"] as String,
                type = e["type"] as String,
                origin = e["origin"] as String,
                params = params,
            )
        }
    }

    fun byModule(effects: List<Effect>, moduleId: Int): List<Effect> =
        effects.filter { it.moduleId == moduleId }

    fun byFxid(effects: List<Effect>, fxid: Int): Effect? =
        effects.firstOrNull { it.fxid == fxid }

    /** Parser JSON mínimo (objetos, arrays, strings, números, true/false/null). */
    class JsonParser(private val input: String) {
        private var pos = 0

        fun parseObject(): Map<String, Any?> {
            skipWs()
            val v = parseValue()
            @Suppress("UNCHECKED_CAST")
            return v as Map<String, Any?>
        }

        private fun skipWs() {
            while (pos < input.length && input[pos].isWhitespace()) pos++
        }

        private fun parseValue(): Any? {
            skipWs()
            return when (val c = input[pos]) {
                '{' -> parseObj()
                '[' -> parseArr()
                '"' -> parseString()
                't' -> { expect("true"); true }
                'f' -> { expect("false"); false }
                'n' -> { expect("null"); null }
                else -> parseNumber()
            }
        }

        private fun expect(s: String) {
            require(input.startsWith(s, pos)) { "JSON inválido em $pos" }
            pos += s.length
        }

        private fun parseObj(): Map<String, Any?> {
            pos++ // {
            val map = LinkedHashMap<String, Any?>()
            skipWs()
            if (input[pos] == '}') { pos++; return map }
            while (true) {
                skipWs()
                val key = parseString()
                skipWs()
                require(input[pos] == ':') { "esperado ':' em $pos" }
                pos++
                map[key] = parseValue()
                skipWs()
                when (input[pos]) {
                    ',' -> pos++
                    '}' -> { pos++; return map }
                    else -> error("JSON inválido em $pos")
                }
            }
        }

        private fun parseArr(): List<Any?> {
            pos++ // [
            val list = ArrayList<Any?>()
            skipWs()
            if (input[pos] == ']') { pos++; return list }
            while (true) {
                list += parseValue()
                skipWs()
                when (input[pos]) {
                    ',' -> pos++
                    ']' -> { pos++; return list }
                    else -> error("JSON inválido em $pos")
                }
            }
        }

        private fun parseString(): String {
            require(input[pos] == '"') { "esperado '\"' em $pos" }
            pos++
            val sb = StringBuilder()
            while (pos < input.length) {
                val c = input[pos++]
                when (c) {
                    '"' -> return sb.toString()
                    '\\' -> {
                        when (val e = input[pos++]) {
                            '"' -> sb.append('"')
                            '\\' -> sb.append('\\')
                            '/' -> sb.append('/')
                            'n' -> sb.append('\n')
                            't' -> sb.append('\t')
                            'r' -> sb.append('\r')
                            'b' -> sb.append('\b')
                            'f' -> sb.append('\u000C')
                            'u' -> sb.append(input.substring(pos, pos + 4).toInt(16).toChar()).also { pos += 4 }
                            else -> error("escape inválido \\$e")
                        }
                    }
                    else -> sb.append(c)
                }
            }
            error("string sem fechar")
        }

        private fun parseNumber(): Number {
            val start = pos
            while (pos < input.length && input[pos] in "-+0123456789.eE") pos++
            val s = input.substring(start, pos)
            return if (s.contains('.') || s.contains('e') || s.contains('E')) s.toDouble() else s.toLong()
        }
    }
}
