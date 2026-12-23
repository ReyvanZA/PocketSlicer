package io.github.reyvanza.pocketslicer.text

import android.content.Context
import android.content.res.Configuration
import androidx.annotation.PluralsRes
import androidx.annotation.StringRes
import io.github.reyvanza.pocketslicer.R
import java.util.Locale
import java.util.ServiceLoader

/**
 * The app's own sentences for code that is not a screen: messages of the model, printer, profile and
 * service classes. Screens use stringResource. A sentence is made in the language of the moment it is
 * asked for. Numbers go in as text that is already formatted, because settings and G-code use a
 * decimal point in every language.
 */
object Texts {
    interface Source {
        fun text(@StringRes id: Int, args: Array<out Any?>): String
        fun english(@StringRes id: Int): String
        fun plural(@PluralsRes id: Int, count: Int, args: Array<out Any?>): String
        fun asset(path: String): String
    }

    @Volatile private var installed: Source? = null

    // Unit tests have no Android resources. They bring a source that reads strings.xml.
    private val withoutAndroid: Source? by lazy { ServiceLoader.load(Source::class.java, Source::class.java.classLoader).firstOrNull() }

    fun install(context: Context) {
        installed = AndroidSource(context.applicationContext ?: context)
    }

    /** For unit tests: another language, or null for the one they start with. */
    internal fun use(source: Source?) {
        installed = source
    }

    fun of(@StringRes id: Int, vararg args: Any?): String = source().text(id, args)

    fun plural(@PluralsRes id: Int, count: Int, vararg args: Any?): String = source().plural(id, count, args)

    /** The English text whatever the app's language, to search in. */
    fun english(@StringRes id: Int): String = source().english(id)

    /** The language of the texts, which is English on a phone whose language the app does not have. */
    fun language(): Locale {
        // "de" or "zh-rCN", the name of the values folder that the texts come from.
        val folder = of(R.string.engine_texts_table).ifEmpty { "en" }
        return Locale.forLanguageTag(folder.replace("-r", "-"))
    }

    internal fun asset(path: String): String = source().asset(path)

    private fun source(): Source = installed ?: withoutAndroid ?: error("Texts.install was not called")

    private class AndroidSource(private val context: Context) : Source {
        override fun text(id: Int, args: Array<out Any?>): String =
            if (args.isEmpty()) context.getString(id) else context.getString(id, *args)

        private val inEnglish by lazy {
            context.createConfigurationContext(Configuration(context.resources.configuration).apply { setLocale(Locale.ENGLISH) })
        }

        override fun english(id: Int): String = inEnglish.getString(id)

        override fun plural(id: Int, count: Int, args: Array<out Any?>): String =
            context.resources.getQuantityString(id, count, *args)

        override fun asset(path: String): String = context.assets.open(path).use { it.readBytes().decodeToString() }
    }
}
