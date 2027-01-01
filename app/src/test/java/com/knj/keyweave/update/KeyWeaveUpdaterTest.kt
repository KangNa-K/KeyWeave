package com.knj.keyweave.update

import java.io.File
import java.security.MessageDigest
import java.util.Base64
import com.google.gson.JsonObject
import org.junit.Assert.*
import org.junit.Test

class KeyWeaveUpdaterTest {
    private val bytes = "verified APK content".toByteArray()
    private val manifest = UpdateManifest(
        20, "1.0.0",
        "https://api.github.com/repos/KangNa-K/KeyWeave/releases/assets/123",
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) },
        bytes.size.toLong(), "应用内更新",
    )

    @Test fun parsesPublishedSchemaAndComparesBuildCodes() {
        val parsed = KeyWeaveUpdater.parseManifest(
            """{"versionCode":20,"versionName":"1.0.0","apkUrl":"${manifest.apkUrl}","sha256":"${manifest.sha256}","size":${manifest.size},"notes":"应用内更新","futureField":true}"""
        )
        assertEquals(manifest, parsed)
        KeyWeaveUpdater.validate(parsed)
        assertTrue(KeyWeaveUpdater.newer(20, 19))
        assertFalse(KeyWeaveUpdater.newer(20, 20))
        assertFalse(KeyWeaveUpdater.newer(20, 21))
    }

    @Test fun parsesGitHubContentsApiEnvelope() {
        val manifestJson = """{"versionCode":20,"versionName":"1.0.0","apkUrl":"${manifest.apkUrl}","sha256":"${manifest.sha256}","size":${manifest.size},"notes":"应用内更新"}"""
        val response = JsonObject().apply {
            addProperty("content", Base64.getMimeEncoder().encodeToString(manifestJson.toByteArray()))
            addProperty("encoding", "base64")
        }.toString()
        assertEquals(manifest, KeyWeaveUpdater.parseContentsManifest(response))
    }

    @Test fun requestsMainBranchWithCacheBustingTimestamp() {
        assertEquals(
            "https://api.github.com/repos/KangNa-K/KeyWeave/contents/update/version.json?ref=main&check=123",
            KeyWeaveUpdater.manifestRequestUrl(123),
        )
    }

    @Test fun acceptsLegacyAssetUrlDuringRepositoryMigration() {
        val legacy = manifest.copy(
            apkUrl = "https://api.github.com/repos/KangNa-K/KeyWeave-updates/releases/assets/123",
        )

        KeyWeaveUpdater.validate(legacy)
    }

    @Test fun rejectsUntrustedUrlsAndInvalidIntegrityMetadata() {
        listOf(
            manifest.copy(apkUrl = manifest.apkUrl.replace("https:", "http:")),
            manifest.copy(apkUrl = manifest.apkUrl.replace("KeyWeave", "other")),
            manifest.copy(apkUrl = manifest.apkUrl + "?download=1"),
            manifest.copy(apkUrl = manifest.apkUrl.replace("/123", "/../123")),
            manifest.copy(sha256 = "bad"),
            manifest.copy(size = 0),
            manifest.copy(size = 251L * 1024 * 1024),
            manifest.copy(versionCode = 0),
            manifest.copy(versionName = " "),
        ).forEach { invalid ->
            assertThrows(IllegalArgumentException::class.java) { KeyWeaveUpdater.validate(invalid) }
        }
    }

    @Test fun detectsTruncationAndSameLengthTampering() {
        val file = File.createTempFile("keyweave-update-", ".apk")
        try {
            file.writeBytes(bytes)
            assertTrue(KeyWeaveUpdater.verifyFile(file, manifest))
            file.writeBytes(bytes.copyOf(bytes.size - 1))
            assertFalse(KeyWeaveUpdater.verifyFile(file, manifest))
            file.writeBytes(bytes.clone().also { it[0] = (it[0].toInt() xor 1).toByte() })
            assertFalse(KeyWeaveUpdater.verifyFile(file, manifest))
            file.delete()
            assertFalse(KeyWeaveUpdater.verifyFile(file, manifest))
        } finally { file.delete() }
    }
}
