package com.gp5editor.ui

import com.gp5editor.protocol.Effect

/**
 * Ilustração estilizada do amp/pedal original que um efeito modela.
 *
 * Requisito do usuário (2026-12-11): a lista de amps/pedais tem que mostrar
 * imagens dos originais, não só uma lista de texto. As imagens são
 * ilustrações genéricas desenhadas em código (Compose Canvas) — NÃO são fotos
 * dos produtos nem logos de marcas, para não copiar material de terceiros.
 * O texto mostra o nome do original (ex.: "VOX AC30"), que é um fato
 * funcional do catálogo.
 */
enum class AmpArtStyle {
    COMBO_TWEED,      // combo com tecido (ex.: Fender Tweed)
    COMBO_BLACKFACE,  // combo preto com grade prateada
    COMBO_VOX,        // combo com grade em losango
    HEAD,             // cabeçote sobre caixa
    STACK,            // cabeçote + caixa 4x12
    BASS_HEAD,        // cabeçote de baixo
    ACOUSTIC,         // pré-amp acústico (caixinha)
    PEDAL,            // pedal de efeito
}

/** Estilo de ilustração por modelo de AMP, a partir do `origin` do catálogo. */
fun ampArtStyle(effect: Effect): AmpArtStyle {
    val o = effect.origin.lowercase()
    return when {
        "tweed" in o || "5e3" in o -> AmpArtStyle.COMBO_TWEED
        "twin reverb" in o || "bassman" in o || "jc120" in o -> AmpArtStyle.COMBO_BLACKFACE
        "vox" in o -> AmpArtStyle.COMBO_VOX
        "svt" in o || "bass 400" in o || "ac100" in o -> AmpArtStyle.BASS_HEAD
        "colourizer" in o || "aer" in o -> AmpArtStyle.ACOUSTIC
        "rectifier" in o || "5150" in o || "vh4" in o || "powerball" in o ||
            "savage" in o || "slo100" in o || "jcm800" in o || "jtm45" in o ||
            "jmp50" in o || "be100" in o || "xtc" in o || "rockerverb" in o ||
            "hot cat" in o || "maz 38" in o || "lone star" in o ||
            "chieftain" in o || "dual-tone" in o -> AmpArtStyle.HEAD
        else -> AmpArtStyle.HEAD
    }
}

/** Cor de destaque da ilustração (só estética, sem relação com a marca). */
fun ampArtColor(effect: Effect): Long {
    val o = effect.origin.lowercase()
    return when {
        "tweed" in o -> 0xFFC89B5A
        "vox" in o -> 0xFF8A6D3B
        "orange" in o || "rockerverb" in o -> 0xFFE67E22
        "diezel" in o || "vh4" in o -> 0xFF2E86C1
        "engl" in o || "savage" in o || "powerball" in o -> 0xFF1A5276
        "mesa" in o || "rectifier" in o || "lone star" in o -> 0xFF7D3C98
        "marshall" in o || "jtm45" in o || "jcm800" in o || "jmp50" in o -> 0xFFC0392B
        "fender" in o -> 0xFF2471A3
        "soldano" in o || "slo100" in o -> 0xFFB7950B
        "peavey" in o || "5150" in o -> 0xFF6C3483
        else -> 0xFF5D6D7E
    }
}
