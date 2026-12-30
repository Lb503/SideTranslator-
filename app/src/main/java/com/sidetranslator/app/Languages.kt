package com.sidetranslator.app

import com.google.mlkit.nl.translate.TranslateLanguage

data class SupportedLanguage(
    val displayName: String,
    val mlKitCode: String
)

object Languages {
    val all = listOf(
        SupportedLanguage("العربية", TranslateLanguage.ARABIC),
        SupportedLanguage("الإنجليزية", TranslateLanguage.ENGLISH),
        SupportedLanguage("اليابانية", TranslateLanguage.JAPANESE),
        SupportedLanguage("الكورية", TranslateLanguage.KOREAN),
        SupportedLanguage("الفرنسية", TranslateLanguage.FRENCH),
        SupportedLanguage("الإسبانية", TranslateLanguage.SPANISH),
        SupportedLanguage("الألمانية", TranslateLanguage.GERMAN),
        SupportedLanguage("التركية", TranslateLanguage.TURKISH),
        SupportedLanguage("الروسية", TranslateLanguage.RUSSIAN),
        SupportedLanguage("الإيطالية", TranslateLanguage.ITALIAN)
    )

    const val DEFAULT_SOURCE_INDEX = 2
    const val DEFAULT_TARGET_INDEX = 0
    const val PREFERENCES_NAME = "translation_preferences"
    const val SOURCE_INDEX_KEY = "source_language_index"
    const val TARGET_INDEX_KEY = "target_language_index"
}
