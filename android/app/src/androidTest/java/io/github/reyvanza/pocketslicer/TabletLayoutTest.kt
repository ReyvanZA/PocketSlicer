package io.github.reyvanza.pocketslicer

import android.Manifest
import android.net.Uri
import android.os.Build
import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.test.DeviceConfigurationOverride
import androidx.compose.ui.test.ForcedSize
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.rule.GrantPermissionRule
import io.github.reyvanza.pocketslicer.printer.PrinterAddress
import io.github.reyvanza.pocketslicer.printer.PrinterConfig
import io.github.reyvanza.pocketslicer.printer.PrinterStore
import io.github.reyvanza.pocketslicer.printer.WebcamConfig
import io.github.reyvanza.pocketslicer.ui.Destination
import io.github.reyvanza.pocketslicer.ui.SliceScreen
import io.github.reyvanza.pocketslicer.ui.SliceViewModel
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.net.ServerSocket

/**
 * The front screen at the sizes of a tablet and of a phone on its side, which the test phone does
 * not have: the screen is given a window of that size to lay itself out in.
 */
@RunWith(AndroidJUnit4::class)
class TabletLayoutTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @get:Rule val notifications: GrantPermissionRule =
        if (Build.VERSION.SDK_INT >= 33) GrantPermissionRule.grant(Manifest.permission.POST_NOTIFICATIONS)
        else GrantPermissionRule.grant()

    private val printerFile = File(TestModels.target.filesDir, "printer.json")
    private var savedPrinter: ByteArray? = null
    private lateinit var model: SliceViewModel
    private var destination by mutableStateOf(Destination.PREPARE)
    private var window by mutableStateOf(DpSize(1280.dp, 800.dp))

    @Before fun forgetThePrinter() {
        savedPrinter = printerFile.takeIf { it.isFile }?.readBytes()
        printerFile.delete()
    }

    @After fun restoreThePrinter() {
        savedPrinter?.let { printerFile.writeBytes(it) } ?: printerFile.delete()
    }

    private fun show(width: Int, height: Int) {
        window = DpSize(width.dp, height.dp)
        compose.runOnUiThread { model = ViewModelProvider(compose.activity)[SliceViewModel::class.java] }
        compose.setContent {
            DeviceConfigurationOverride(DeviceConfigurationOverride.ForcedSize(window)) {
                MaterialTheme {
                    SliceScreen(
                        controller = model.controller,
                        onOpen = {},
                        onSlice = { model.controller.slice() },
                        onSave = {},
                        onShare = {},
                        profiles = model.profiles,
                        onProfiles = {},
                        onUseProjectSettings = {},
                        printer = model.printer,
                        onPrinterSettings = {},
                        onOpenUrl = {},
                        destination = destination,
                        onDestination = { destination = it },
                    )
                }
            }
        }
    }

    private fun openTheCube() {
        val uri = TestModels.contentUri("cube_20mm.stl")
        compose.runOnUiThread { model.open(uri) }
        waitFor("modelName")
    }

    private fun waitFor(tag: String, ms: Long = 30_000) =
        compose.waitUntil(ms) { compose.onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty() }

    private fun none(tag: String) = compose.onAllNodes(hasTestTag(tag)).assertCountEquals(0)

    private fun bounds(tag: String): Rect = compose.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot

    /** The node is shown, and all of it lies in that pane. */
    private fun inPane(pane: String, tag: String) {
        compose.onNodeWithTag(tag).assertIsDisplayed()
        val outer = bounds(pane)
        val inner = bounds(tag)
        assertTrue(
            "$tag $inner is not inside $pane $outer",
            inner.left >= outer.left - 1 && inner.right <= outer.right + 1 && inner.top >= outer.top - 1 && inner.bottom <= outer.bottom + 1,
        )
    }

    private fun railAndTwoPanes() {
        compose.onNodeWithTag("navRail").assertIsDisplayed()
        none("onePane")
        inPane("navRail", "menu")
        for (tag in listOf("navPrepare", "navSlice", "navPrint")) {
            compose.onNodeWithTag(tag).performScrollTo() // a phone on its side can be too low for all three
            inPane("navRail", tag)
        }
        val rail = bounds("navRail")
        val left = bounds("leftPane")
        val right = bounds("rightPane")
        assertTrue("rail $rail, left $left", rail.right <= left.left + 1)
        assertTrue("left $left, right $right", left.right <= right.left + 1)
        assertTrue("left pane $left is too narrow", left.width >= right.width * 0.5f)
        assertTrue("right pane $right is too narrow", right.width >= left.width * 0.3f)
    }

    /** The G-code scene beside the result is not squeezed to a strip by the result and the layer controls. */
    private fun sceneHasRoom() {
        val scene = bounds("previewView")
        val pane = bounds("rightPane")
        assertTrue("the scene $scene is a strip in $pane", scene.height >= pane.height * 0.2f && scene.width >= pane.width * 0.9f)
    }

    /** Taps a destination, in the rail (which scrolls in a low window) or in the bar. */
    private fun goTo(tag: String) {
        if (window.width >= 600.dp) compose.onNodeWithTag(tag).performScrollTo()
        compose.onNodeWithTag(tag).performClick()
    }

    private fun sliceTheCube() {
        goTo("navSlice")
        compose.onNodeWithTag("slice").assertIsEnabled().performClick()
        waitFor("result", 120_000)
    }

    @Test
    fun aLargeTabletShowsARailAndTwoPanesOnEveryDestination() {
        show(1280, 800)
        openTheCube()
        // Prepare: the 3D view on the left; the tools, the model's details and the button on the right.
        waitFor("previewView")
        waitFor("object") // the details are open without a tap
        railAndTwoPanes()
        inPane("leftPane", "previewView")
        for (tag in listOf("viewTools", "modelName", "object", "openModel", "openLink")) inPane("rightPane", tag)
        assertTrue("the button is at the bottom of its pane", bounds("rightPane").bottom - bounds("openModel").bottom < bounds("openModel").height)

        // Slice: profiles and settings on the left; the button, the result and the G-code on the right.
        compose.onNodeWithTag("navSlice").performClick()
        railAndTwoPanes()
        for (tag in listOf("chip:PRINTER", "chip:MATERIAL", "chip:PROCESS")) inPane("leftPane", tag)
        inPane("rightPane", "slice")
        inPane("rightPane", "previewView") // the model, until there is G-code
        none("viewTools")
        compose.onNodeWithTag("slice").assertIsEnabled().performClick()
        waitFor("result", 120_000)
        waitFor("layerSlider")
        railAndTwoPanes()
        for (tag in listOf("result", "layerSlider", "layerLabel", "previewView", "pinnedSend")) inPane("rightPane", tag)
        compose.onNodeWithTag("layerLabel").assertTextContains("Layer 100 of 100", substring = true)
        sceneHasRoom()
        none("previewGcode") // nothing to go to: the preview is beside the result
        none("previewMode")

        // The layer chosen here is the layer shown on Prepare, and the other way round.
        compose.onNodeWithTag("layerSlider").performSemanticsAction(SemanticsActions.SetProgress) { it(0f) }
        compose.waitUntil(5_000) { runCatching { compose.onNodeWithTag("layerLabel").assertTextContains("Layer 1 of 100", substring = true) }.isSuccess }
        compose.onNodeWithTag("navPrepare").performClick()
        waitFor("layerSlider")
        railAndTwoPanes()
        inPane("leftPane", "previewView")
        for (tag in listOf("previewMode", "layerSlider", "modelName")) inPane("rightPane", tag)
        compose.onNodeWithTag("layerLabel").assertTextContains("Layer 1 of 100", substring = true)

        // Print: no printer and no camera, so one pane with the line that sets a printer up.
        compose.onNodeWithTag("navPrint").performClick()
        waitFor("printerSetUp")
        inPane("rightPane", "printerSetUp")
        none("leftPane")
        none("pinnedSend")
    }

    @Test
    fun aPhoneOnItsSideKeepsTheGcodePreviewOnPrepare() {
        show(780, 360)
        openTheCube()
        waitFor("previewView")
        railAndTwoPanes()
        inPane("leftPane", "previewView")
        inPane("rightPane", "openModel")
        compose.onNodeWithTag("viewTools").performScrollTo()
        inPane("rightPane", "viewTools")

        sliceTheCube()
        railAndTwoPanes()
        inPane("leftPane", "chip:PRINTER")
        for (tag in listOf("result", "pinnedSend")) inPane("rightPane", tag)
        none("layerSlider") // too low for a preview under the result
        none("previewView")
        compose.onNodeWithTag("previewGcode").performScrollTo().performClick()

        waitFor("layerSlider")
        railAndTwoPanes()
        inPane("leftPane", "previewView")
        inPane("rightPane", "openModel")
        compose.onNodeWithTag("layerSlider").performScrollTo()
        inPane("rightPane", "layerSlider")
    }

    @Test
    fun aSmallTabletHeldUprightHasRoomForTheTools() {
        show(600, 960)
        openTheCube()
        waitFor("previewView")
        waitFor("object")
        railAndTwoPanes()
        inPane("leftPane", "previewView")
        for (tag in listOf("toolLOOK", "toolLAY_FACE", "toolMOVE", "modelName", "openModel", "openLink")) inPane("rightPane", tag)

        sliceTheCube()
        waitFor("layerSlider")
        railAndTwoPanes()
        for (tag in listOf("chip:PRINTER", "chip:MATERIAL", "chip:PROCESS")) inPane("leftPane", tag)
        for (tag in listOf("result", "layerSlider", "previewView", "pinnedSend")) inPane("rightPane", tag)
        sceneHasRoom()
    }

    @Test
    fun aLowTabletWindowKeepsTheGcodePreviewOnPrepare() {
        show(960, 600)
        openTheCube()
        sliceTheCube()
        railAndTwoPanes()
        for (tag in listOf("result", "previewGcode", "pinnedSend")) inPane("rightPane", tag)
        none("layerSlider") // a preview here would be a sliver
        none("previewView")
        compose.onNodeWithTag("previewGcode").performClick()
        waitFor("layerSlider")
        inPane("leftPane", "previewView")
        inPane("rightPane", "layerSlider")
    }

    /** A message is up for a few seconds, and the button under it must stay in reach all that time. */
    private fun aMessageLeaves(tag: String) {
        compose.runOnUiThread { model.open(Uri.fromFile(File(TestModels.target.cacheDir, "no_such_file.stl"))) }
        compose.waitUntil(10_000) { compose.onAllNodes(hasTestTag("message")).fetchSemanticsNodes().any { it.boundsInRoot.height > 0f } }
        val message = bounds("message")
        val button = bounds(tag)
        assertTrue("the message $message covers $tag $button", message.bottom <= button.top + 1)
        compose.waitUntil(20_000) { compose.onAllNodes(hasTestTag("message")).fetchSemanticsNodes().none { it.boundsInRoot.height > 0f } }
    }

    @Test
    fun aMessageDoesNotCoverTheButton() {
        show(600, 960)
        openTheCube()
        aMessageLeaves("openModel")
        goTo("navSlice")
        aMessageLeaves("slice")
        window = DpSize(360.dp, 780.dp)
        waitFor("onePane")
        aMessageLeaves("slice")
    }

    @Test
    fun aNarrowWindowKeepsTheBarAndOneColumn() {
        show(360, 780)
        openTheCube()
        none("navRail")
        none("leftPane")
        none("rightPane")
        compose.onNodeWithTag("onePane").assertIsDisplayed()
        for (tag in listOf("menu", "navPrepare", "navSlice", "navPrint", "openModel")) compose.onNodeWithTag(tag).assertIsDisplayed()
        none("object") // the details open on a tap
        compose.onNodeWithTag("modelName").performClick()
        waitFor("object")
        assertTrue("the bar is under the column", bounds("navPrepare").top >= bounds("onePane").bottom - 1)
    }

    @Test
    fun theCameraHasThePaneBesideThePrintControls() {
        // A port nothing listens on: the camera's pane shows its error and the way to try again.
        val port = ServerSocket(0).use { it.localPort }
        PrinterStore(printerFile).save(PrinterConfig(PrinterAddress.parse("127.0.0.1:$port")!!, webcam = WebcamConfig(true, "/webcam/?action=snapshot")))
        show(960, 600)
        openTheCube()
        compose.onNodeWithTag("navPrint").performClick()
        waitFor("webcam")
        railAndTwoPanes()
        inPane("leftPane", "webcam")
        inPane("rightPane", "printNothing")

        sliceTheCube()
        compose.onNodeWithTag("pinnedSend").performClick()
        waitFor("printNow")
        railAndTwoPanes()
        inPane("leftPane", "webcam")
        for (tag in listOf("sendToPrinter", "printNow")) inPane("rightPane", tag)
    }

    @Test
    fun aWindowThatChangesSizeKeepsWhatIsOpen() {
        show(360, 780)
        openTheCube()
        sliceTheCube()
        compose.onNodeWithTag("chip:PRINTER").performScrollTo().performClick()
        waitFor("sheetOption:builtin-printer", 10_000)

        window = DpSize(1280.dp, 800.dp) // a split screen dragged wide
        waitFor("navRail")
        compose.onNodeWithTag("sheetOption:builtin-printer").assertIsDisplayed()
        compose.onNodeWithTag("result").assertExists()

        window = DpSize(360.dp, 780.dp)
        waitFor("onePane")
        compose.onNodeWithTag("sheetOption:builtin-printer").assertIsDisplayed()
        none("navRail")
    }
}
