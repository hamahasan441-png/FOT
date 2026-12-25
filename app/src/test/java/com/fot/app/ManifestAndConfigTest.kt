package com.fot.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Static verification of the Phase 2 manifest and security configuration.
 * Plain JVM test (no device/Robolectric needed); paths are relative to the :app module directory.
 */
class ManifestAndConfigTest {
    private val manifest = File("src/main/AndroidManifest.xml").readText()
    private val backupRules = File("src/main/res/xml/backup_rules.xml").readText()
    private val extractionRules = File("src/main/res/xml/data_extraction_rules.xml").readText()
    private val networkConfig = File("src/main/res/xml/network_security_config.xml").readText()

    @Test
    fun manifestRequestsOnlyTheDocumentedPermissions() {
        val permissions = Regex("""<uses-permission[^>]*android:name="([^"]+)"[^>]*/>""")
            .findAll(manifest)
            .map { it.groupValues[1] }
            .toList()
        // The ones after INTERNET belong to the paper desk in the background (V5-DEC-18).
        val documented = listOf("INTERNET", "FOREGROUND_SERVICE", "FOREGROUND_SERVICE_SPECIAL_USE", "POST_NOTIFICATIONS", "RECEIVE_BOOT_COMPLETED", "WAKE_LOCK")
        assertEquals(documented.map { "android.permission.$it" }, permissions)
        assertEquals("only the start screen can be opened by other apps", 1, Regex("android:exported=\"true\"").findAll(manifest).count())
    }

    @Test
    fun manifestForbidsCleartextAndDeclaresBackupExclusions() {
        assertTrue(manifest.contains("""android:usesCleartextTraffic="false""""))
        assertTrue(manifest.contains("""android:allowBackup="true""""))
        assertTrue(manifest.contains("""android:fullBackupContent="@xml/backup_rules""""))
        assertTrue(manifest.contains("""android:dataExtractionRules="@xml/data_extraction_rules""""))
        assertTrue(manifest.contains("""android:networkSecurityConfig="@xml/network_security_config""""))
        assertFalse(manifest.contains("android:debuggable=\"true\""))
    }

    @Test
    fun legacyBackupRulesExcludeEveryDataDomain() {
        val domains = listOf("root", "file", "database", "sharedpref", "external")
        domains.forEach { domain ->
            assertTrue(
                "backup_rules.xml must exclude domain=$domain",
                backupRules.contains("""<exclude domain="$domain" path="." />"""),
            )
        }
        assertFalse(backupRules.contains("<include"))
    }

    @Test
    fun android12ExtractionRulesExcludeEveryDomainFromCloudBackupAndDeviceTransfer() {
        val domains = listOf("root", "file", "database", "sharedpref", "external")
        val cloud = extractionRules.substringAfter("<cloud-backup>").substringBefore("</cloud-backup>")
        val transfer = extractionRules.substringAfter("<device-transfer>").substringBefore("</device-transfer>")
        domains.forEach { domain ->
            assertTrue("cloud-backup must exclude $domain", cloud.contains("""<exclude domain="$domain" path="." />"""))
            assertTrue("device-transfer must exclude $domain", transfer.contains("""<exclude domain="$domain" path="." />"""))
        }
        assertFalse(extractionRules.contains("<include"))
    }

    @Test
    fun networkSecurityConfigIsTlsOnlyExceptForThisPhoneWithSystemTrustAnchors() {
        assertTrue(networkConfig.contains("""<base-config cleartextTrafficPermitted="false">"""))
        assertTrue(networkConfig.contains("""<certificates src="system" />"""))
        assertFalse(networkConfig.contains("""src="user""""))
        // The JForex bridge on the same phone is the only exception, and its address never leaves the phone.
        val open = networkConfig.split("cleartextTrafficPermitted=\"true\"").drop(1).map { it.substringBefore("</domain-config>") }
        assertEquals(1, open.size)
        assertEquals(listOf("127.0.0.1"), Regex("<domain[^>]*>([^<]*)</domain>").findAll(open.single()).map { it.groupValues[1] }.toList())
    }

    @Test
    fun productionSourcesContainNoSecretMaterialOrLiveExecutionEndpoints() {
        val roots = listOf(
            File("src/main/java"),
            File("../core"),
            File("../feature"),
        ).filter { it.exists() }
        val secretPatterns = listOf(
            Regex("""sk_live_[A-Za-z0-9]"""),
            Regex("""AKIA[0-9A-Z]{16}"""),
            Regex("""-----BEGIN (RSA |EC )?PRIVATE KEY-----"""),
            Regex("""(?i)client[_-]?secret\s*[:=]\s*"[A-Za-z0-9]{12,}"""),
            Regex("""(?i)api[_-]?key\s*[:=]\s*"[A-Za-z0-9]{16,}"""),
        )
        val sourceExtensions = setOf("kt", "xml", "json", "properties")
        val offenders = mutableListOf<String>()
        roots.forEach { root ->
            root.walkTopDown()
                .filter { it.isFile && it.extension in sourceExtensions }
                .filter { it.path.contains("${File.separator}src${File.separator}main${File.separator}") || it.parentFile.name == "src" }
                .forEach { file ->
                    val text = file.readText()
                    secretPatterns.forEach { pattern ->
                        if (pattern.containsMatchIn(text)) offenders += "${file.path}: ${pattern.pattern}"
                    }
                }
        }
        assertTrue("Potential secret material found: $offenders", offenders.isEmpty())

        val apiConfig = File("../core/network/src/main/kotlin/com/fot/core/network/ApiConfig.kt").readText()
        assertTrue(apiConfig.contains("backend.not-configured.invalid"))
    }
}
