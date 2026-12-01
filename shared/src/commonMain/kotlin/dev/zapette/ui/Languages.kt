package dev.zapette.ui

import java.util.Locale

object Languages {
    val tags = listOf("en", "fr", "nl", "de")

    fun label(tag: String): String {
        val locale = Locale.forLanguageTag(tag)
        return locale.getDisplayLanguage(locale).replaceFirstChar { it.titlecase(locale) }
    }
}
