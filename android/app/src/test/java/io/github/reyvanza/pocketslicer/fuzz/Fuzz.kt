package io.github.reyvanza.pocketslicer.fuzz

import java.util.Random

/**
 * Shared bits of the fuzz tests: a seeded random source and byte/text mutators.
 *
 * The tests are deterministic: every run uses the same seed, so a failure in CI
 * reproduces on a laptop. Set FUZZ_SEED to explore other inputs and
 * FUZZ_ITERATIONS to run longer (the default keeps the unit tests quick).
 * A failing input is printed escaped, ready to paste into a regression test.
 */
object Fuzz {
    val seed: Long = System.getenv("FUZZ_SEED")?.toLongOrNull() ?: 20261219L
    val iterations: Int = System.getenv("FUZZ_ITERATIONS")?.toIntOrNull()?.coerceAtLeast(1) ?: 2000

    /** A random source of its own per test, so adding a test does not change the others' inputs. */
    fun random(name: String): Random = Random(seed xor name.hashCode().toLong())

    /** Runs [body] [iterations] times; on a failure, says which input broke it and the seed. */
    fun <T> repeat(name: String, input: (Random) -> T, describe: (T) -> String = { it.toString() }, body: (T) -> Unit) {
        val rnd = random(name)
        for (i in 0 until iterations) {
            val value = input(rnd)
            try {
                body(value)
            } catch (e: Throwable) {
                throw AssertionError(
                    "$name failed on iteration $i (FUZZ_SEED=$seed): ${e.javaClass.simpleName}: ${e.message}\ninput: ${escape(describe(value))}",
                    e,
                )
            }
        }
    }

    fun escape(text: String, max: Int = 600): String {
        val sb = StringBuilder()
        for (c in text) {
            when {
                c == '\n' -> sb.append("\\n")
                c == '\r' -> sb.append("\\r")
                c == '"' || c == '\\' -> sb.append('\\').append(c)
                c.code < 0x20 || c.code > 0x7e -> sb.append("\\u%04x".format(c.code))
                else -> sb.append(c)
            }
            if (sb.length > max) return sb.append("...").toString()
        }
        return sb.toString()
    }

    fun hex(bytes: ByteArray, max: Int = 200): String =
        bytes.take(max).joinToString("") { "%02x".format(it) } + if (bytes.size > max) "...(${bytes.size} bytes)" else ""

    /** [seedBytes] with a few random edits: bit flips, byte replacements, cuts, inserts, repeats and truncation. */
    fun mutate(rnd: Random, seedBytes: ByteArray, maxEdits: Int = 8): ByteArray {
        var b = seedBytes.copyOf()
        repeat(1 + rnd.nextInt(maxEdits)) {
            if (b.isEmpty()) {
                b = ByteArray(1 + rnd.nextInt(16)).also(rnd::nextBytes)
                return@repeat
            }
            val at = rnd.nextInt(b.size)
            when (rnd.nextInt(8)) {
                0 -> b[at] = (b[at].toInt() xor (1 shl rnd.nextInt(8))).toByte()
                1 -> b[at] = rnd.nextInt(256).toByte()
                2 -> b = b.copyOfRange(0, at) // truncate
                3 -> { // delete a run
                    val end = minOf(b.size, at + 1 + rnd.nextInt(32))
                    b = b.copyOfRange(0, at) + b.copyOfRange(end, b.size)
                }
                4 -> b = b.copyOfRange(0, at) + ByteArray(1 + rnd.nextInt(16)).also(rnd::nextBytes) + b.copyOfRange(at, b.size)
                5 -> { // repeat a run
                    val end = minOf(b.size, at + 1 + rnd.nextInt(64))
                    b = b.copyOfRange(0, end) + b.copyOfRange(at, b.size)
                }
                6 -> { // interesting values at a 4-byte slot: 0, -1, max int, huge float exponents
                    val v = intArrayOf(0, -1, Int.MAX_VALUE, Int.MIN_VALUE, 0x7f800000, 0x7fc00000, 0x7f7fffff, 0x00800000)[rnd.nextInt(8)]
                    for (k in 0 until 4) if (at + k < b.size) b[at + k] = (v ushr (8 * k)).toByte()
                }
                else -> b = b.copyOfRange(0, at) + b.copyOfRange(minOf(b.size, at + 1), b.size)
            }
        }
        return b
    }

    fun mutate(rnd: Random, seedText: String, maxEdits: Int = 8): String =
        String(mutate(rnd, seedText.toByteArray(Charsets.ISO_8859_1), maxEdits), Charsets.ISO_8859_1)

    /** A random string drawn from [alphabet]. */
    fun text(rnd: Random, alphabet: String, maxLength: Int): String =
        String(CharArray(rnd.nextInt(maxLength + 1)) { alphabet[rnd.nextInt(alphabet.length)] })

    fun bytes(rnd: Random, maxLength: Int): ByteArray = ByteArray(rnd.nextInt(maxLength + 1)).also(rnd::nextBytes)
}
