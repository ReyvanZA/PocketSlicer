package io.github.reyvanza.pocketslicer.ui

import io.github.reyvanza.pocketslicer.engine.ModelEdit
import io.github.reyvanza.pocketslicer.engine.ObjectSetting
import io.github.reyvanza.pocketslicer.engine.ObjectSummary

// The settings the person can give one object on the phone, and what each one stands at now:
// the profile with the Slice screen's choices, then what the project's object carries, then what
// was set here, each over the one before.
object ObjectEdits {
    data class Values(val layerHeight: Double, val walls: Int, val infill: Double, val supports: SupportChoice)

    val INFILL_CHOICES = listOf(0.0, 5.0, 10.0, 15.0, 20.0, 30.0, 50.0, 100.0)

    fun current(
        basics: ProfileBasics,
        quick: QuickSettings,
        own: List<ObjectSetting>,
        objects: List<ObjectSummary>,
        plateObject: Int,
        edits: List<ModelEdit>,
    ): Values {
        var layer = quick.layerHeight(basics)
        var walls = quick.walls(basics)
        var infill = basics.infill
        var support = quick.support(basics)
        val model = objects.getOrNull(plateObject)?.index
        var tree = support == SupportChoice.TREE
        var on = support != SupportChoice.OFF
        for (line in own) {
            if (line.objectIndex != model || line.scope != ObjectSetting.OBJECT) continue
            when (line.key) {
                "layer_height" -> line.value.toDoubleOrNull()?.takeIf { it > 0 }?.let { layer = it }
                "wall_loops" -> line.value.toIntOrNull()?.let { walls = it }
                "sparse_infill_density" -> line.value.removeSuffix("%").toDoubleOrNull()?.let { infill = it }
                "enable_support" -> on = line.value == "1" || line.value.equals("true", ignoreCase = true)
                "support_type" -> tree = line.value.startsWith("tree")
            }
        }
        support = if (!on) SupportChoice.OFF else if (tree) SupportChoice.TREE else SupportChoice.NORMAL
        for (e in edits) {
            if (e !is ModelEdit.SetObject || e.objectIndex != plateObject) continue
            when (e.knob) {
                ModelEdit.Knob.LAYER_HEIGHT -> layer = e.value
                ModelEdit.Knob.WALLS -> walls = e.value.toInt()
                ModelEdit.Knob.INFILL -> infill = e.value
                ModelEdit.Knob.SUPPORTS -> support = SupportChoice.entries[e.value.toInt()]
            }
        }
        return Values(layer, walls, infill, support)
    }

    // The edits that turn `from` into `to`, one for each setting that differs.
    fun changes(plateObject: Int, from: Values, to: Values): List<ModelEdit> = buildList {
        if (!QuickSettings.same(from.layerHeight, to.layerHeight)) add(ModelEdit.SetObject(plateObject, ModelEdit.Knob.LAYER_HEIGHT, to.layerHeight))
        if (from.walls != to.walls) add(ModelEdit.SetObject(plateObject, ModelEdit.Knob.WALLS, to.walls.toDouble()))
        if (!QuickSettings.same(from.infill, to.infill)) add(ModelEdit.SetObject(plateObject, ModelEdit.Knob.INFILL, to.infill))
        if (from.supports != to.supports) add(ModelEdit.SetObject(plateObject, ModelEdit.Knob.SUPPORTS, to.supports.ordinal.toDouble()))
    }

    // The objects whose settings were set here, by their place on the plate.
    fun edited(edits: List<ModelEdit>): Set<Int> = edits.filterIsInstance<ModelEdit.SetObject>().map { it.objectIndex }.toSet()
}
