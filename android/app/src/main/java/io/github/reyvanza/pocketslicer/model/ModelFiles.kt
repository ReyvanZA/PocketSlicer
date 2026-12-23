package io.github.reyvanza.pocketslicer.model

import io.github.reyvanza.pocketslicer.R
import io.github.reyvanza.pocketslicer.text.Texts
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

enum class ModelType(val extension: String, private val alsoNamed: List<String> = emptyList()) {
    STL("stl"), THREE_MF("3mf"), OBJ("obj"),

    /** A CAD file, which the engine makes into a mesh when it reads it. That can take minutes. */
    STEP("step", listOf("stp")),

    /** A calibration print, which the app describes to the engine itself. Never a file that is opened. */
    CALIBRATION(CalibrationPrint.FILE_EXTENSION);

    /** A kind of file that can be opened, shared or downloaded. */
    val opened: Boolean get() = this != CALIBRATION

    /** Every ending a file of this kind goes by, in lower case. */
    val extensions: List<String> get() = listOf(extension) + alsoNamed
}

object ModelFiles {
    fun clearOldModels(dir: java.io.File, keep: java.io.File) {
        dir.listFiles()?.forEach { if (it != keep && it.isFile && it.name.startsWith("model.") && !it.name.endsWith(".part")) it.delete() }
    }

    val PICKER_MIME_TYPES = arrayOf(
        "model/stl",
        "model/x.stl-binary",
        "model/x.stl-ascii",
        "application/sla",
        "application/vnd.ms-pki.stl",
        "model/3mf",
        "application/vnd.ms-package.3dmanufacturing-3dmodel+xml",
        "model/obj",
        "application/x-tgif",
        "model/step",
        "application/step",
        "application/p21",
        "application/octet-stream",
    )

    val NOT_A_MODEL get() = Texts.of(R.string.model_not_a_model)

    /** How every STEP file starts (ISO 10303-21), after a byte order mark and white space. */
    const val STEP_SIGNATURE = "ISO-10303-21;"

    const val HEADER_BYTES = 84

    fun readHeader(input: InputStream): ByteArray {
        val header = ByteArray(HEADER_BYTES)
        var filled = 0
        while (filled < header.size) {
            val n = input.read(header, filled, header.size - filled)
            if (n < 0) break
            filled += n
        }
        return header.copyOf(filled)
    }

    fun detect(displayName: String?, header: ByteArray, fileSize: Long): ModelType? {
        val ext = displayName?.substringAfterLast('.', "")?.lowercase()
        val isZip = header.size >= 4 && header[0] == 'P'.code.toByte() && header[1] == 'K'.code.toByte() &&
            header[2] == 3.toByte() && header[3] == 4.toByte()
        if (isZip) return if (ext == null || ext == "3mf" || ext.isEmpty()) ModelType.THREE_MF else null
        // A STEP file is told by its first line alone, whatever it is named: no other model starts so.
        if (String(header, Charsets.ISO_8859_1).removePrefix(BYTE_ORDER_MARK).trimStart(' ', '\t', '\r', '\n').startsWith(STEP_SIGNATURE)) {
            return ModelType.STEP
        }
        if (looksLikeBinaryStl(header, fileSize)) return ModelType.STL
        if (String(header, Charsets.ISO_8859_1).trimStart().startsWith("solid", ignoreCase = true)) return ModelType.STL
        if (ext == "stl" && header.size >= HEADER_BYTES) return ModelType.STL
        if ((ext == "obj" || ext.isNullOrEmpty()) && looksLikeObj(header, named = ext == "obj")) return ModelType.OBJ
        return null
    }

    // Every statement of the OBJ format. The engine reads the first two lines of them and skips the rest.
    private val OBJ_KEYWORDS = setOf(
        "v", "vn", "vt", "vp", "f", "o", "g", "s", "l", "p", "mtllib", "usemtl",
        "mg", "maplib", "usemap", "bevel", "c_interp", "d_interp", "lod", "shadow_obj", "trace_obj", "ctech", "stech",
        "cstype", "deg", "bmat", "step", "curv", "curv2", "surf", "parm", "trim", "hole", "scrv", "sp", "end", "con", "call", "csh",
    )
    private const val BYTE_ORDER_MARK = "\u00EF\u00BB\u00BF"

