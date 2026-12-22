package me.rerere.rikkahub.ui.pages.chat

import me.rerere.rikkahub.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UserSettingsDialogTest {
    @Test
    fun unsupported_image_input_disables_avatar_injection_with_specific_explanation() {
        assertFalse(userAvatarInjectionAvailable(avatarInjectable = true, imageInputSupported = false))
        assertEquals(
            R.string.luzzy_user_avatar_inject_model_unsupported,
            userAvatarInjectionDescription(avatarInjectable = true, imageInputSupported = false),
        )
    }

    @Test
    fun unknown_model_capability_keeps_generic_avatar_explanation() {
        assertTrue(userAvatarInjectionAvailable(avatarInjectable = true, imageInputSupported = null))
        assertEquals(
            R.string.luzzy_user_avatar_inject_desc,
            userAvatarInjectionDescription(avatarInjectable = true, imageInputSupported = null),
        )
    }

    @Test
    fun non_local_avatar_stays_unavailable_when_model_supports_images() {
        assertFalse(userAvatarInjectionAvailable(avatarInjectable = false, imageInputSupported = true))
        assertEquals(
            R.string.luzzy_user_avatar_inject_unavailable,
            userAvatarInjectionDescription(avatarInjectable = false, imageInputSupported = true),
        )
    }
}
