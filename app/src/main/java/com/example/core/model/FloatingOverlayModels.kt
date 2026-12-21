package com.example.core.model

/**
 * Layout modes for the customizable floating overlay toolbar.
 */
enum class FloatingLayoutMode(val id: String, val label: String) {
    HORIZONTAL("horizontal", "Horizontal"),
    VERTICAL("vertical", "Vertical"),
    COMPACT("compact", "Compact Pill");

    companion object {
        fun fromId(id: String): FloatingLayoutMode =
            entries.firstOrNull { it.id == id } ?: HORIZONTAL
    }
}

/**
 * Visual color themes for the floating overlay toolbar.
 */
enum class FloatingThemeStyle(
    val id: String,
    val label: String,
    val bgArgb: Long,
    val borderArgb: Long,
    val buttonBgArgb: Long,
    val fgArgb: Long,
    val accentArgb: Long,
) {
    STUDIO_DARK(
        id = "studio_dark",
        label = "Dark Studio",
        bgArgb = 0xEE14181E,
        borderArgb = 0xFF2D3644,
        buttonBgArgb = 0xFF232B36,
        fgArgb = 0xFFF2F5F9,
        accentArgb = 0xFF2EE6D6,
    ),
    GLASS_DARK(
        id = "glass_dark",
        label = "Glass",
        bgArgb = 0xB80E1218,
        borderArgb = 0x66FFFFFF,
        buttonBgArgb = 0x44FFFFFF,
        fgArgb = 0xFFFFFFFF,
        accentArgb = 0xFF7CE8FF,
    ),
    TEAL_ACCENT(
        id = "teal_accent",
        label = "Teal Pro",
        bgArgb = 0xEE0F1F22,
        borderArgb = 0xFF2EE6D6,
        buttonBgArgb = 0xFF1A3236,
        fgArgb = 0xFFEAFDFB,
        accentArgb = 0xFF2EE6D6,
    ),
    CRIMSON_PRO(
        id = "crimson_pro",
        label = "Tally Red",
        bgArgb = 0xEE1E1315,
        borderArgb = 0xFFFF3B47,
        buttonBgArgb = 0xFF341F23,
        fgArgb = 0xFFFFF2F3,
        accentArgb = 0xFFFF6B74,
    ),
    LIGHT_PILL(
        id = "light_pill",
        label = "Light",
        bgArgb = 0xF0F4F7FA,
        borderArgb = 0xFFCBD5E1,
        buttonBgArgb = 0xFFE2E8F0,
        fgArgb = 0xFF0F172A,
        accentArgb = 0xFF0D9488,
    );

    companion object {
        fun fromId(id: String): FloatingThemeStyle =
            entries.firstOrNull { it.id == id } ?: STUDIO_DARK
    }
}
