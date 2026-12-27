package com.example.feature.country.model.domain

data class SearchInput(
    val query: String,
    val countries: List<CountryItem>
)
