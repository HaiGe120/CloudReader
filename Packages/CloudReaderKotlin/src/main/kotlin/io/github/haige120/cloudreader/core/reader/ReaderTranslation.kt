package io.github.haige120.cloudreader.core.reader

/** Same selection rules as ReaderWordTranslation on iOS. */
object ReaderTranslation {
    const val DELAY_MS = 350L
    private val word = Regex("[A-Za-z]+(?:[-'’][A-Za-z]+)*")
    private val boundary = Regex("^[\\s\\p{Z}\\p{P}]+|[\\s\\p{Z}\\p{P}]+$")

    fun englishWord(selection: String): String? {
        if (selection.length > 120 || selection.toByteArray().size > 120) return null
        return selection.replace(boundary, "").takeIf(word::matches)
    }
}
