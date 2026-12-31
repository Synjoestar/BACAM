package id.surya.smartteleprompter.data

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.*
import org.junit.Test
import org.w3c.dom.Element

class PdfPrivacyTest {
    private fun xml(path: String): Element {
        val file = File("../experiment/library", path)
        return DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file).documentElement
    }

    private fun Element.elements(name: String): List<Element> {
        val nodes = getElementsByTagName(name)
        return List(nodes.length) { nodes.item(it) as Element }
    }

    @Test fun rendererIsPrivateAndIsolated() {
        val worker = xml("AndroidManifest.xml").elements("service")
            .single { it.getAttribute("android:name") == ".data.PdfService" }
        assertEquals("false", worker.getAttribute("android:exported"))
        assertEquals("true", worker.getAttribute("android:isolatedProcess"))
    }

    @Test fun backupAndTransferExcludeTheWholeLibraryAndDrafts() {
        val rules = xml("res/xml/private_library.xml")
        for (mode in listOf("cloud-backup", "device-transfer")) {
            val domains = rules.elements(mode).single().elements("exclude")
                .filter { it.getAttribute("path") == "." }.map { it.getAttribute("domain") }
            for (name in listOf("database", "file", "sharedpref", "external", "root",
                "device_root", "device_file", "device_database", "device_sharedpref")) {
                assertTrue("$mode allows $name", name in domains)
            }
        }
    }
}
