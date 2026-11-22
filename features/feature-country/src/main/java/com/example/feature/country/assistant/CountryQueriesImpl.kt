package com.example.feature.country.assistant

import com.example.domain.Error
import com.example.domain.Result
import com.example.domain.usecase.UseCaseOutputWithStatus
import com.example.feature.country.api.CountryQueries
import com.example.feature.country.api.CountrySummary
import com.example.feature.country.model.domain.CountryItem
import com.example.feature.country.model.domain.CountryUi
import com.example.feature.country.module.network.CountryApis
import com.example.feature.country.module.network.CountryRepository
import com.example.feature.country.usecase.GetCountriesUseCase
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import javax.inject.Inject
import javax.inject.Singleton

/**
 * [CountryQueries] through the screen's own use case. The country list rarely changes, so the first successful
 * load is kept in memory; a failed load is retried on the next call.
 */
@Singleton
class CountryQueriesImpl @Inject constructor(apis: CountryApis) : CountryQueries {
    // @ViewModelScoped for Hilt but stateless, so a singleton can build its own.
    private val getCountries = GetCountriesUseCase(CountryRepository(apis))
    private val mutex = Mutex()
    private var countries: List<CountryUi>? = null

    override suspend fun findCountries(query: String): Result<List<CountrySummary>, Error> {
        val all = mutex.withLock {
            countries ?: when (val output = getCountries(input = Unit).first { it !is UseCaseOutputWithStatus.Progress }) {
                is UseCaseOutputWithStatus.Success ->
                    output.result.filterIsInstance<CountryItem.CountryInfo>().map { it.country }.also { countries = it }
                is UseCaseOutputWithStatus.Failed -> return Result.Error(output.error)
                is UseCaseOutputWithStatus.Progress -> error("unreachable")
            }
        }
        val needle = query.trim()
        return Result.Success(
            all.filter { country ->
                needle.isEmpty() || listOfNotNull(country.name, country.code, country.capital).any { it.contains(needle, ignoreCase = true) }
            }
                .mapNotNull { it.toSummary() }
                .sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name })
        )
    }

    private fun CountryUi.toSummary(): CountrySummary? = name?.let {
        CountrySummary(
            name = it,
            code = code,
            capital = capital,
            region = region,
            language = language.name,
            currency = currency?.code,
        )
    }
}
