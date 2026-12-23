package io.github.reyvanza.pocketslicer.printer

import io.github.reyvanza.pocketslicer.R
import io.github.reyvanza.pocketslicer.text.Texts
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.IOException

class PrinterStore(private val file: File, private val box: SecretBox? = null) {

    @Synchronized fun load(): PrinterConfig? {
        if (!file.isFile) return null
        return try {
            val json = JSONObject(file.readText())
            val address = PrinterAddress.parseStored(json.optString(ADDRESS)) ?: return null
            val cam = json.optJSONObject(WEBCAM)
            val legacy = json.optString(API_KEY)
            val sealed = json.optString(SEALED_KEY)
            val key = when {
                sealed.isNotEmpty() -> box?.open(sealed).orEmpty()
                else -> legacy
            }
            val config = PrinterConfig(
                address,
                key,
                WebcamConfig(cam?.optBoolean(ENABLED) ?: false, cam?.optString(URL).orEmpty()),
                PrinterType.fromId(json.optString(TYPE)),
            )
            if (box != null && legacy.isNotEmpty() && sealed.isEmpty()) runCatching { save(config) }
            config
        } catch (_: JSONException) {
            null
        } catch (_: IOException) {
            null
        }
    }

    @Synchronized fun save(config: PrinterConfig) {
        file.parentFile?.mkdirs()
        val json = JSONObject().put(ADDRESS, config.address.toString()).put(TYPE, config.type.id)
        if (box == null) {
            json.put(API_KEY, config.apiKey)
        } else if (config.apiKey.isNotEmpty()) {
            val sealed = try {
                box.seal(config.apiKey)
            } catch (e: Exception) {
                throw IOException(Texts.of(R.string.printer_key_not_protected), e)
            }
            json.put(SEALED_KEY, sealed)
        }
        json.put(WEBCAM, JSONObject().put(ENABLED, config.webcam.enabled).put(URL, config.webcam.url))
        val tmp = File(file.path + ".tmp")
        tmp.writeText(json.toString())
        if (!tmp.renameTo(file)) {
            tmp.delete()
            throw IOException(Texts.of(R.string.printer_not_saved))
        }
    }

    @Synchronized fun clear() {
        file.delete()
    }

    private companion object {
        const val ADDRESS = "address"
        const val TYPE = "type"
        const val API_KEY = "apiKey"
        const val SEALED_KEY = "apiKeySealed"
        const val WEBCAM = "webcam"
        const val ENABLED = "enabled"
        const val URL = "url"
    }
}
