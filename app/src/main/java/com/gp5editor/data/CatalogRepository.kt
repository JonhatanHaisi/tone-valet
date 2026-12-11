package com.gp5editor.data

import android.content.Context
import com.gp5editor.protocol.Catalog
import com.gp5editor.protocol.Effect
import java.io.File

/** Carrega o catálogo de efeitos (209 efeitos / 825 parâmetros) dos assets. */
class CatalogRepository(private val context: Context) {
    fun load(): List<Effect> {
        val json = context.assets.open("catalog-gp5.json").bufferedReader().use { it.readText() }
        return Catalog.load(json)
    }

    fun loadStringsPtBr(): Map<String, String> {
        val json = context.assets.open("strings-ptbr.json").bufferedReader().use { it.readText() }
        @Suppress("UNCHECKED_CAST")
        return Catalog.JsonParser(json).parseObject() as Map<String, String>
    }
}
