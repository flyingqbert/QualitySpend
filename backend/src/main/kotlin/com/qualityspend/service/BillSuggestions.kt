package com.qualityspend.service

import com.qualityspend.shared.api.BillSuggestionDto

/**
 * The bills suggested to a household, in order (design/bills-setup/plan.md §2.7). The server owns the list and the
 * matching; V31 lists the same keys. A card covers a suggestion when its name has one of the [words] as a whole word
 * ("Electric" covers Electricity; "Gasoline" isn't Gas).
 */
internal enum class BillSuggestion(val key: String, val label: String, private vararg val words: String) {
    Electricity("electricity", "Electricity", "electric", "electricity"),
    Water("water", "Water/Sewer", "water", "sewer"),
    Gas("gas", "Gas", "gas"),
    Internet("internet", "Internet", "internet", "wifi"),
    Tv("tv", "TV", "tv", "cable"),
    Phone("phone", "Phone", "phone", "mobile"),
    Trash("trash", "Trash", "trash", "waste", "garbage"),
    Insurance("insurance", "Insurance", "insurance");

    fun matches(cardName: String): Boolean = cardName.lowercase().split(NOT_WORD).any { it in words }

    fun toDto() = BillSuggestionDto(key, label)

    companion object {
        private val NOT_WORD = Regex("[^\\p{L}\\p{N}]+")
        val KEYS: List<String> = entries.map { it.key }
    }
}
