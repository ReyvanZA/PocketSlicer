package io.github.reyvanza.pocketslicer.ui

object ErrorText {
    private val APP_PATH = Regex(
        """/(?:data|storage|sdcard|mnt)/(?:[^/\n]*/(?!(?:data|storage|sdcard|mnt)/))*([^/\n]*\.(?:stl|3mf|obj|gcode|gco|ini|json|png|part))\b|/(?:data|storage|sdcard|mnt)/[^\s"',;:)]*/([^/\s"',;:)]+)""",
    )

    fun clean(text: String): String = APP_PATH.replace(text) { it.groupValues[1].ifEmpty { it.groupValues[2] } }
}
