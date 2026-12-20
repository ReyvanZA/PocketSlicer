package io.github.reyvanza.pocketslicer.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class ViewToolTest {
    @Test
    fun aModelOpensInLookMode() = assertEquals(ViewTool.LOOK, ViewTool.DEFAULT)
}
