package com.example.feature.settings.ui

import androidx.annotation.StringRes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.feature.settings.R
import com.example.presentation.ShellTestTags
import com.example.presentation.settings.SettingsSection
import kotlinx.collections.immutable.persistentListOf
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

private class TestSection(
    override val key: String,
    override val order: Int,
    @StringRes override val title: Int = R.string.settings_title,
) : SettingsSection {
    @Composable
    override fun Content(modifier: Modifier) {
        Text("content of $key", modifier = modifier)
    }
}

@RunWith(AndroidJUnit4::class)
class SettingsTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun `sections are sorted by order, then key`() {
        val vm = SettingsViewModel(setOf(TestSection("videos", 10), TestSection("server", 0), TestSection("about", 10)))
        assertEquals(listOf("server", "about", "videos"), vm.state.value.sections.map { it.key })
    }

    @Test
    fun `each section is shown under its heading, without the settings button`() {
        compose.setContent {
            MaterialTheme {
                SettingsScreen(
                    state = SettingsState(persistentListOf(TestSection("server", 0), TestSection("videos", 10))),
                    onAction = {},
                )
            }
        }
        compose.onNodeWithTag(SettingsTestTags.section("server")).assertIsDisplayed()
        compose.onNodeWithText("content of videos").assertIsDisplayed()
        compose.onNodeWithTag(ShellTestTags.SETTINGS_BUTTON).assertDoesNotExist()
    }
}
