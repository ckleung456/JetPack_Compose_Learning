package com.example.feature.country.ui.detail

import android.annotation.SuppressLint
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.SavedStateHandle
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.feature.country.model.domain.CountryCurrency
import com.example.feature.country.model.domain.CountryLanguage
import com.example.feature.country.model.domain.CountryUi
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class CountryDetailScreenUiTest {
    @get:Rule
    val compose = createComposeRule()

    private val france = CountryUi(
        capital = "Paris",
        code = "FR",
        currency = CountryCurrency(code = "EUR", name = "Euro", symbol = "€"),
        flag = null,
        language = CountryLanguage(code = "fr", name = "French"),
        name = "France",
        region = "EU",
    )

    @SuppressLint("ViewModelConstructorInComposable")
    @Test
    fun `shows the country's details under the title, and back goes back`() {
        var backs = 0
        compose.setContent {
            MaterialTheme {
                CountryDetailScreen(
                    onBackClick = { backs++ },
                    viewModel = CountryDetailViewModel(SavedStateHandle(), france),
                )
            }
        }

        compose.onNodeWithText("Country Detail").assertIsDisplayed()
        for (text in listOf("France", "FR", "Paris", "EU", "French fr", "Euro EUR €")) {
            compose.onNodeWithText(text).assertIsDisplayed()
        }
        compose.onNodeWithContentDescription("Back").performClick()
        assertEquals(1, backs)
    }
}
