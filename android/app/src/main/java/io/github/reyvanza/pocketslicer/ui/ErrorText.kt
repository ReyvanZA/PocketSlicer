package io.github.reyvanza.pocketslicer.ui

/** Engine messages for the screen. No Android types: unit-tested on the JVM. */
object ErrorText {
    // A path ending in a file name with a known extension may hold spaces ("/storage/emulated/0/My Models/x.3mf").
    private val APP_PATH = Regex(
        """/(?:data|storage|sdcard|mnt)/(?:[^/\n]*/(?!(?:data|storage|sdcard|mnt)/))*([^/\n]*\.(?:stl|3mf|gcode|gco|ini|json|png|part))\b|/(?:data|storage|sdcard|mnt)/[^\s"',;:)]*/([^/\s"',;:)]+)""",
    )

    /** [text] with the app's private paths cut down to the file's name ("No settings found in /data/user/0/.../source.3mf" -> "... in source.3mf"). */
    fun clean(text: String): String = APP_PATH.replace(text) { it.groupValues[1].ifEmpty { it.groupValues[2] } }
}
