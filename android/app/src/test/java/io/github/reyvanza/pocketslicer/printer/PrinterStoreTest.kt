package io.github.reyvanza.pocketslicer.printer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class PrinterStoreTest {
    @get:Rule val tmp = TemporaryFolder()
    private val file get() = File(tmp.root, "sub/printer.json")

    @Test fun nothingSavedIsNull() = assertNull(PrinterStore(file).load())

    @Test fun savesAndLoads() {
        val config = PrinterConfig(PrinterAddress.parse("ender3.local")!!, "abc123")
        PrinterStore(file).save(config)
        assertEquals(config, PrinterStore(file).load())
        assertFalse(File(file.path + ".tmp").exists())
    }

    @Test fun unreadableFileIsNull() {
        file.parentFile.mkdirs()
        file.writeText("{not json")
        assertNull(PrinterStore(file).load())
        file.parentFile.mkdirs()
        file.writeText("""{"address":"not an address"}""")
        assertNull(PrinterStore(file).load())
    }

    @Test fun clearForgets() {
        val store = PrinterStore(file)
        store.save(PrinterConfig(PrinterAddress.parse("192.168.1.50")!!))
        store.clear()
        assertNull(store.load())
    }

    @Test fun savesTheCameraSetting() {
        val config = PrinterConfig(PrinterAddress.parse("192.168.1.50")!!, "k", WebcamConfig(true, "/webcam/?action=stream"))
        PrinterStore(file).save(config)
        assertEquals(config, PrinterStore(file).load())
    }

    @Test fun anOlderFileWithoutACameraLoadsWithItOff() {
        file.parentFile.mkdirs()
        file.writeText("""{"address":"http://192.168.1.50","apiKey":"k"}""")
        assertEquals(WebcamConfig(), PrinterStore(file).load()?.webcam)
    }
}
