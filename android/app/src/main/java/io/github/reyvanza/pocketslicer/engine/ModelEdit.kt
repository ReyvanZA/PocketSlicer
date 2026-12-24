package io.github.reyvanza.pocketslicer.engine

import kotlin.math.abs

sealed interface ModelEdit {
    val objectIndex: Int
    val copy: Int

    data class LayOnFace(override val objectIndex: Int, override val copy: Int, val nx: Double, val ny: Double, val nz: Double) : ModelEdit

    data class Rotate(override val objectIndex: Int, override val copy: Int, val degrees: Double) : ModelEdit

    data class Move(override val objectIndex: Int, override val copy: Int, val dx: Double, val dy: Double) : ModelEdit

    // One more copy of this one, put in a free place; it becomes the last copy of its object on the plate.
    data class Duplicate(override val objectIndex: Int, override val copy: Int) : ModelEdit

    // Takes this copy away; an object keeps at least one copy.
    data class Remove(override val objectIndex: Int, override val copy: Int) : ModelEdit

    // Places every copy on the plate apart from the others, as OrcaSlicer's Arrange does.
    data object Arrange : ModelEdit {
        override val objectIndex = 0
        override val copy = 0
    }

    // A setting that the person gives one object (all of its copies), over the profile and over what a
    // project's object carries. The engine reads the value in the unit of its knob.
    data class SetObject(override val objectIndex: Int, val knob: Knob, val value: Double) : ModelEdit {
        override val copy: Int get() = 0
    }

    enum class Knob(val id: Int, val min: Double, val max: Double, val whole: Boolean) {
        LAYER_HEIGHT(1, 0.01, 10.0, false),
        WALLS(2, 0.0, 50.0, true),
        INFILL(3, 0.0, 100.0, false),
        SUPPORTS(4, 0.0, 2.0, true),
    }

    // These can fail for lack of room on the plate, which the other edits cannot.
    val needsRoom: Boolean get() = this is Duplicate || this is Arrange

    companion object {
        const val MAX_EDITS = 200
        const val MAX_COPIES = 64

        fun encode(edits: List<ModelEdit>): String = edits.joinToString(";") { e ->
            when (e) {
                is LayOnFace -> "f,${e.objectIndex},${e.copy},${num(e.nx)},${num(e.ny)},${num(e.nz)}"
                is Rotate -> "r,${e.objectIndex},${e.copy},${num(e.degrees)}"
                is Move -> "m,${e.objectIndex},${e.copy},${num(e.dx)},${num(e.dy)}"
                is Duplicate -> "d,${e.objectIndex},${e.copy}"
                is Remove -> "x,${e.objectIndex},${e.copy}"
                Arrange -> "a,0,0"
                is SetObject -> "s,${e.objectIndex},0,${e.knob.id},${num(e.value)}"
            }
        }

        fun decode(text: String): List<ModelEdit> {
            if (text.isEmpty()) return emptyList()
            return try {
                text.split(';').map { part ->
                    val f = part.split(',')
                    val o = f[1].toInt()
                    val c = f[2].toInt()
                    require(o >= 0 && c >= 0)
                    val v = f.drop(3).map { it.toDouble().also { d -> require(d.isFinite()) } }
                    when (f[0]) {
                        "f" -> { require(v.size == 3); LayOnFace(o, c, v[0], v[1], v[2]) }
                        "r" -> { require(v.size == 1); Rotate(o, c, v[0]) }
                        "m" -> { require(v.size == 2); Move(o, c, v[0], v[1]) }
                        "d" -> { require(v.isEmpty()); Duplicate(o, c) }
                        "x" -> { require(v.isEmpty()); Remove(o, c) }
                        "a" -> { require(v.isEmpty() && o == 0 && c == 0); Arrange }
                        "s" -> {
                            require(v.size == 2 && c == 0)
                            SetObject(o, Knob.entries.first { it.id.toDouble() == v[0] }, v[1])
                        }
                        else -> throw IllegalArgumentException("Unknown edit")
                    }
                }
            } catch (e: Exception) {
                emptyList()
            }
        }

        fun valid(e: ModelEdit): Boolean = e.objectIndex >= 0 && e.copy >= 0 && when (e) {
            is LayOnFace -> e.nx.isFinite() && e.ny.isFinite() && e.nz.isFinite() && abs(e.nx) + abs(e.ny) + abs(e.nz) > 1e-9
            is Rotate -> e.degrees.isFinite()
            is Move -> e.dx.isFinite() && e.dy.isFinite()
            is Duplicate, is Remove, Arrange -> true
            is SetObject -> e.copy == 0 && e.value.isFinite() && e.value in e.knob.min..e.knob.max && (!e.knob.whole || e.value == Math.floor(e.value))
        }

        private fun num(v: Double): String = java.math.BigDecimal(v).round(java.math.MathContext(9)).stripTrailingZeros().toPlainString()
    }
}

fun List<ModelEdit>.withEdit(edit: ModelEdit): List<ModelEdit> {
    if (!ModelEdit.valid(edit)) return this
    val last = lastOrNull()
    if (last != null && last.objectIndex == edit.objectIndex && last.copy == edit.copy) {
        if (last is ModelEdit.Move && edit is ModelEdit.Move) return dropLast(1).append(ModelEdit.Move(edit.objectIndex, edit.copy, last.dx + edit.dx, last.dy + edit.dy))
        if (last is ModelEdit.Rotate && edit is ModelEdit.Rotate) return dropLast(1).append(ModelEdit.Rotate(edit.objectIndex, edit.copy, last.degrees + edit.degrees))
    }
    if (last == ModelEdit.Arrange && edit == ModelEdit.Arrange) return this
    if (edit is ModelEdit.SetObject) {
        val same = filter { it is ModelEdit.SetObject && it.objectIndex == edit.objectIndex && it.knob == edit.knob }
        if (same.isNotEmpty()) {
            if (same.last() == edit) return this
            return filter { it !in same }.append(edit)
        }
    }
    if (size >= ModelEdit.MAX_EDITS) return this
    return append(edit)
}

private fun List<ModelEdit>.append(edit: ModelEdit): List<ModelEdit> = ArrayList<ModelEdit>(size + 1).also { it.addAll(this); it.add(edit) }
