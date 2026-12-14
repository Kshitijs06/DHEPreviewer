package com.example.dhepreviewer.parser

import com.example.dhepreviewer.model.DheDesign

/** DHA-specific entry point for the DHE-like rolling-bias stream family. */
object DhaParser {
    fun parse(fileName: String, bytes: ByteArray): DheDesign = parseWithReport(fileName, bytes)

    fun parseWithReport(fileName: String, bytes: ByteArray): DheDesign =
        DheParser.parseWithReportVariant(fileName, bytes, BiasStreamVariant.DHA)
}
