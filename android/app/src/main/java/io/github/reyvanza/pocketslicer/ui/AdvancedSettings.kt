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

data class AdvancedState(
    val defs: List<SettingDef> = emptyList(),
    val values: Map<String, String> = emptyMap(),
    val profilePath: String? = null,
    val loading: Boolean = false,
    val error: String? = null,
    val query: String = "",
    val showAll: Boolean = false,
) {
    fun visible(changed: Set<String> = emptySet()): List<Pair<String, List<SettingDef>>> {
        val words = query.trim().lowercase().split(WHITESPACE).filter { it.isNotEmpty() }
        return defs.asSequence()
            .filter { showAll || words.isNotEmpty() || it.mode == "simple" || it.key in changed }
            .filter { d ->
                val text = "${d.label} ${d.key} ${d.category} ${d.tooltip}".lowercase()
                words.all { it in text }
            }
            .groupBy { it.category }
            .toList()
    }
}

private val WHITESPACE = Regex("\\s+")

class AdvancedSettingsController(
    private val scope: CoroutineScope,
    private val client: SliceClient,
    private val profilePath: () -> String,
) {
    private val _state = MutableStateFlow(AdvancedState())
    val state: StateFlow<AdvancedState> = _state.asStateFlow()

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
            if (path != profilePath()) load()
        }
    }

    fun search(query: String) = _state.update { it.copy(query = query) }

    fun showAll(all: Boolean) = _state.update { it.copy(showAll = all) }
}
