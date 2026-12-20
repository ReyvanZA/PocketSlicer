package io.github.reyvanza.pocketslicer.engine

interface SlicingEngine : AutoCloseable {
    fun loadProfile(path: String): ProfileOutcome

    fun saveProfile(path: String): SaveOutcome
    fun loadModel(path: String): LoadOutcome
    fun validate(): List<EngineMessage>

    fun modelInfo(): ModelInfo

    fun placeModel(placement: Placement): PlaceOutcome

    fun writePreview(path: String): PreviewOutcome

    fun setOptions(overrides: Map<String, String>): OptionsOutcome

    fun getProfileOptions(keys: List<String>): Map<String, String>

    fun settingDefs(): List<SettingDef>

    fun slice(gcodePath: String): SliceOutcome

    fun progress(): Progress

    fun cancel()
}
