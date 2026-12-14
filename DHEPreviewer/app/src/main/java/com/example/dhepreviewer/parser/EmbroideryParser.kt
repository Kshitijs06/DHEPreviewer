package com.example.dhepreviewer.parser

import com.example.dhepreviewer.model.DheDesign

/** Content-first format router shared by file-picker and external-intent loading. */
object EmbroideryParser {
    fun parseWithReport(fileName: String, bytes: ByteArray): DheDesign {
        val extension = fileName.substringAfterLast('.', "").lowercase()
        return when {
            hasDhpSignature(bytes) || extension == "dhp" -> DhpParser.parseWithReport(fileName, bytes)
            extension == "dha" -> DhaParser.parseWithReport(fileName, bytes)
            extension == "dhe" -> DheParser.parseWithReport(fileName, bytes)
            looksLikeDha(bytes) -> DhaParser.parseWithReport(fileName, bytes)
            else -> DheParser.parseWithReport(fileName, bytes)
        }
    }

    fun formatDiagnosticHeadHex(fileName: String, bytes: ByteArray): String {
        val extension = fileName.substringAfterLast('.', "").lowercase()
        return if (hasDhpSignature(bytes) || extension == "dhp") {
            DheParser.formatDiagnosticHeadHex(bytes, offset = 0)
        } else {
            DheParser.formatDiagnosticHeadHex(bytes)
        }
    }

    private fun hasDhpSignature(bytes: ByteArray): Boolean =
        bytes.size >= DheFormat.DHP_MAGIC.size &&
            bytes.sliceArray(DheFormat.DHP_MAGIC.indices).contentEquals(DheFormat.DHP_MAGIC)

    /** Observed DHA containers use zero here while all current DHE samples use 0x03. */
    private fun looksLikeDha(bytes: ByteArray): Boolean =
        bytes.size > DheFormat.PREFERRED_STREAM_START + 3 &&
            bytes[DheFormat.DHA_VERSION_HINT_OFFSET] == DheFormat.DHA_VERSION_HINT_VALUE.toByte()
}
