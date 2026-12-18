package com.example.feature.country.ui.detail

import androidx.lifecycle.SavedStateHandle
import com.example.feature.country.country
import org.junit.Assert
import org.junit.Test

class CountryDetailViewModelTest {

    @Test
    fun `exposes the given country and stores it in saved state`() {
        val france = country(name = "France", code = "FR").toUi()
        val savedStateHandle = SavedStateHandle()

        val viewModel = CountryDetailViewModel(savedStateHandle, france)

        Assert.assertEquals(france, viewModel.detail.value)
        Assert.assertEquals(france, savedStateHandle["CountryDetailViewModel.ARGUMENT_COUNTRY"])
    }

    @Test
    fun `null country exposes no detail`() {
        Assert.assertNull(CountryDetailViewModel(SavedStateHandle(), null).detail.value)
    }
}