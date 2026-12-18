package com.folio.app.feature.settings

import com.folio.app.core.files.CacheCleaner
import java.io.File
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.folio.app.core.data.Library
import com.folio.app.core.data.Reading
import com.folio.app.core.data.Settings
import com.folio.app.core.data.SettingsRepository
import com.folio.app.core.designsystem.Paper
import com.folio.app.core.designsystem.ThemeMode
import com.folio.app.core.files.LocalCopies
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class SettingsViewModel(
    private val repo: SettingsRepository,
    private val library: Library,
    private val copies: LocalCopies,
    private val reading: Reading,
    private val cacheDir: File,
) : ViewModel() {
    val settings: StateFlow<Settings?> = repo.settings.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    fun setTheme(value: ThemeMode) = viewModelScope.launch { repo.setTheme(value) }
    fun setPaper(value: Paper) = viewModelScope.launch { repo.setPaper(value) }
    fun setEditorFontSp(value: Int) = viewModelScope.launch { repo.setEditorFontSp(value) }
    fun setWordWrap(value: Boolean) = viewModelScope.launch { repo.setWordWrap(value) }
    fun setLineNumbers(value: Boolean) = viewModelScope.launch { repo.setLineNumbers(value) }
    fun setHideNameInWidget(value: Boolean) = viewModelScope.launch { repo.setHideNameInWidget(value) }
    fun setKeepCopies(value: Boolean) = viewModelScope.launch { repo.setKeepCopies(value) }
    fun clearRecents() = viewModelScope.launch {
        library.clearRecents()
        reading.forgetPlaces()
        withContext(Dispatchers.IO) { CacheCleaner.forget(cacheDir) }
        measureCopies()
    }

    private val _copiesBytes = MutableStateFlow<Long?>(null)
    /** Space the private copies take now; null until measured. */
    val copiesBytes: StateFlow<Long?> = _copiesBytes

    init { viewModelScope.launch { measureCopies() } }

    /** A lower limit applies at once: the least recently used copies go first, pinned files keep theirs. */
    fun setCopiesLimitMb(value: Int) = viewModelScope.launch {
        repo.setCopiesLimitMb(value)
        withContext(Dispatchers.IO) { library.enforceLimits() }
        measureCopies()
    }

    private suspend fun measureCopies() {
        _copiesBytes.value = withContext(Dispatchers.IO) { copies.usedBytes() }
    }
}
