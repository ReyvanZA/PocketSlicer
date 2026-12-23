package io.github.reyvanza.pocketslicer.ui

import io.github.reyvanza.pocketslicer.engine.EngineMessage
import io.github.reyvanza.pocketslicer.engine.ObjectSetting
import io.github.reyvanza.pocketslicer.engine.ObjectSummary

object ModelNotices {
    // Whether the closed model card carries its mark: something was left out or went wrong. A note
    // that only tells what is used, such as a project's own object settings, does not.
    fun needAttention(notices: List<EngineMessage>): Boolean = notices.any { it.severity != EngineMessage.Severity.INFO }

    // Whether the model could not be read at all. With nothing to see in the 3D view the reason must
    // not wait for a tap, so its card opens by itself. A model that was read keeps its card as it
    // is when a later step fails, such as a refused slice: that error is shown where it happened.
    fun unreadable(wasRead: Boolean, notices: List<EngineMessage>): Boolean =
        !wasRead && notices.any { it.severity == EngineMessage.Severity.ERROR }
}

// The settings that the objects of a project carry themselves, arranged for the model card.
// Objects are told apart by their place in the model, because two of them can have one name.
object ObjectSettings {
    // A quick setting on the Slice screen, and the engine settings it changes.
    enum class Quick(val keys: Set<String>) {
        LAYER_HEIGHT(setOf("layer_height")),
        WALLS(setOf("wall_loops")),
        SUPPORTS(setOf("enable_support", "support_type", "support_style", "support_on_build_plate_only")),
    }

    data class Line(val scope: String, val name: String, val key: String, val value: String)

    data class Group(val objectIndex: Int, val objectName: String, val lines: List<Line>)

    // The settings of the objects on the chosen plate.
    fun onPlate(settings: List<ObjectSetting>, objects: List<ObjectSummary>): List<ObjectSetting> {
        val here = objects.map { it.index }.toSet()
        return settings.filter { it.objectIndex in here }
    }

    // One group per object, in the order of the file.
    fun groups(settings: List<ObjectSetting>): List<Group> =
        settings.groupBy { it.objectIndex }.map { (index, own) ->
            Group(index, own.first().objectName, own.map { Line(it.scope, it.name, it.key, it.value) })
        }

    // A setting's key in words, for a list that only shows it.
    fun words(key: String): String = key.replace('_', ' ').trim()

    // The two ends of a height range, which the engine names "20 to 30 mm". Null for any other name.
    fun rangeEnds(name: String): Pair<String, String>? =
        name.split(" to ").takeIf { it.size == 2 }?.let { (from, to) -> from to to }

    // The objects that keep their own value for a quick setting, whatever the Slice screen says.
    // A height range or a modifier changes only a part of the object, and counts too.
    fun keptQuick(settings: List<ObjectSetting>): List<Pair<String, List<Quick>>> =
        settings.groupBy { it.objectIndex }
            .map { (_, own) -> own.first().objectName to Quick.entries.filter { q -> own.any { it.key in q.keys } } }
            .filter { it.second.isNotEmpty() }
}
