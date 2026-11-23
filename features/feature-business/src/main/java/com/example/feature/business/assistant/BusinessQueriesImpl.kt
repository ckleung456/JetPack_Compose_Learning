package com.example.feature.business.assistant

import com.example.domain.Error
import com.example.domain.Result
import com.example.domain.usecase.UseCaseOutputWithStatus
import com.example.feature.business.api.BusinessCategoryChoice
import com.example.feature.business.api.BusinessQueries
import com.example.feature.business.api.BusinessSearchResult
import com.example.feature.business.api.BusinessSummary
import com.example.feature.business.model.domain.BusinessUi
import com.example.feature.business.model.domain.NearByBusinessesUi
import com.example.feature.business.module.domain.BusinessLocalRepository
import com.example.feature.business.module.network.BusinessRemoteRepository
import com.example.feature.business.usecase.SearchPizzaAndBeerUseCase
import kotlinx.coroutines.flow.first
import javax.inject.Inject
import javax.inject.Singleton

/**
 * [BusinessQueries] over the same data the Business screen shows: the [BusinessLocalRepository] for the current address,
 * loaded on a miss with the screen's own search use case, which also saves the result.
 */
@Singleton
class BusinessQueriesImpl @Inject constructor(
    remoteRepository: BusinessRemoteRepository,
    private val localRepository: BusinessLocalRepository
) : BusinessQueries {
    // The use case is @ViewModelScoped for Hilt; it is stateless, so a singleton can build its own.
    private val search = SearchPizzaAndBeerUseCase(remoteRepository, localRepository)

    override suspend fun findBusinesses(query: String, category: BusinessCategoryChoice): Result<BusinessSearchResult, Error> {
        val address = localRepository.address.value
        val loaded = localRepository.resultsFor(address) ?: when (val output = search(input = address).first { it !is UseCaseOutputWithStatus.Progress }) {
            is UseCaseOutputWithStatus.Success -> output.result // the search saves it for next time
            is UseCaseOutputWithStatus.Failed -> return Result.Error(output.error)
            is UseCaseOutputWithStatus.Progress -> error("unreachable")
        }
        val liked = localRepository.businessLikedIds.first()
        val needle = query.trim()
        val matches = loaded.summaries(category, liked)
            .filter { needle.isEmpty() || it.name.contains(needle, ignoreCase = true) }
            .distinctBy { it.id }
            .sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name })
        return Result.Success(BusinessSearchResult(searchAddress = address, businesses = matches))
    }

    private fun NearByBusinessesUi.summaries(category: BusinessCategoryChoice, liked: Set<String>): List<BusinessSummary> = buildList {
        if (category != BusinessCategoryChoice.BEER) pizza.mapTo(this) { it.toSummary(BusinessCategoryChoice.PIZZA, liked) }
        if (category != BusinessCategoryChoice.PIZZA) beer.mapTo(this) { it.toSummary(BusinessCategoryChoice.BEER, liked) }
    }

    private fun BusinessUi.toSummary(category: BusinessCategoryChoice, liked: Set<String>) = BusinessSummary(
        id = id,
        name = name,
        category = category,
        ratingText = ratingText,
        reviewCount = reviewCount,
        priceText = priceText,
        distanceText = distanceText,
        address = address,
        isLiked = id in liked,
    )
}
