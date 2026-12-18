package com.example.feature.business.ui.detail

import androidx.lifecycle.SavedStateHandle
import com.example.domain.Kind
import com.example.feature.business.FakeBusinessRemoteRepository
import com.example.feature.business.MainDispatcherRule
import com.example.feature.business.businessDetail
import com.example.feature.business.fakeBusinessLocalRepository
import com.example.feature.business.likedIdsNow
import com.example.feature.business.model.domain.BusinessDetailAction
import com.example.feature.business.model.domain.toBusinessDetailUi
import com.example.feature.business.usecase.GetBusinessDetailUseCase
import com.example.feature.business.usecase.ToggleBusinessLikeUseCase
import com.example.network.RetrofitException
import com.example.presentation.model.UIState
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert
import org.junit.Rule
import org.junit.Test
import java.io.IOException

@OptIn(ExperimentalCoroutinesApi::class)
class BusinessDetailViewModelTest {

    @get:Rule
    val mainRule = MainDispatcherRule()

    private val repository = FakeBusinessRemoteRepository(detail = businessDetail(id = "abc"))
    private val savedStateHandle = SavedStateHandle()
    private val likedStore = fakeBusinessLocalRepository()

    private fun viewModel() = BusinessDetailViewModel(
        savedStateHandle = savedStateHandle,
        detailId = "abc",
        getBusinessDetailUseCase = GetBusinessDetailUseCase(repository, likedStore),
        toggleBusinessLikeUseCase = ToggleBusinessLikeUseCase(likedStore)
    )

    private fun TestScope.subscribe(viewModel: BusinessDetailViewModel) {
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { viewModel.uiState.collect {} }
    }

    @Test
    fun `loads the detail on subscription`() = runTest {
        val viewModel = viewModel()
        subscribe(viewModel)

        Assert.assertEquals(
            UIState.Success(businessDetail(id = "abc").toBusinessDetailUi()),
            viewModel.uiState.value
        )
        Assert.assertEquals(listOf("abc"), repository.requestedDetailIds)
        Assert.assertEquals(
            "abc",
            savedStateHandle["BusinessDetailViewModel.ARGUMENT_BUSINESS_DETAIL_ID"]
        )
    }

    @Test
    fun `shows an error when loading fails`() = runTest {
        repository.detailError = RetrofitException.NetworkError(IOException("offline"))
        val viewModel = viewModel()
        subscribe(viewModel)

        Assert.assertEquals(
            UIState.Error(message = "offline", kind = Kind.NETWORK),
            viewModel.uiState.value
        )
    }

    @Test
    fun `retry reloads the detail`() = runTest {
        repository.detailError = RetrofitException.NetworkError(IOException("offline"))
        val viewModel = viewModel()
        subscribe(viewModel)

        repository.detailError = null
        viewModel.onAction(BusinessDetailAction.OnRetry)

        Assert.assertEquals(
            UIState.Success(businessDetail(id = "abc").toBusinessDetailUi()),
            viewModel.uiState.value
        )
        Assert.assertEquals(listOf("abc", "abc"), repository.requestedDetailIds)
    }

    @Test
    fun `like click toggles the like status without refetching`() = runTest {
        val viewModel = viewModel()
        subscribe(viewModel)

        viewModel.onAction(BusinessDetailAction.OnLikeClick)
        Assert.assertEquals(
            UIState.Success(businessDetail(id = "abc").toBusinessDetailUi(liked = true)),
            viewModel.uiState.value
        )
        Assert.assertEquals(setOf("abc"), likedStore.likedIdsNow())

        viewModel.onAction(BusinessDetailAction.OnLikeClick)
        Assert.assertEquals(
            UIState.Success(businessDetail(id = "abc").toBusinessDetailUi(liked = false)),
            viewModel.uiState.value
        )
        Assert.assertEquals(listOf("abc"), repository.requestedDetailIds)
    }
}