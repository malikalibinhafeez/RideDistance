package com.ridedistance.app.update

import com.google.gson.JsonParser

/**
 * Pure, unit-testable logic for the in-app update check and the remote
 * config file. No Android types here so plain JVM tests can cover it.
 *
 * Privacy: the only network calls these features make are to GitHub
 * (releases API + raw config file). No identifiers are sent.
 */
object VersionCompare {

    /**
     * Parses "1.2.3", "v1.2" or "1.1.0-debug" into numeric parts, or null
     * when the string is not a plain dotted-numeric version. Build suffixes
     * after '-' or '+' are ignored (debug builds carry "-debug").
     */
    fun parse(raw: String?): List<Int>? {
        if (raw.isNullOrBlank()) return null
        var value = raw.trim()
        if (value.startsWith("v") || value.startsWith("V")) value = value.substring(1)
        value = value.substringBefore('-').substringBefore('+').trim()
        if (value.isEmpty()) return null
        val parts = value.split('.')
        if (parts.isEmpty() || parts.size > 4) return null
        val numbers = ArrayList<Int>(parts.size)
        for (part in parts) {
            if (part.isEmpty() || !part.all { it.isDigit() }) return null
            numbers.add(part.toIntOrNull() ?: return null)
        }
        return numbers
    }

    /**
     * True only when [latest] is a valid version strictly greater than
     * [current]. Equal, older or malformed input means "no update" — the
     * app never prompts on data it cannot parse.
     */
    fun isNewer(latest: String?, current: String?): Boolean {
        val latestParts = parse(latest) ?: return false
        val currentParts = parse(current) ?: return false
        val size = maxOf(latestParts.size, currentParts.size)
        for (i in 0 until size) {
            val l = latestParts.getOrElse(i) { 0 }
            val c = currentParts.getOrElse(i) { 0 }
            if (l != c) return l > c
        }
        return false
    }
}

/** A newer release found on GitHub Releases. */
data class UpdateInfo(
    val version: String,
    val notes: String,
    val apkUrl: String?,
    val apkName: String?,
    val releaseUrl: String?
)

/**
 * Parses the GitHub "latest release" API response. Returns an [UpdateInfo]
 * only when the tag is a valid version newer than [currentVersion];
 * otherwise null (no update, or data we do not trust).
 */
fun parseLatestRelease(json: String, currentVersion: String): UpdateInfo? {
    val root = try {
        JsonParser.parseString(json).takeIf { it.isJsonObject }?.asJsonObject
    } catch (_: Exception) {
        null
    } ?: return null

    val tag = root.get("tag_name")?.takeIf { it.isJsonPrimitive }?.asString ?: return null
    if (!VersionCompare.isNewer(tag, currentVersion)) return null
    val version = tag.trim().removePrefix("v").removePrefix("V")

    val notes = root.get("body")?.takeIf { it.isJsonPrimitive }?.asString.orEmpty().trim()
    val releaseUrl = root.get("html_url")?.takeIf { it.isJsonPrimitive }?.asString

    // Prefer the arm64 APK (what riders' phones use); fall back to the
    // first .apk asset. Asset naming convention: RideDistance-arm64.apk.
    var apkUrl: String? = null
    var apkName: String? = null
    val assets = root.get("assets")?.takeIf { it.isJsonArray }?.asJsonArray
    if (assets != null) {
        val apkAssets = assets.mapNotNull { element ->
            val obj = element.takeIf { it.isJsonObject }?.asJsonObject ?: return@mapNotNull null
            val name = obj.get("name")?.takeIf { it.isJsonPrimitive }?.asString
                ?: return@mapNotNull null
            val url = obj.get("browser_download_url")
                ?.takeIf { it.isJsonPrimitive }?.asString ?: return@mapNotNull null
            if (!name.endsWith(".apk", ignoreCase = true)) return@mapNotNull null
            if (!url.startsWith("https://")) return@mapNotNull null
            name to url
        }
        val chosen = apkAssets.firstOrNull { it.first.contains("arm64", ignoreCase = true) }
            ?: apkAssets.firstOrNull()
        if (chosen != null) {
            apkName = chosen.first
            apkUrl = chosen.second
        }
    }

    return UpdateInfo(
        version = version,
        notes = notes.take(600),
        apkUrl = apkUrl,
        apkName = apkName,
        releaseUrl = releaseUrl?.takeIf { it.startsWith("https://") }
    )
}

/**
 * Remote config (config/app-config.json in the repo, fetched from the main
 * branch). Lets Malik change announcement/banner/ads behaviour for every
 * installed app without shipping an update. All fields optional.
 */
data class RemoteConfig(
    val announcement: String = "",
    val bannerText: String = "",
    val bannerUrl: String = "",
    val adsEnabled: Boolean = false,
    val analyticsEnabled: Boolean = true,
    val minSupportedVersion: String = ""
) {
    /** Banner tap target, only when it is a plain https URL. */
    val safeBannerUrl: String?
        get() = bannerUrl.trim().takeIf {
            it.startsWith("https://") && it.none { c -> c.isWhitespace() }
        }
}

/**
 * Parses remote-config JSON. Missing fields fall back to defaults; a
 * malformed document returns null so the caller keeps the last good copy.
 */
fun parseRemoteConfig(json: String): RemoteConfig? {
    val root = try {
        JsonParser.parseString(json).takeIf { it.isJsonObject }?.asJsonObject
    } catch (_: Exception) {
        null
    } ?: return null

    fun stringField(name: String): String =
        root.get(name)?.takeIf { it.isJsonPrimitive }?.asString?.trim().orEmpty()

    val ads = root.get("adsEnabled")
        ?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isBoolean }
        ?.asBoolean ?: false

    // Kill-switch for anonymous install counting; default ON, only an
    // explicit false in remote config turns it off.
    val analytics = root.get("analyticsEnabled")
        ?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isBoolean }
        ?.asBoolean ?: true

    return RemoteConfig(
        announcement = stringField("announcement").take(300),
        bannerText = stringField("bannerText").take(200),
        bannerUrl = stringField("bannerUrl"),
        adsEnabled = ads,
        analyticsEnabled = analytics,
        minSupportedVersion = stringField("minSupportedVersion")
    )
}
