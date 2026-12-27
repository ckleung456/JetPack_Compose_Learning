package com.example.feature.country.usecase

import com.example.domain.usecase.UseCaseOutputWithStatus
import com.example.feature.country.model.domain.CountryItem
import com.example.feature.country.model.domain.SearchInput
import com.example.shared.lib.FlowUseCase
import dagger.hilt.android.scopes.ViewModelScoped
import kotlinx.collections.immutable.PersistentList
import kotlinx.collections.immutable.toPersistentList
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import javax.inject.Inject

/**
 * The countries matching a query by name, code or capital (ignoring case), without the letter headers. A blank query
 * matches the whole list, headers included. The screen state is the ViewModel's: it puts the matches into it.
 */
@ViewModelScoped
class SearchCountriesUseCase @Inject constructor() :
    FlowUseCase<SearchInput, List<CountryItem>, PersistentList<CountryItem>>() {

    override suspend fun flowWork(input: SearchInput): Flow<List<CountryItem>> = flow {
        val query = input.query
        if (query.isBlank()) {
            emit(input.countries)
        } else {
            emit(
                input.countries.filterIsInstance<CountryItem.CountryInfo>().filter { countryItem ->
                    val country = countryItem.country
                    country.name?.contains(query, ignoreCase = true) == true ||
                        country.code?.contains(query, ignoreCase = true) == true ||
                        country.capital?.contains(query, ignoreCase = true) == true
                }
            )
        }
    }

    override suspend fun onSucceedDataHandling(intermediate: List<CountryItem>) =
        UseCaseOutputWithStatus.Success(intermediate.toPersistentList())
}
