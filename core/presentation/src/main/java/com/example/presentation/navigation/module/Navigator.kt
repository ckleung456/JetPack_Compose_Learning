package com.example.presentation.navigation.module

import androidx.navigation3.runtime.NavKey
import com.example.presentation.navigation.model.NavigationState

class Navigator(val state: NavigationState) {
    fun navigate(route: NavKey, resetAtFront: Boolean = false) {
        if (route in state.backStacks.keys) {
            if (resetAtFront) {
                val stack = state.backStacks.getValue(route)
                if (stack.firstOrNull() == route) {
                    // Pop back to the existing root entry, so its ViewModel (and saved state) is kept.
                    while (stack.size > 1) stack.removeAt(stack.lastIndex)
                } else {
                    stack.clear()
                    stack.add(route)
                }
            }
            state.topLevelRoute = route
        } else {
            state.backStacks[state.topLevelRoute]?.add(route)
        }
    }

    fun goBack() {
        val currentStack = state.backStacks[state.topLevelRoute]
            ?: error("Back stack for ${state.topLevelRoute} does not exist")
        val currentRoute = currentStack.last()

        if (currentRoute == state.topLevelRoute) {
            state.topLevelRoute = state.startRoute
        } else {
            currentStack.removeLastOrNull()
        }
    }
}