package com.example.feature.country.usecase

import com.example.domain.usecase.UseCaseOutputWithStatus
import com.example.feature.country.country
import com.example.feature.country.model.domain.CountryItem
import com.example.feature.country.model.domain.SearchInput
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchCountriesUseCaseTest {

    private val useCase = SearchCountriesUseCase()

    private val france = CountryItem.CountryInfo(country(name = "France", code = "FR", capital = "Paris").toUi())
    private val japan = CountryItem.CountryInfo(country(name = "Japan", code = "JP", capital = "Tokyo").toUi())
    private val allItems = listOf(CountryItem.Letter("F"), france, CountryItem.Letter("J"), japan)

    private suspend fun search(query: String): List<CountryItem> =
        (useCase(SearchInput(query = query, countries = allItems)).toList().last()
            as UseCaseOutputWithStatus.Success).result

    @Test
    fun `it reports progress, then the matches`() = runTest {
        val outputs = useCase(SearchInput(query = "fran", countries = allItems)).toList()

        assertTrue(outputs.first() is UseCaseOutputWithStatus.Progress)
        assertEquals(listOf(france), (outputs.last() as UseCaseOutputWithStatus.Success).result)
    }

    @Test
    fun `blank query gives the full list with its headers`() = runTest {
        assertEquals(allItems, search(query = " "))
    }

    @Test
    fun `query matches name code or capital ignoring case and drops headers`() = runTest {
        assertEquals(listOf(france), search("fran"))
        assertEquals(listOf(japan), search("jp"))
        assertEquals(listOf(japan), search("TOKYO"))
        assertEquals(emptyList<CountryItem>(), search("zzz"))
    }
}
