package com.davidmenc.storage.api

enum class ComponentSource {
    LCSC,
    MOUSER,
}

data class ComponentDetails(
    val source: ComponentSource,
    val scannedCode: String,
    val manufacturerPartNumber: String?,
    val distributorPartNumber: String?,
    val manufacturer: String?,
    val category: String?,
    val packageType: String?,
    val description: String?,
    val datasheetUrl: String?,
    val productUrl: String?,
)

sealed interface ComponentLookupState {
    data object Idle : ComponentLookupState
    data object Loading : ComponentLookupState
    data class Found(val details: ComponentDetails) : ComponentLookupState
    data object NotFound : ComponentLookupState
    data class Error(val message: String) : ComponentLookupState
}
