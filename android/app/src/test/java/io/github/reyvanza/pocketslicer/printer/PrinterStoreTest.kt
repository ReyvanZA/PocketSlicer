package io.github.reyvanza.pocketslicer.printer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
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

    @Test fun savesThePrinterType() {
        val config = PrinterConfig(PrinterAddress.parse("octopi.local")!!, "abc123", type = PrinterType.OCTOPRINT)
        PrinterStore(file).save(config)
        assertEquals(config, PrinterStore(file).load())
        assertEquals("octoprint", org.json.JSONObject(file.readText()).getString("type"))
    }

    @Test fun anOlderFileWithoutATypeOrWithAnUnknownOneIsAKlipperPrinter() {
        file.parentFile.mkdirs()
        file.writeText("""{"address":"http://192.168.1.50","apiKey":"k"}""")
        assertEquals(PrinterType.KLIPPER, PrinterStore(file).load()?.type)
        file.writeText("""{"address":"http://192.168.1.50","apiKey":"k","type":"prusalink"}""")
        assertEquals(PrinterType.KLIPPER, PrinterStore(file).load()?.type)
        assertEquals(listOf(PrinterType.KLIPPER, PrinterType.OCTOPRINT), listOf("klipper", "octoprint").map(PrinterType::fromId))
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

    private class ReverseBox(var fail: Boolean = false) : SecretBox {
        override fun seal(plain: String): String {
            if (fail) error("no keystore")
            return "v1:" + plain.reversed()
        }
        override fun open(sealed: String): String? = if (sealed.startsWith("v1:")) sealed.removePrefix("v1:").reversed() else null
    }

    @Test fun aSealedKeyIsNeverWrittenInTheClear() {
        val config = PrinterConfig(PrinterAddress.parse("192.168.1.50")!!, "secret-key")
        PrinterStore(file, ReverseBox()).save(config)
        assertFalse(file.readText().contains("secret-key"))
        assertEquals(config, PrinterStore(file, ReverseBox()).load())
    }

    @Test fun anOldPlainKeyIsSealedWhenItIsLoaded() {
        file.parentFile.mkdirs()
        file.writeText("""{"address":"http://192.168.1.50","apiKey":"secret-key"}""")
        assertEquals("secret-key", PrinterStore(file, ReverseBox()).load()?.apiKey)
        assertFalse(file.readText().contains("secret-key"))
        assertEquals("secret-key", PrinterStore(file, ReverseBox()).load()?.apiKey)
    }

    @Test fun anOldPlainKeyStaysIfSealingFails() {
        file.parentFile.mkdirs()
        file.writeText("""{"address":"http://192.168.1.50","apiKey":"secret-key"}""")
        assertEquals("secret-key", PrinterStore(file, ReverseBox(fail = true)).load()?.apiKey)
        assertEquals("secret-key", PrinterStore(file).load()?.apiKey)
    }

    @Test fun savingFailsInsteadOfFallingBackToPlainText() {
        val config = PrinterConfig(PrinterAddress.parse("192.168.1.50")!!, "secret-key")
        assertThrows(java.io.IOException::class.java) { PrinterStore(file, ReverseBox(fail = true)).save(config) }
        assertFalse(file.exists())
    }

    @Test fun aKeyThatCannotBeOpenedLoadsAsNoKey() {
        PrinterStore(file, ReverseBox()).save(PrinterConfig(PrinterAddress.parse("192.168.1.50")!!, "secret-key"))
        val none = object : SecretBox {
            override fun seal(plain: String) = plain
            override fun open(sealed: String): String? = null
        }
        assertEquals("", PrinterStore(file, none).load()?.apiKey)
    }
}
