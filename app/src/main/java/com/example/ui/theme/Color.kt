package com.example.ui.theme

import androidx.compose.ui.graphics.Color

// Warm Editorial Paper — Light Palette
val PaperBackground = Color(0xFFFAF7F2)
val PaperSurface = Color(0xFFFFFDF9)
val PaperSurfaceVariant = Color(0xFFF2ECE2)
val PaperSurfaceContainer = Color(0xFFF6F1E8)
val PaperOutline = Color(0xFFE3DACB)
val PaperOutlineSubtle = Color(0xFFECE4D8)

val EditorialInk = Color(0xFF1F1D1A)
val EditorialInkSecondary = Color(0xFF5E584E)
val EditorialInkMuted = Color(0xFF6F675B)

val TerracottaPrimary = Color(0xFFA9472F)
val TerracottaContainer = Color(0xFFFBE4DD)
val OnTerracottaContainer = Color(0xFF47180D)

val ForestSageSecondary = Color(0xFF3E6B5C)
val ForestSageContainer = Color(0xFFDCEEE7)
val OnForestSageContainer = Color(0xFF11352A)

val WarmOchreTertiary = Color(0xFFB5852A)
val WarmOchreContainer = Color(0xFFF8ECD1)
val OnWarmOchreContainer = Color(0xFF3F2B04)

val EditorialError = Color(0xFFB3261E)
val EditorialErrorContainer = Color(0xFFF9DEDC)
val OnEditorialErrorContainer = Color(0xFF410E0B)

// Surface container ladder (Material 3 roles). Without these, sheets, menus and dialogs fell back to
// Material's stock lilac greys, which clashed with the warm paper. Each step is a slightly deeper paper.
val PaperContainerLowest = Color(0xFFFFFDF9)
val PaperContainerLow = Color(0xFFFBF8F3)
val PaperContainerHigh = Color(0xFFF2ECE2)
val PaperContainerHighest = Color(0xFFEDE6DA)
val PaperDim = Color(0xFFE6DFD3)
val PaperInverse = Color(0xFF33302B)

// Warm Editorial Paper — Dark Palette
val DarkPaperBackground = Color(0xFF171614)
val DarkPaperSurface = Color(0xFF22201D)
val DarkPaperSurfaceVariant = Color(0xFF2C2925)
val DarkPaperOutline = Color(0xFF3E3A33)
val DarkInk = Color(0xFFF2ECE2)
val DarkInkSecondary = Color(0xFFB9B0A2)
val DarkTerracotta = Color(0xFFE5856B)
val DarkTerracottaContainer = Color(0xFF5B2518)
val DarkSage = Color(0xFF7DB8A2)
val DarkSageContainer = Color(0xFF1F4236)
val DarkOchre = Color(0xFFE0B45C)
val DarkOchreContainer = Color(0xFF4F390A)
val DarkError = Color(0xFFF2B8B5)
val DarkOnError = Color(0xFF601410)
val DarkErrorContainer = Color(0xFF8C1D18)
val DarkOnErrorContainer = Color(0xFFF9DEDC)
val DarkContainerLowest = Color(0xFF121110)
val DarkContainerLow = Color(0xFF1C1A18)
val DarkContainer = Color(0xFF201E1B)
val DarkContainerHigh = Color(0xFF2A2724)
val DarkContainerHighest = Color(0xFF35322D)
val DarkBright = Color(0xFF3B3833)

/**
 * Curated calm pastel note tints harmonized for both Light & Dark editorial themes,
 * with direct mapping from Google Keep Takeout color keys.
 */
enum class NoteColorTint(
    val key: String,
    val displayName: String,
    val lightBg: Color,
    val lightBorder: Color,
    val darkBg: Color,
    val darkBorder: Color,
) {
    DEFAULT("DEFAULT", "Paper", Color(0xFFFFFDF9), Color(0xFFE3DACB), Color(0xFF22201D), Color(0xFF3E3A33)),
    CORAL("CORAL", "Blush Clay", Color(0xFFFCEAE6), Color(0xFFECC6BD), Color(0xFF3D2520), Color(0xFF5E3B33)),
    ORANGE("ORANGE", "Soft Apricot", Color(0xFFFDF0E1), Color(0xFFECD2B4), Color(0xFF3B2B1B), Color(0xFF5C432B)),
    YELLOW("YELLOW", "Buttercream", Color(0xFFFBF6DE), Color(0xFFE8DCA8), Color(0xFF38321B), Color(0xFF574E2A)),
    GREEN("GREEN", "Sage Mist", Color(0xFFEBF4EE), Color(0xFFC7DFCF), Color(0xFF1E3328), Color(0xFF315241)),
    TEAL("TEAL", "Dewdrop", Color(0xFFE8F4F4), Color(0xFFC2DDDD), Color(0xFF1B3233), Color(0xFF2E5152)),
    BLUE("BLUE", "Periwinkle", Color(0xFFECF1FA), Color(0xFFC9D5EC), Color(0xFF1E293B), Color(0xFF334460)),
    PURPLE("PURPLE", "Lavender", Color(0xFFF3EEFA), Color(0xFFD8CBEB), Color(0xFF2C233A), Color(0xFF47395E)),
    GRAY("GRAY", "Warm Sand", Color(0xFFF1EEE8), Color(0xFFD9D2C5), Color(0xFF2B2926), Color(0xFF45423D));

    fun background(isDark: Boolean): Color = if (isDark) darkBg else lightBg
    fun border(isDark: Boolean): Color = if (isDark) darkBorder else lightBorder

    companion object {
        fun fromKey(raw: String?): NoteColorTint {
            val normalized = raw?.uppercase()?.trim() ?: "DEFAULT"
            return when (normalized) {
                "RED", "CORAL", "PINK" -> CORAL
                "ORANGE", "BROWN" -> ORANGE
                "YELLOW" -> YELLOW
                "GREEN" -> GREEN
                "TEAL", "CERULEAN" -> TEAL
                "BLUE" -> BLUE
                "PURPLE" -> PURPLE
                "GRAY", "GREY" -> GRAY
                else -> entries.find { it.key == normalized } ?: DEFAULT
            }
        }
    }
}
