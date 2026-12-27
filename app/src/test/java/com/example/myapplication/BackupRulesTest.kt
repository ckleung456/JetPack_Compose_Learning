package com.example.myapplication

import com.example.myapplication.di.AppModule
import org.junit.Assert.assertEquals
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/**
 * The session store (with the device id) and the app database stay out of every backup and device transfer. See the
 * comments in the two rule files for why. Unit tests run in the module directory, so the files are read from source.
 */
class BackupRulesTest {
    private val expected = setOf(
        "file:datastore/auth_session.preferences_pb", // AuthModule.SESSION_FILE
        "database:${AppModule.DB_NAME}",
        "database:${AppModule.DB_NAME}-wal",
        "database:${AppModule.DB_NAME}-shm",
        "database:${AppModule.DB_NAME}-journal",
    )

    @Test
    fun `auto backup before Android 12 leaves them out`() {
        val root = parse("backup_rules.xml")
        assertEquals("full-backup-content", root.tagName)
        assertEquals(expected, excludes(root))
    }

    @Test
    fun `cloud backup and device transfer leave them out`() {
        val root = parse("data_extraction_rules.xml")
        listOf("cloud-backup", "device-transfer").forEach { section ->
            val element = root.getElementsByTagName(section).item(0) as Element
            assertEquals(section, expected, excludes(element))
        }
    }

    private fun parse(name: String): Element =
        DocumentBuilderFactory.newInstance().newDocumentBuilder()
            .parse(File("src/main/res/xml/$name")).documentElement

    private fun excludes(parent: Element): Set<String> {
        val nodes = parent.getElementsByTagName("exclude")
        return (0 until nodes.length).map { nodes.item(it) as Element }
            .map { "${it.getAttribute("domain")}:${it.getAttribute("path")}" }
            .toSet()
    }
}
