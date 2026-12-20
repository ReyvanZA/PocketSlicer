package io.github.reyvanza.pocketslicer.ui

import io.github.reyvanza.pocketslicer.engine.SettingDef
import io.github.reyvanza.pocketslicer.profile.Preset
import io.github.reyvanza.pocketslicer.profile.PresetEdits
import io.github.reyvanza.pocketslicer.profile.PresetIni
import io.github.reyvanza.pocketslicer.profile.PresetKind
import io.github.reyvanza.pocketslicer.service.SliceClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class PresetEditState(
    val preset: Preset? = null,
    val defs: List<SettingDef> = emptyList(),
    val entries: Map<String, String> = emptyMap(),
    val text: String = "",
    val draft: Map<String, String> = emptyMap(),
    val advanced: Boolean = false,
    val query: String = "",
    val loading: Boolean = false,
    val error: String? = null,
) {
    val ready: Boolean get() = !loading && error == null && preset != null && text.isNotEmpty()

    fun value(def: SettingDef): String = draft[def.key] ?: PresetEdits.display(def, entries)

    fun visible(): List<Pair<String, List<SettingDef>>> = PresetEdits.visible(defs, advanced, query, draft.keys)

    fun newText(): String {
        val kind = preset?.kind ?: return text
        return PresetEdits.apply(kind, text, draft, defs.associate { it.key to it.type })
    }
}

class PresetEditController(
    private val scope: CoroutineScope,
    private val client: SliceClient,
    private val profiles: ProfilesController,
) {
    private val _state = MutableStateFlow(PresetEditState())
    val state: StateFlow<PresetEditState> = _state.asStateFlow()
    private var engineDefs: List<SettingDef>? = null
    private var loading: Job? = null

    fun open(id: String) {
        val preset = profiles.state.value.presets.values.flatten().firstOrNull { it.id == id } ?: return
        loading?.cancel()
        _state.update { PresetEditState(preset = preset, advanced = it.advanced, loading = true) }
        loading = scope.launch {
            try {
                val defs = if (preset.kind == PresetKind.PRINTER) PresetEdits.printerFields
                else PresetEdits.fields(preset.kind, engineDefs ?: client.settingDefs().also { engineDefs = it })
                val text = profiles.textOf(id)
                _state.update { it.copy(defs = defs, text = text, entries = PresetIni.entries(text), loading = false) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(loading = false, error = ErrorText.clean(e.message ?: e.javaClass.simpleName)) }
            }
        }
    }

    fun retry() {
        _state.value.preset?.let { open(it.id) }
    }

    fun set(key: String, value: String) {
        val s = _state.value
        val def = s.defs.firstOrNull { it.key == key } ?: return
        val original = PresetEdits.display(def, s.entries)
        _state.update { it.copy(draft = if (value == original) it.draft - key else it.draft + (key to value)) }
    }

    fun reset(key: String) = _state.update { it.copy(draft = it.draft - key) }

    fun resetAll() = _state.update { it.copy(draft = emptyMap()) }

    fun showAdvanced(on: Boolean) = _state.update { it.copy(advanced = on) }

    fun search(query: String) = _state.update { it.copy(query = query) }

    fun save(onDone: () -> Unit) {
        val s = _state.value
        val p = s.preset ?: return
        if (!s.ready || s.draft.isEmpty() || p.builtIn) return
        profiles.saveEdits(p.id, s.newText()) { closed(p.id, onDone) }
    }

    fun saveAs(name: String, onDone: () -> Unit) {
        val s = _state.value
        val p = s.preset ?: return
        if (!s.ready || name.isBlank()) return
        profiles.saveAsNew(p.kind, name, s.newText()) { closed(p.id, onDone) }
    }

    fun close() {
        loading?.cancel()
        _state.update { PresetEditState(advanced = it.advanced) }
    }

    private fun closed(id: String, onDone: () -> Unit) {
        if (_state.value.preset?.id != id) return
        close()
        onDone()
    }
}
