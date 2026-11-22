package com.example.feature.country.assistant

import com.example.domain.Result
import com.example.feature.country.FakeCountryApis
import com.example.feature.country.api.CountrySummary
import com.example.feature.country.country
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class CountryQueriesImplTest {
    private val apis = FakeCountryApis(
        countries = listOf(
            country(name = "Japan", code = "JP", capital = "Tokyo"),
            country(name = "Canada", code = "CA", capital = "Ottawa"),
            country(name = "Cambodia", code = "KH", capital = "Phnom Penh"),
        )
    )
    private val queries = CountryQueriesImpl(apis)

    private suspend fun find(query: String = "") = (queries.findCountries(query) as Result.Success<List<CountrySummary>>).data

    @Test
    fun `matches name, code or capital and sorts by name`() = runTest {
        assertEquals(listOf("Cambodia", "Canada", "Japan"), find().map { it.name })
        assertEquals(listOf("Cambodia", "Canada"), find("ca").map { it.name })
        assertEquals(listOf("Japan"), find("tokyo").map { it.name })
        assertEquals(listOf("Cambodia"), find("KH").map { it.name })
        assertEquals(CountrySummary("Japan", "JP", "Tokyo", "NA", "English", null), find("japan").single())
    }

    @Test
    fun `loads once and keeps the list`() = runTest {
        find()
        find("ca")
        assertEquals(1, apis.calls)
    }

    @Test
    fun `a failed load is reported and retried next time`() = runTest {
        apis.error = IOException("down")
        assertTrue(queries.findCountries() is Result.Error)
        apis.error = null
        assertEquals(3, find().size)
        assertEquals(2, apis.calls)
    }
}
