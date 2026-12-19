package io.github.reyvanza.pocketslicer.engine

import kotlin.math.abs

/**
 * One change the user made to one copy of an object in the 3D view, in the
 * bed's coordinates (mm, Z up). [objectIndex] counts the plate's objects as the
 * engine lists them; [copy] counts that object's copies on the plate from 0.
 * Applied in order, after the other model tools (Engine::lay_on_face and the
 * like), so each was made on what the ones before it left.
 */
sealed interface ModelEdit {
    val objectIndex: Int
    val copy: Int

    /** Turns the copy so the face with this outward normal lies on the bed. */
    data class LayOnFace(override val objectIndex: Int, override val copy: Int, val nx: Double, val ny: Double, val nz: Double) : ModelEdit

    /** Turns the copy about the vertical through its middle, counter-clockwise seen from above. */
    data class Rotate(override val objectIndex: Int, override val copy: Int, val degrees: Double) : ModelEdit

    /** Moves the copy along the bed. */
    data class Move(override val objectIndex: Int, override val copy: Int, val dx: Double, val dy: Double) : ModelEdit

    companion object {
        /** The most edits kept; older ones are merged away or the new one is refused (see [withEdit]). */
        const val MAX_EDITS = 200

        /**
         * The engine's text for [edits] (see bridge::place_model): ';' between
         * edits, ',' between fields. Numbers are plain decimals, never with a
         * locale's separators.
         */
        fun encode(edits: List<ModelEdit>): String = edits.joinToString(";") { e ->
            when (e) {
                is LayOnFace -> "f,${e.objectIndex},${e.copy},${num(e.nx)},${num(e.ny)},${num(e.nz)}"
                is Rotate -> "r,${e.objectIndex},${e.copy},${num(e.degrees)}"
                is Move -> "m,${e.objectIndex},${e.copy},${num(e.dx)},${num(e.dy)}"
            }
        }

        /** Reads what [encode] wrote; anything malformed gives an empty list. */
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

        /** Whether [e] has finite numbers and a non-negative object and copy. */
        fun valid(e: ModelEdit): Boolean = e.objectIndex >= 0 && e.copy >= 0 && when (e) {
            is LayOnFace -> e.nx.isFinite() && e.ny.isFinite() && e.nz.isFinite() && abs(e.nx) + abs(e.ny) + abs(e.nz) > 1e-9
            is Rotate -> e.degrees.isFinite()
            is Move -> e.dx.isFinite() && e.dy.isFinite()
        }

        /** Shortest decimal text of [v]; no exponent, so the engine's parser reads it. */
        private fun num(v: Double): String = java.math.BigDecimal(v).round(java.math.MathContext(9)).stripTrailingZeros().toPlainString()
    }
}

/**
 * The edit list with [edit] added. A move or turn right after one of the same
 * kind on the same copy is folded into it, so nudging does not grow the list;
 * a list at [ModelEdit.MAX_EDITS] refuses more (unchanged).
 */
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
