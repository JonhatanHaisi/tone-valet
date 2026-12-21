package com.gp5editor.ui

/**
 * Arte da pedaleira (webp com fundo alpha) embutida em base64, isolada
 * neste arquivo: o conector GitHub só sobe texto UTF-8 e o usuário não
 * conseguiu enviar o binário pela interface web (2026-12-21).
 * Dividido em funções pequenas porque uma concatenação gigante estoura
 * o limite de tamanho de método do compilador (CI #22/#23).
 * Para trocar a arte: gerar novo webp, recodificar e regenerar este arquivo.
 */
internal object PedalArtData {
    fun base64(): String = buildString {
        append(part1())
        append(part2())
        append(part3())
        append(part4())
        append(part5())
        append(part6())
        append(part7())
        append(part8())
        append(part9())
        append(part10())
        append(part11())
        append(part12())
    }

    private fun part1(): String =
        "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"

    private fun part2(): String =
        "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"

    private fun part3(): String =
        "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"

    private fun part4(): String =
        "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"

    private fun part5(): String =
        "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"

    private fun part6(): String =
        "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"

    private fun part7(): String =
        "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"

    private fun part8(): String =
        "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"

    private fun part9(): String =
        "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"

    private fun part10(): String =
        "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"

    private fun part11(): String =
        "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"

    private fun part12(): String =
        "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" +
        "p3y98FYQAAAAAAAAAAAAAA=="
}
