package com.credguard.app

import com.credguard.app.ui.designsystem.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class AppearanceTest {
    @Test fun allVariantsRoundTrip() {
        for (style in UiStyle.entries) for (tone in Tone.entries) for (scene in Scene.entries) {
            val traits = ThemeTraits(style, tone, Accent.JADE, false, false, scene, false, true)
            assertEquals(traits, ThemeTraits.decode(JSONObject(traits.json().toString())))
        }
        assertFalse(ThemeTraits().expertMode)
    }
}
