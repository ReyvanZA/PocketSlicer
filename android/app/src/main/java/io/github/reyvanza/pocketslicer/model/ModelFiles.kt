package io.github.reyvanza.pocketslicer.model

import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

enum class ModelType(val extension: String) { STL("stl"), THREE_MF("3mf") }

/** Recognising models and naming files. No Android types, so it is unit-tested on the JVM. */
object ModelFiles {
    /**
     * Removes the other imported models in [dir], and only those: a download in
     * progress (download.tmp, its .part) or another file there is left alone.
     */
    fun clearOldModels(dir: java.io.File, keep: java.io.File) {
        dir.listFiles()?.forEach { if (it != keep && it.isFile && it.name.startsWith("model.") && !it.name.endsWith(".part")) it.delete() }
    }

    /**
     * MIME types the file picker shows, and that "Open with" and the share sheet
     * accept (AndroidManifest.xml lists the same ones). Phones and file
     * providers label STL and 3MF files in all of these ways. Many have no
     * label at all and report application/octet-stream, so that type stays
     * in: without it those files could not be picked. It also lets through
     * other unlabelled binaries, and [detect] turns those away.
     */
    val PICKER_MIME_TYPES = arrayOf(
        "model/stl",
        "model/x.stl-binary",
        "model/x.stl-ascii",
        "application/sla",
        "application/vnd.ms-pki.stl",
        "model/3mf",
        "application/vnd.ms-package.3dmanufacturing-3dmodel+xml",
        "application/octet-stream",
    )

    /** Bytes [detect] needs from the start of the file. */
    const val HEADER_BYTES = 84

    /** Up to [HEADER_BYTES] from the start of [input]; fewer only for a shorter file. */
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

    /**
     * The model type from the file's first bytes, or from its name when the
     * bytes allow either. Other apps often label STL and 3MF files
     * application/octet-stream, so the MIME type is not trusted.
     */
    fun detect(displayName: String?, header: ByteArray, fileSize: Long): ModelType? {
        val ext = displayName?.substringAfterLast('.', "")?.lowercase()
        val isZip = header.size >= 4 && header[0] == 'P'.code.toByte() && header[1] == 'K'.code.toByte() &&
            header[2] == 3.toByte() && header[3] == 4.toByte()
        if (isZip) return if (ext == null || ext == "3mf" || ext.isEmpty()) ModelType.THREE_MF else null
        if (looksLikeBinaryStl(header, fileSize)) return ModelType.STL
        // ASCII STL. Only "solid" is checked: a long name can push the first
        // "facet" past the header. A binary STL may also start with "solid",
        // which is why the binary check comes first.
        if (String(header, Charsets.ISO_8859_1).trimStart().startsWith("solid", ignoreCase = true)) return ModelType.STL
        // A binary STL whose size we could not learn or that does not add up:
        // trust the name, and let the engine say if it cannot read the mesh.
        if (ext == "stl" && header.size >= HEADER_BYTES) return ModelType.STL
        return null
    }

    /**
     * 80-byte header, a little-endian triangle count, 50 bytes per triangle.
     * Some exporters add bytes at the end, so the file may be longer.
     */
    private fun looksLikeBinaryStl(header: ByteArray, fileSize: Long): Boolean {
        if (header.size < HEADER_BYTES || fileSize < HEADER_BYTES) return false
        val count = (header[80].toLong() and 0xFF) or ((header[81].toLong() and 0xFF) shl 8) or
            ((header[82].toLong() and 0xFF) shl 16) or ((header[83].toLong() and 0xFF) shl 24)
        return count > 0 && fileSize >= HEADER_BYTES + 50 * count
    }

    /**
     * A display name without its extension, safe as a file name: path
     * separators, control characters and characters FAT/Windows refuse become
     * "_". Never empty.
     */
    fun baseName(displayName: String?): String {
        val name = displayName.orEmpty().substringAfterLast('/').substringAfterLast('\\')
        val stem = if ('.' in name.drop(1)) name.substringBeforeLast('.') else name
        val cleaned = stem.map { c -> if (c.code < 0x20 || c in "<>:\"/\\|?*") '_' else c }
            .joinToString("").trim().trimStart('.')
        return cleaned.take(100).ifEmpty { "model" }
    }

    /**
     * The finished G-code's name, as the desktop's file name format does it:
     * model, filament type, layer height and print time, e.g.
     * "bracket_PLA_0.2mm_1h23m.gcode". Unknown parts are left out.
     */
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

    /** Suggested name for the G-code of a model. */
    fun gcodeName(displayName: String?): String = baseName(displayName) + ".gcode"

    /**
     * Copies [input] to [target] through a temporary file, so [target] only
     * ever holds a complete copy. Stops with an IOException past [maxBytes].
     */
    fun copyAtomically(input: InputStream, target: File, maxBytes: Long = MAX_MODEL_BYTES): Long {
        target.parentFile?.mkdirs()
        val tmp = File(target.path + ".part")
        var total = 0L
        try {
            tmp.outputStream().use { out -> total = copyLimited(input, out, maxBytes) }
            if (!tmp.renameTo(target)) throw IOException("Could not write $target")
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
            if (total > maxBytes) throw IOException("The file is larger than ${maxBytes / (1024 * 1024)} MB")
            out.write(buf, 0, n)
        }
    }

    /** Larger models are out of reach of the phone's memory anyway (Phase 8 adds a proper check). */
    const val MAX_MODEL_BYTES = 512L * 1024 * 1024

    /**
     * The picture the desktop saved for plate [plateIndex] (0-based) of a 3MF
     * project, or null when there is none. Read in the app process: the engine
     * never sees it.
     */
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
        null // a broken or odd zip only costs the picture
    }

    const val MAX_THUMBNAIL_BYTES = 2L * 1024 * 1024
}
