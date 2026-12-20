package io.github.reyvanza.pocketslicer.engine

import kotlin.math.abs

sealed interface ModelEdit {
    val objectIndex: Int
    val copy: Int

    data class LayOnFace(override val objectIndex: Int, override val copy: Int, val nx: Double, val ny: Double, val nz: Double) : ModelEdit

    data class Rotate(override val objectIndex: Int, override val copy: Int, val degrees: Double) : ModelEdit

    data class Move(override val objectIndex: Int, override val copy: Int, val dx: Double, val dy: Double) : ModelEdit

    companion object {
        const val MAX_EDITS = 200

        fun encode(edits: List<ModelEdit>): String = edits.joinToString(";") { e ->
            when (e) {
                is LayOnFace -> "f,${e.objectIndex},${e.copy},${num(e.nx)},${num(e.ny)},${num(e.nz)}"
                is Rotate -> "r,${e.objectIndex},${e.copy},${num(e.degrees)}"
                is Move -> "m,${e.objectIndex},${e.copy},${num(e.dx)},${num(e.dy)}"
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
    if (size >= ModelEdit.MAX_EDITS) return this
    return append(edit)
}

private fun List<ModelEdit>.append(edit: ModelEdit): List<ModelEdit> = ArrayList<ModelEdit>(size + 1).also { it.addAll(this); it.add(edit) }
