package kg.forester.sg.data

/**
 * One «Импорт» for what CarPulse sends (d2-theme2): a screen's preset (CPP1), a theme (CPT1), as a code or as a file
 * (.cpreset, .cptheme: the message with the code, a picture after it as CPPBG1). What it is goes by what is in it, not by
 * the file's name: a messenger renames files, and a code pasted with the words around it is still a code.
 */
object SharedImport {
    enum class Kind { PRESET, THEME, NONE }

    /** What [text] (pasted, or a whole file) holds: by its message, the picture after it left aside; with both, the first. */
    fun kind(text: String?): Kind {
        if (text.isNullOrBlank()) return Kind.NONE
        val message = PresetFile.read(text).text
        val theme = message.indexOf(ThemeCode.PREFIX)
        val preset = message.indexOf(PresetCodec.PREFIX)
        return when {
            theme < 0 && preset < 0 -> Kind.NONE
            preset < 0 -> Kind.THEME
            theme < 0 -> Kind.PRESET
            theme < preset -> Kind.THEME
            else -> Kind.PRESET
        }
    }
}
