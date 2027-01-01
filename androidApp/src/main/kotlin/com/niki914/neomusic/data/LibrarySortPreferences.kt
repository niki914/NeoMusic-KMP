package com.niki914.neomusic.data

import android.content.Context
import android.content.SharedPreferences
import android.icu.text.Transliterator
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.text.Collator
import java.util.Locale

enum class LibrarySortPage { Songs, Albums, Playlists }

enum class LibrarySortField { Name, Artist, Album, AddedTime }

data class LibrarySort(
    val field: LibrarySortField = LibrarySortField.AddedTime,
    val descending: Boolean = field == LibrarySortField.AddedTime,
)

internal fun <T> List<T>.sortedByLibraryName(
    descending: Boolean = false,
    name: (T) -> String,
): List<T> {
    if (size < 2) return this
    if (Build.VERSION.SDK_INT < 29) {
        val collator = Collator.getInstance(Locale.CHINA).apply { strength = Collator.PRIMARY }
        return sortedWith { first, second ->
            val comparison = collator.compare(name(first).trim(), name(second).trim())
            if (descending) -comparison else comparison
        }
    }
    return sortedByTransliteratedName(descending, name)
}

@RequiresApi(29)
private fun <T> List<T>.sortedByTransliteratedName(descending: Boolean, name: (T) -> String): List<T> {
    val transliterator = Transliterator.getInstance("Han-Latin; NFD; [:Nonspacing Mark:] Remove; NFC")
    val collator = Collator.getInstance(Locale.ENGLISH).apply { strength = Collator.PRIMARY }
    return map { item -> item to collator.getCollationKey(transliterator.transliterate(name(item).trim())) }
        .sortedWith { first, second ->
            if (descending) second.second.compareTo(first.second)
            else first.second.compareTo(second.second)
        }
        .map { it.first }
}

class LibrarySortPreferences(
    loadSorts: () -> Map<LibrarySortPage, LibrarySort>,
    private val persistSort: (LibrarySortPage, LibrarySort) -> Unit,
) {
    constructor(context: Context) : this(
        loadSorts = {
            readAll(
                context.applicationContext.getSharedPreferences(
                    PreferencesFile,
                    Context.MODE_PRIVATE,
                )
            )
        },
        persistSort = { page, sort ->
            context.applicationContext.getSharedPreferences(PreferencesFile, Context.MODE_PRIVATE).edit {
                putString("library_sort_${page.name}_field", sort.field.name)
                putBoolean("library_sort_${page.name}_descending", sort.descending)
            }
        },
    )

    private val _sorts = MutableStateFlow(loadSorts())
    val sorts: StateFlow<Map<LibrarySortPage, LibrarySort>> = _sorts.asStateFlow()

    fun setLibrarySort(page: LibrarySortPage, sort: LibrarySort) {
        if (_sorts.value[page] == sort) return
        persistSort(page, sort)
        _sorts.value = _sorts.value + (page to sort)
    }

    private companion object {
        const val PreferencesFile = "neomusic_library_sort"

        fun readAll(preferences: SharedPreferences): Map<LibrarySortPage, LibrarySort> =
            LibrarySortPage.entries.associateWith { page ->
                val field = LibrarySortField.entries.firstOrNull {
                    it.name == preferences.getString("library_sort_${page.name}_field", null)
                } ?: LibrarySort().field
                val sort = LibrarySort(
                    field = field.takeUnless { it == LibrarySortField.Album && page != LibrarySortPage.Songs }
                        ?: LibrarySortField.Name,
                )
                sort.copy(
                    descending = preferences.getBoolean(
                        "library_sort_${page.name}_descending",
                        sort.descending,
                    ),
                )
            }
    }
}
