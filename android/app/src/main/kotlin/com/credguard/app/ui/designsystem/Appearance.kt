package com.credguard.app.ui.designsystem

import androidx.compose.runtime.staticCompositionLocalOf
import org.json.JSONObject

enum class UiStyle { MD3_EXPRESSIVE, MIUIX, MORPHE_GLASS }
enum class Tone { SYSTEM, LIGHT, DARK, OLED }
enum class Accent { MONET, BLUE, JADE, PLUM, MONO }
enum class Scene { NONE, MESH, LAVA, RINGS, GRID }

data class ThemeTraits(
    val style: UiStyle = UiStyle.MD3_EXPRESSIVE,
    val tone: Tone = Tone.SYSTEM,
    val colorAccents: Accent = Accent.MONET,
    val outlines: Boolean = true,
    val blurEnabled: Boolean = true,
    val animatedBackground: Scene = Scene.MESH,
    val motion: Boolean = true,
    val expertMode: Boolean = false,
) {
    val pureBlack get() = tone == Tone.OLED
    val monochrome get() = colorAccents == Accent.MONO

    fun json() = JSONObject().apply {
        put("style", style.name)
        put("tone", tone.name)
        put("accent", colorAccents.name)
        put("scene", animatedBackground.name)
        put("outlines", outlines)
        put("blur", blurEnabled)
        put("motion", motion)
        put("expert", expertMode)
    }

    companion object {
        fun decode(obj: JSONObject) = ThemeTraits(
            style = UiStyle.valueOf(obj.getString("style")),
            tone = Tone.valueOf(obj.getString("tone")),
            colorAccents = Accent.valueOf(obj.getString("accent")),
            animatedBackground = Scene.valueOf(obj.getString("scene")),
            outlines = obj.getBoolean("outlines"),
            blurEnabled = obj.getBoolean("blur"),
            motion = obj.getBoolean("motion"),
            expertMode = obj.getBoolean("expert"),
        )
    }
}

val LocalUiStyle = staticCompositionLocalOf { UiStyle.MD3_EXPRESSIVE }
val LocalThemeTraits = staticCompositionLocalOf { ThemeTraits() }
val LocalMotion = staticCompositionLocalOf { false }
