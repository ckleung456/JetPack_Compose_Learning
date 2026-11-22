package com.example.myapplication.viewmodel

import androidx.lifecycle.ViewModel
import com.example.domain.assistant.AppDestination
import com.example.shared.lib.assistant.AssistantCommandBus
import com.example.shared.lib.assistant.NavigationRequest
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.Flow
import javax.inject.Inject

@HiltViewModel
class AppShellViewModel @Inject constructor(
    private val bus: AssistantCommandBus
) : ViewModel() {
    val navigationRequests: Flow<NavigationRequest> = bus.navigationRequests

    fun onTabChanged(destination: AppDestination?) = bus.setCurrentDestination(destination)
}