    /**
     * An OBJ is plain text with no signature, so it is told by its lines: each one in the first
     * bytes must be empty, a comment, or start with an OBJ keyword. A file named .obj passes on
     * that alone (its first bytes can be all comments); without the name, at least one line must
     * start with a keyword, so that other text is not taken for a model.
     */
    private fun looksLikeObj(header: ByteArray, named: Boolean): Boolean {
        val text = String(header, Charsets.ISO_8859_1).removePrefix(BYTE_ORDER_MARK)
        if (text.any { (it.code < 0x20 && it != '\t' && it != '\n' && it != '\r') || it.code == 0x7F }) return false
        val lines = text.split('\n', '\r')
        val cutShort = header.size >= HEADER_BYTES
        var statements = 0
        var comments = 0
        for ((index, raw) in lines.withIndex()) {
            val line = raw.trim(' ', '\t')
            if (line.isEmpty()) continue
            if (line.startsWith('#')) {
                comments++
                continue
            }
            val word = line.takeWhile { it != ' ' && it != '\t' }
            val cutInTheWord = cutShort && index == lines.lastIndex && word.length == line.length
            when {
                word in OBJ_KEYWORDS -> statements++
                cutInTheWord && OBJ_KEYWORDS.any { it.startsWith(word) } -> Unit
                else -> return false
            }
        }
        return statements > 0 || (named && comments > 0)
    }

    private fun looksLikeBinaryStl(header: ByteArray, fileSize: Long): Boolean {
        if (header.size < HEADER_BYTES || fileSize < HEADER_BYTES) return false
        val count = (header[80].toLong() and 0xFF) or ((header[81].toLong() and 0xFF) shl 8) or
            ((header[82].toLong() and 0xFF) shl 16) or ((header[83].toLong() and 0xFF) shl 24)
        return count > 0 && fileSize >= HEADER_BYTES + 50 * count
    }

    fun baseName(displayName: String?): String {
        val name = displayName.orEmpty().substringAfterLast('/').substringAfterLast('\\')
        val stem = if ('.' in name.drop(1)) name.substringBeforeLast('.') else name
        val cleaned = stem.map { c -> if (c.code < 0x20 || c in "<>:\"/\\|?*") '_' else c }
            .joinToString("").trim().trimStart('.')
        return cleaned.take(100).ifEmpty { "model" }
    }

    fun resultName(displayName: String?, filamentType: String, layerHeight: Double, printTimeS: Double): String {
        val parts = mutableListOf(baseName(displayName))
        filamentType.trim().map { c -> if (c.isLetterOrDigit() || c == '-' || c == '+') c else '_' }.joinToString("")
            .trim('_').take(20).takeIf { it.isNotEmpty() }?.let { parts += it }
        if (layerHeight.isFinite() && layerHeight > 0) {
            val text = java.math.BigDecimal(layerHeight).setScale(3, java.math.RoundingMode.HALF_UP).stripTrailingZeros().toPlainString()
            parts += "${text}mm"
        }
        if (printTimeS.isFinite() && printTimeS >= 0) {
            val minutes = Math.round(printTimeS / 60.0)
            parts += if (minutes >= 60) "${minutes / 60}h${minutes % 60}m" else "${maxOf(minutes, 1)}m"
        }
        return parts.joinToString("_") + ".gcode"
    }

    fun gcodeName(displayName: String?): String = baseName(displayName) + ".gcode"

    fun copyAtomically(input: InputStream, target: File, maxBytes: Long = MAX_MODEL_BYTES): Long {
        target.parentFile?.mkdirs()
        val tmp = File(target.path + ".part")
        var total = 0L
        try {
            tmp.outputStream().use { out -> total = copyLimited(input, out, maxBytes) }
            if (!tmp.renameTo(target)) throw IOException(Texts.of(R.string.file_not_written, target))
        } finally {
            tmp.delete()
        }
        return total
    }

    private fun copyLimited(input: InputStream, out: OutputStream, maxBytes: Long): Long {
        val buf = ByteArray(64 * 1024)
        var total = 0L
        while (true) {
            val n = input.read(buf)
            if (n < 0) return total
            total += n
            if (total > maxBytes) throw IOException(Texts.of(R.string.file_too_large, maxBytes / (1024 * 1024)))
            out.write(buf, 0, n)
        }
    }

    const val MAX_MODEL_BYTES = 512L * 1024 * 1024

    fun plateThumbnail(file: File, plateIndex: Int, maxBytes: Long = MAX_THUMBNAIL_BYTES): ByteArray? = try {
        java.util.zip.ZipFile(file).use { zip ->
            val entry = zip.getEntry("Metadata/plate_${plateIndex + 1}.png") ?: return null
            if (entry.isDirectory || entry.size > maxBytes) return null
            zip.getInputStream(entry).use { input ->
                val out = java.io.ByteArrayOutputStream()
                copyLimited(input, out, maxBytes)
                out.toByteArray()
            }
        }
    } catch (e: Exception) {
        null
    }

    const val MAX_THUMBNAIL_BYTES = 2L * 1024 * 1024
}
