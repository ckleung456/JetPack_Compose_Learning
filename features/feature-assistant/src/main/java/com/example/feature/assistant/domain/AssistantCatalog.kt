package com.example.feature.assistant.domain

import com.example.domain.assistant.AssistantFunctionSpec
import com.example.domain.assistant.AssistantSkill
import javax.inject.Inject
import javax.inject.Singleton

/** Every function the assistant can call, gathered from the skills each feature contributes. */
@Singleton
class AssistantCatalog @Inject constructor(skills: Set<@JvmSuppressWildcards AssistantSkill>) {
    val functions: List<AssistantFunctionSpec> = skills.flatMap { it.functions }.sortedBy { it.id }

    private val byId: Map<String, AssistantFunctionSpec> = functions.associateBy { it.id }

    init {
        val duplicates = functions.groupBy { it.id }.filterValues { it.size > 1 }.keys
        require(duplicates.isEmpty()) { "Assistant function ids must be unique; duplicated: $duplicates" }
    }

    fun find(functionId: String): AssistantFunctionSpec? = byId[functionId]
}
