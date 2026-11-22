package com.example.feature.business.usecase

import com.example.network.RetrofitException
import com.example.shared.lib.FlowUseCase
import com.example.domain.usecase.UseCaseOutputWithStatus
import com.example.feature.business.model.domain.Business
import com.example.feature.business.model.domain.BusinessCategory
import com.example.feature.business.model.domain.ErrorData
import com.example.feature.business.model.domain.NearbyBusinesses
import com.example.feature.business.model.domain.NearByBusinessesUi
import com.example.feature.business.model.domain.toBusinessUi
import com.example.feature.business.module.domain.BusinessLocalRepository
import com.example.feature.business.module.network.BusinessRemoteRepository
import com.example.feature.business.utils.Utils.asResult
import dagger.hilt.android.scopes.ViewModelScoped
import kotlinx.collections.immutable.toImmutableList
import kotlinx.collections.immutable.toImmutableSet
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import javax.inject.Inject

/**
 * Searches pizza and beer places at an address and records the search in [BusinessLocalRepository]:
 * the address when the search starts, and each successful result under the address it was loaded for.
 * Callers (the screen, [com.example.feature.business.api.BusinessQueries]) never write the repository themselves.
 *
 * Stateless: the address is captured per call, so one instance can serve concurrent searches.
 */
@ViewModelScoped
class SearchPizzaAndBeerUseCase @Inject constructor(
    private val remoteRepository: BusinessRemoteRepository,
    private val localRepository: BusinessLocalRepository
): FlowUseCase<String, Pair<String, NearbyBusinesses>, NearByBusinessesUi>() {
    companion object {
        private const val TAG = "SearchPizzaAndBeerUseCase"
    }

    override fun isValidInput(input: String): Boolean  = input.isNotBlank()

    override suspend fun flowWork(input: String): Flow<Pair<String, NearbyBusinesses>> {
        localRepository.setAddress(input)
        return combine(
            remoteRepository.getPizza(location = input).asResult(),
            remoteRepository.getBeer(location = input).asResult()
        ) { pizzaResult, beerResult ->
            if (pizzaResult.isFailure && beerResult.isFailure) {
                throw RetrofitException.UnexpectedError(
                    exception = pizzaResult.exceptionOrNull()
                        ?: beerResult.exceptionOrNull()
                        ?: Exception("Both pizza and beer searches failed")
                )
            }

            val failed = buildMap {
                if (pizzaResult.isFailure) put(BusinessCategory.PIZZA, object : ErrorData{})
                if (beerResult.isFailure) put(BusinessCategory.BEER, object : ErrorData{})
            }

            input to NearbyBusinesses(
                pizza = pizzaResult.getOrNull().orEmpty(),
                beer = beerResult.getOrNull().orEmpty(),
                failed = failed
            )
        }
    }

    override suspend fun onSucceedDataHandling(intermediate: Pair<String, NearbyBusinesses>): UseCaseOutputWithStatus.Success<NearByBusinessesUi> {
        val result = intermediate.second.toUi()
        localRepository.put(intermediate.first, result)
        return UseCaseOutputWithStatus.Success(result = result)
    }

    private fun NearbyBusinesses.toUi() = NearByBusinessesUi(
        pizza = pizza.toUi(),
        beer = beer.toUi(),
        failedCategories = failed.keys.toImmutableSet()
    )

    private fun List<Business>.toUi() = map { it.toBusinessUi() }.toImmutableList()
}
