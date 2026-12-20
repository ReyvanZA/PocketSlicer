package io.github.reyvanza.pocketslicer.printer

import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.IOException

/**
 * Keeps the printer connection in [file] (app-private storage, which is not
 * backed up). No Android types, so it is unit-tested on the JVM.
 */
class PrinterStore(private val file: File) {

    /** The saved connection, or null when none is set up or the file is unreadable. */
    @Synchronized fun load(): PrinterConfig? {
        if (!file.isFile) return null
        return try {
            val json = JSONObject(file.readText())
            val address = PrinterAddress.parseStored(json.optString(ADDRESS)) ?: return null
            val cam = json.optJSONObject(WEBCAM)
            PrinterConfig(
                address,
                json.optString(API_KEY),
                WebcamConfig(cam?.optBoolean(ENABLED) ?: false, cam?.optString(URL).orEmpty()),
            )
        } catch (_: JSONException) {
            null
        } catch (_: IOException) {
            null
        }
    }

    @Synchronized fun save(config: PrinterConfig) {
        file.parentFile?.mkdirs()
        val json = JSONObject().put(ADDRESS, config.address.toString()).put(API_KEY, config.apiKey)
            .put(WEBCAM, JSONObject().put(ENABLED, config.webcam.enabled).put(URL, config.webcam.url))
        // Through a temporary file, so a crash never leaves half a file.
        val tmp = File(file.path + ".tmp")
        tmp.writeText(json.toString())
        if (!tmp.renameTo(file)) {
            tmp.delete()
            throw IOException("Could not save the printer settings")
        }
    }

    @Synchronized fun clear() {
        file.delete()
    }

    private companion object {
        const val ADDRESS = "address"
        const val API_KEY = "apiKey"
        const val WEBCAM = "webcam"
        const val ENABLED = "enabled"
        const val URL = "url"
    }
}
