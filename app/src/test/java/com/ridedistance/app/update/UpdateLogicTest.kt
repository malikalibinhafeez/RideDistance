package com.ridedistance.app.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateLogicTest {

    // ---- VersionCompare ----

    @Test
    fun newerVersionDetected() {
        assertTrue(VersionCompare.isNewer("1.1.0", "1.0.0"))
        assertTrue(VersionCompare.isNewer("v1.2", "1.1.9"))
        assertTrue(VersionCompare.isNewer("2.0.0", "1.9.9"))
        assertTrue(VersionCompare.isNewer("1.0.1", "1.0"))
    }

    @Test
    fun equalOrOlderIsNotAnUpdate() {
        assertFalse(VersionCompare.isNewer("1.1.0", "1.1.0"))
        assertFalse(VersionCompare.isNewer("v1.1.0", "1.1.0-debug"))
        assertFalse(VersionCompare.isNewer("1.0.0", "1.1.0"))
        assertFalse(VersionCompare.isNewer("1.0", "1.0.0"))
    }

    @Test
    fun malformedVersionsNeverPrompt() {
        assertFalse(VersionCompare.isNewer("latest", "1.0.0"))
        assertFalse(VersionCompare.isNewer("", "1.0.0"))
        assertFalse(VersionCompare.isNewer(null, "1.0.0"))
        assertFalse(VersionCompare.isNewer("1.x.0", "1.0.0"))
        assertFalse(VersionCompare.isNewer("1..2", "1.0.0"))
        assertFalse(VersionCompare.isNewer("1.2.0", "unknown"))
    }

    // ---- parseLatestRelease ----

    @Test
    fun releaseWithArm64AssetParsed() {
        val json = """
            {
              "tag_name": "v1.2.0",
              "body": "Faster panel",
              "html_url": "https://github.com/malikalibinhafeez/RideDistance/releases/tag/v1.2.0",
              "assets": [
                {"name": "RideDistance-universal.apk",
                 "browser_download_url": "https://example.com/universal.apk"},
                {"name": "RideDistance-arm64.apk",
                 "browser_download_url": "https://example.com/arm64.apk"}
              ]
            }
        """.trimIndent()
        val info = parseLatestRelease(json, "1.1.0")
        assertNotNull(info)
        assertEquals("1.2.0", info!!.version)
        assertEquals("RideDistance-arm64.apk", info.apkName)
        assertEquals("https://example.com/arm64.apk", info.apkUrl)
        assertEquals("Faster panel", info.notes)
    }

    @Test
    fun sameVersionReleaseIsIgnored() {
        val json = """{"tag_name": "v1.1.0", "assets": []}"""
        assertNull(parseLatestRelease(json, "1.1.0"))
        assertNull(parseLatestRelease("not json", "1.1.0"))
        assertNull(parseLatestRelease("{}", "1.1.0"))
    }

    // ---- parseRemoteConfig ----

    @Test
    fun validConfigParsed() {
        val config = parseRemoteConfig(
            """{"announcement":"Eid offer","bannerText":"RankHive SEO",
               "bannerUrl":"https://rankhive.website/","adsEnabled":true,
               "minSupportedVersion":"1.1.0"}"""
        )
        assertNotNull(config)
        assertEquals("Eid offer", config!!.announcement)
        assertEquals("RankHive SEO", config.bannerText)
        assertEquals("https://rankhive.website/", config.safeBannerUrl)
        assertTrue(config.adsEnabled)
        assertEquals("1.1.0", config.minSupportedVersion)
    }

    @Test
    fun emptyAndMissingFieldsUseDefaults() {
        val config = parseRemoteConfig("{}")
        assertNotNull(config)
        assertEquals("", config!!.announcement)
        assertEquals("", config.bannerText)
        assertNull(config.safeBannerUrl)
        assertFalse(config.adsEnabled)
        assertEquals("", config.minSupportedVersion)
    }

    @Test
    fun malformedConfigReturnsNull() {
        assertNull(parseRemoteConfig(""))
        assertNull(parseRemoteConfig("not json"))
        assertNull(parseRemoteConfig("[1,2,3]"))
    }

    @Test
    fun unsafeBannerUrlRejected() {
        val config = parseRemoteConfig(
            """{"bannerText":"x","bannerUrl":"http://example.com"}"""
        )
        assertNotNull(config)
        assertNull(config!!.safeBannerUrl)
    }
}
