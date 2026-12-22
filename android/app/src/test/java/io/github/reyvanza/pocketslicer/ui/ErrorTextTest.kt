package io.github.reyvanza.pocketslicer.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class ErrorTextTest {
    @Test
    fun appPathsBecomeFileNames() {
        assertEquals(
            "No OrcaSlicer settings found in source.3mf",
            ErrorText.clean("No OrcaSlicer settings found in /data/user/0/io.github.reyvanza.pocketslicer/cache/profile-import/source.3mf"),
        )
        assertEquals("Could not read cube.stl.", ErrorText.clean("Could not read /storage/emulated/0/Download/cube.stl."))
        assertEquals("a.stl and b.3mf failed", ErrorText.clean("/data/x/a.stl and /sdcard/y/b.3mf failed"))
    }

    @Test
    fun aPathWithSpacesIsCutToo() {
        assertEquals("Could not read x.3mf.", ErrorText.clean("Could not read /storage/emulated/0/My Models/x.3mf."))
        assertEquals("Could not read my cube.obj.", ErrorText.clean("Could not read /storage/emulated/0/My Models/my cube.obj."))
    }

    @Test
    fun otherTextIsUntouched() {
        assertEquals("The model is empty (0 triangles)", ErrorText.clean("The model is empty (0 triangles)"))
        assertEquals("See https://github.com/data/x for details", ErrorText.clean("See https://github.com/data/x for details"))
    }
}
