package io.github.reyvanza.pocketslicer.ui

import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ToolpathCacheTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun gcode(name: String, text: String = "M83\nG1 X0 Y0 Z0.2\nG1 X10 E1\n") = tmp.newFile(name).apply { writeText(text) }

    @Test
    fun readsEachSliceOnce() {
        val file = gcode("a.gcode")
        val cache = ToolpathCache()
        val first = cache.get(SlicedGcode(file, 1))
        assertTrue(first is ToolpathLoad.Ready)
        assertSame(first, cache.get(SlicedGcode(file, 1)))
    }

    @Test
    fun aNewSliceOfTheSameFileIsReadAgain() {
        val file = gcode("a.gcode")
        val cache = ToolpathCache()
        val first = cache.get(SlicedGcode(file, 1))
        file.writeText("M83\nG1 X0 Y0 Z0.2\nG1 X10 E1\nG1 X20 E1\n")
        val second = cache.get(SlicedGcode(file, 2))
        assertNotSame(first, second)
        assertTrue((second as ToolpathLoad.Ready).gcode.segmentCount == 2)
    }

    @Test
    fun keepOnlyForgetsOtherSlices() {
        val file = gcode("a.gcode")
        val cache = ToolpathCache()
        val first = cache.get(SlicedGcode(file, 1))
        cache.keepOnly(SlicedGcode(file, 1))
        assertSame(first, cache.get(SlicedGcode(file, 1)))
        cache.keepOnly(null)
        assertNotSame(first, cache.get(SlicedGcode(file, 1)))
    }

    @Test
    fun aFileThatCannotBeReadIsAFailureNotACrash() {
        val cache = ToolpathCache()
        val missing = java.io.File(tmp.root, "missing.gcode")
        assertTrue(cache.get(SlicedGcode(missing, 1)) is ToolpathLoad.Failed)
    }
}
