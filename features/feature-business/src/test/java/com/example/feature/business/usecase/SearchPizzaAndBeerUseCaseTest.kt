package com.example.feature.business.usecase

import com.example.domain.Kind
import com.example.domain.UnexpectedError
import com.example.domain.usecase.UseCaseOutputWithStatus
import com.example.feature.business.FakeBusinessRemoteRepository
import com.example.feature.business.MainDispatcherRule
import com.example.feature.business.business
import com.example.feature.business.fakeBusinessLocalRepository
import com.example.feature.business.model.domain.BusinessCategory
import com.example.feature.business.model.domain.BusinessListState
import com.example.feature.business.model.domain.ErrorData
import com.example.feature.business.model.domain.NearByBusinessesUi
import com.example.feature.business.model.domain.NearbyBusinesses
import com.example.feature.business.model.domain.toBusinessUi
import com.example.network.RetrofitException
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.persistentSetOf
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.io.IOException

class SearchPizzaAndBeerUseCaseTest {

    @get:Rule
    val mainRule = MainDispatcherRule()

    private val pizza = business(id = "p1", name = "Pizza Place")
    private val beer = business(id = "b1", name = "Beer Hall")
    private val repository = FakeBusinessRemoteRepository(pizza = listOf(pizza), beer = listOf(beer))
    private val localRepository = fakeBusinessLocalRepository()
    private val useCase = SearchPizzaAndBeerUseCase(repository, localRepository)

    @Test
    fun `combines pizza and beer results`() = runTest {
        val outputs = useCase(input = "SF").toList()

        assertEquals(
            listOf(
                UseCaseOutputWithStatus.Progress(),
                UseCaseOutputWithStatus.Success(
                    NearByBusinessesUi(
                        pizza = persistentListOf(pizza.toBusinessUi()),
                        beer = persistentListOf(beer.toBusinessUi()),
                        failedCategories = persistentSetOf()
                    )
                )
            ),
            outputs
        )
        assertEquals(listOf("SF"), repository.requestedLocations)
    }

    @Test
    fun `one failed category still returns the other`() = runTest {
        repository.beerError = IOException("beer down")

        val result = (useCase(input = "SF").toList().last() as UseCaseOutputWithStatus.Success).result

        assertEquals(persistentListOf(pizza.toBusinessUi()), result.pizza)
        assertTrue(result.beer.isEmpty())
        assertEquals(setOf(BusinessCategory.BEER), result.failedCategories)
    }

    @Test
    fun `fails when both categories fail`() = runTest {
        repository.pizzaError = IOException("pizza down")
        repository.beerError = IOException("beer down")

        val failed = useCase(input = "SF").toList().last() as UseCaseOutputWithStatus.Failed

        val error = failed.error as RetrofitException.UnexpectedError
        assertEquals(Kind.UNEXPECTED, error.kind)
        assertEquals("pizza down", error.message)
    }

    @Test
    fun `blank location is rejected without hitting the repository`() = runTest {
        val outputs = useCase(input = "  ").toList()

        assertEquals(1, outputs.size)
        assertEquals(UnexpectedError("Unknown Error"), (outputs.single() as UseCaseOutputWithStatus.Failed).error)
        assertTrue(repository.requestedLocations.isEmpty())
    }

    @Test
    fun `records the searched address and saves the result under it`() = runTest {
        val result = (useCase(input = "SF").toList().last() as UseCaseOutputWithStatus.Success).result

        assertEquals("SF", localRepository.address.value)
        assertSame(result, localRepository.resultsFor("SF"))
        assertNull(localRepository.resultsFor(BusinessListState.DEFAULT_ADDRESS))
    }

    @Test
    fun `saves a partial result`() = runTest {
        repository.beerError = IOException("beer down")

        useCase(input = "SF").toList()

        assertEquals(setOf(BusinessCategory.BEER), localRepository.resultsFor("SF")?.failedCategories)
    }

    @Test
    fun `saves nothing when both categories fail, but still records the address`() = runTest {
        repository.pizzaError = IOException("pizza down")
        repository.beerError = IOException("beer down")

        useCase(input = "SF").toList()

        assertEquals("SF", localRepository.address.value)
        assertNull(localRepository.resultsFor("SF"))
    }

    @Test
    fun `a blank location changes nothing`() = runTest {
        useCase(input = "  ").toList()

        assertEquals(BusinessListState.DEFAULT_ADDRESS, localRepository.address.value)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `overlapping searches each save under their own address`() = runTest {
        // One instance serves the screen and BusinessQueries; the address must not leak between calls.
        val gate = CompletableDeferred<Unit>()
        repository.pizzaByLocation["Slow St"] = listOf(business(id = "s1", name = "Slow Pizza"))
        repository.searchGate = gate
        val slowSearch = async { useCase(input = "Slow St").toList() }
        runCurrent() // the slow search is now waiting on the gate
        repository.searchGate = null

        useCase(input = "Fast St").toList()
        gate.complete(Unit)
        slowSearch.await()

        // The slow result is saved under "Slow St", not under the address of the search that started last.
        assertEquals("Slow Pizza", localRepository.resultsFor("Slow St")?.pizza?.single()?.name)
        assertNull(localRepository.resultsFor("Fast St"))
    }

    @Test
    fun `onSucceedDataHandling maps to UI models and saves under the address it is given`() = runTest {
        localRepository.setAddress("Somewhere else")
        val intermediate = "SF" to NearbyBusinesses(
            pizza = listOf(pizza),
            beer = emptyList(),
            failed = mapOf(BusinessCategory.BEER to object : ErrorData {})
        )

        val result = useCase.onSucceedDataHandling(intermediate).result

        assertEquals(
            NearByBusinessesUi(
                pizza = persistentListOf(pizza.toBusinessUi()),
                beer = persistentListOf(),
                failedCategories = persistentSetOf(BusinessCategory.BEER)
            ),
            result
        )
        // Keyed by the address in the pair, not the repository's current address; and it doesn't change that address.
        assertSame(result, localRepository.resultsFor("SF"))
        assertNull(localRepository.resultsFor("Somewhere else"))
        assertEquals("Somewhere else", localRepository.address.value)
    }

    @Test
    fun `the emitted result is the one that was saved`() = runTest {
        val emitted = (useCase(input = "SF").toList().last() as UseCaseOutputWithStatus.Success).result

        assertSame(emitted, localRepository.resultsFor("SF"))
    }
}
