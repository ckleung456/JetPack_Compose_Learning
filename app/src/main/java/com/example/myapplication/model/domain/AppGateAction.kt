package com.example.myapplication.model.domain

sealed interface AppGateAction {
    data object OnUseServer : AppGateAction
    data object OnContinueWithoutServer : AppGateAction
}