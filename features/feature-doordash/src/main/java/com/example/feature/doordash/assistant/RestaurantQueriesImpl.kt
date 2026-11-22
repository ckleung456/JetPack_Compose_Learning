package com.example.feature.doordash.assistant

import com.example.domain.Error
import com.example.domain.Result
import com.example.domain.usecase.UseCaseOutputWithStatus
import com.example.feature.doordash.api.RestaurantQueries
import com.example.feature.doordash.api.RestaurantSummary
import com.example.feature.doordash.model.domain.DoordashDefaults
import com.example.feature.doordash.model.domain.LikedStatus
import com.example.feature.doordash.model.domain.usecase.GetNearByRestaurantInput
import com.example.feature.doordash.module.domain.DoordashDbRepository
import com.example.feature.doordash.module.network.DoorDashAPIs
import com.example.feature.doordash.module.network.DoorDashRepository
import com.example.feature.doordash.usecase.GetNearByRestaurantsUseCase
import kotlinx.coroutines.flow.first
import javax.inject.Inject
import javax.inject.Singleton

/**
 * [RestaurantQueries] through the screen's own use case, at the screen's location. Not cached: like statuses
 * change, and each call reads them fresh from the local database.
 */
@Singleton
class RestaurantQueriesImpl @Inject constructor(
    apis: DoorDashAPIs,
    local: DoordashDbRepository,
) : RestaurantQueries {
    // @ViewModelScoped for Hilt but stateless, so a singleton can build its own.
    private val getNearBy = GetNearByRestaurantsUseCase(DoorDashRepository(apis), local)

    override suspend fun findRestaurants(query: String): Result<List<RestaurantSummary>, Error> {
        val input = GetNearByRestaurantInput(lat = DoordashDefaults.LAT, lng = DoordashDefaults.LNG)
        val restaurants = when (val output = getNearBy(input = input).first { it !is UseCaseOutputWithStatus.Progress }) {
            is UseCaseOutputWithStatus.Success -> output.result
            is UseCaseOutputWithStatus.Failed -> return Result.Error(output.error)
            is UseCaseOutputWithStatus.Progress -> error("unreachable")
        }
        val needle = query.trim()
        return Result.Success(
            restaurants
                .filter { (restaurant, _) -> needle.isEmpty() || restaurant.name.orEmpty().contains(needle, ignoreCase = true) }
                .mapNotNull { (restaurant, status) ->
                    restaurant.name?.let { name ->
                        RestaurantSummary(
                            id = restaurant.id,
                            name = name,
                            description = restaurant.description,
                            status = restaurant.status,
                            deliveryFee = restaurant.deliveryFee,
                            isLiked = status == LikedStatus.LIKED,
                        )
                    }
                }
                .sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name })
        )
    }
}
