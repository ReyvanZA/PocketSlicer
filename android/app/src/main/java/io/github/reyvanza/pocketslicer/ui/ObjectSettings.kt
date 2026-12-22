package io.github.reyvanza.pocketslicer.ui

import io.github.reyvanza.pocketslicer.engine.EngineMessage
import io.github.reyvanza.pocketslicer.engine.ObjectSetting

object ModelNotices {
    // Whether the closed model card carries its mark: something was left out or went wrong. A note
    // that only tells what is used, such as a project's own object settings, does not.
    fun needAttention(notices: List<EngineMessage>): Boolean = notices.any { it.severity != EngineMessage.Severity.INFO }
}

// The settings that the objects of a project carry themselves, arranged for the model card.
object ObjectSettings {
    // A quick setting on the Slice screen, and the engine settings it changes.
    enum class Quick(val keys: Set<String>) {
        LAYER_HEIGHT(setOf("layer_height")),
        WALLS(setOf("wall_loops")),
        SUPPORTS(setOf("enable_support", "support_type", "support_style", "support_on_build_plate_only")),
    }

    data class Line(val scope: String, val name: String, val key: String, val value: String)

    data class Group(val objectName: String, val lines: List<Line>)

    // The settings of the objects on the chosen plate. A project with one plate has them all on it.
    fun onPlate(settings: List<ObjectSetting>, objectNames: List<String>, plates: Int): List<ObjectSetting> =
        if (plates <= 1) settings else settings.filter { it.objectName in objectNames }

    // One group per object, in the order of the file.
    fun groups(settings: List<ObjectSetting>): List<Group> =
        settings.groupBy { it.objectName }.map { (name, own) -> Group(name, own.map { Line(it.scope, it.name, it.key, it.value) }) }

    // A setting's key in words, for a list that only shows it.
    fun words(key: String): String = key.replace('_', ' ').trim()

    // The objects that keep their own value for a quick setting, whatever the Slice screen says.
    // A height range or a modifier changes only a part of the object, and counts too.
    fun keptQuick(settings: List<ObjectSetting>): List<Pair<String, List<Quick>>> =
        settings.groupBy { it.objectName }
            .map { (name, own) -> name to Quick.entries.filter { q -> own.any { it.key in q.keys } } }
            .filter { it.second.isNotEmpty() }
}
