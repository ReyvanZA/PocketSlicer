package io.github.reyvanza.pocketslicer.ui

import io.github.reyvanza.pocketslicer.engine.SettingDef
import io.github.reyvanza.pocketslicer.service.SliceClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** What the advanced list shows: OrcaSlicer's settings and the active profile's own values. */
data class AdvancedState(
    val defs: List<SettingDef> = emptyList(),
    /** The profile's own value of each setting (OrcaSlicer text format). */
    val values: Map<String, String> = emptyMap(),
    /** The profile the values came from ("" = built-in). */
    val profilePath: String? = null,
    val loading: Boolean = false,
    val error: String? = null,
    val query: String = "",
    /** Show advanced and expert settings too, not only the simple ones. */
    val showAll: Boolean = false,
) {
    /** The settings to list for [query] and [showAll], grouped by category in OrcaSlicer's order. */
    fun visible(changed: Set<String> = emptySet()): List<Pair<String, List<SettingDef>>> {
        val words = query.trim().lowercase().split(Regex("\\s+")).filter { it.isNotEmpty() }
        return defs.asSequence()
            // A search, or a change, shows a setting whatever its level.
            .filter { showAll || words.isNotEmpty() || it.mode == "simple" || it.key in changed }
            .filter { d ->
                val text = "${d.label} ${d.key} ${d.category} ${d.tooltip}".lowercase()
                words.all { it in text }
            }
            .groupBy { it.category }
            .toList()
    }
}

/**
 * Loads the advanced list for the active profile. The changes themselves live
 * in [SliceController] (UiState.advanced), next to the quick settings. Main
 * thread; no Android types, so it is unit-tested on the JVM.
 */
class AdvancedSettingsController(
    private val scope: CoroutineScope,
    private val client: SliceClient,
    private val profilePath: () -> String,
) {
    private val _state = MutableStateFlow(AdvancedState())
    val state: StateFlow<AdvancedState> = _state.asStateFlow()

    /** Reads the list and the active profile's values, unless already read for that profile. */
    fun load() {
        val s = _state.value
        val path = profilePath()
        if (s.loading || (s.error == null && s.profilePath == path && s.defs.isNotEmpty())) return
        _state.update { it.copy(loading = true, error = null) }
        scope.launch {
            try {
                val defs = client.settingDefs().filter { it.key !in ProfileBasics.OWNED_KEYS }
                val values = client.profileValues(defs.map { it.key }, path)
                _state.update { it.copy(defs = defs, values = values, profilePath = path, loading = false) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(loading = false, error = e.message ?: e.javaClass.simpleName) }
            }
            // The profile changed while reading: read again for the new one.
            if (path != profilePath()) load()
        }
    }

    fun search(query: String) = _state.update { it.copy(query = query) }

    fun showAll(all: Boolean) = _state.update { it.copy(showAll = all) }
}
