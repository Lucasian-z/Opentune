package com.opentune.data

import android.content.Context
import android.os.Build
import androidx.core.content.edit
import androidx.work.WorkManager
import com.opentune.core.BuildConfig
import com.opentune.data.DebugLog as Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import okhttp3.Request

/**
 * Whether a newer build of this fork is published on its own GitHub Releases,
 * and which of its APKs fits this phone.
 *
 * The check runs only when the user asks for it (Settings › Check for updates).
 * Nothing goes online at start or in the background, so this build is never
 * pushed toward the upstream OpenTune releases, whose version numbers say
 * nothing about this one. With no releases published on the fork yet, the
 * answer is that this build is the latest.
 *
 * GitHub's API allows 60 requests an hour from one address; when it says no,
 * the latest release is read from where github.com/…/releases/latest redirects
 * to, which has no such limit, and the APK's address is built from the
 * release's file names.
 */
object UpdateCheck {
    /** This fork's releases are the only update source; upstream's aren't this app's. */
    private const val REPO = "Lucasian-z/Opentune"
    private const val LATEST = "https://api.github.com/repos/$REPO/releases/latest"
    private const val LATEST_PAGE = "https://github.com/$REPO/releases/latest"
    private const val DOWNLOADS = "https://github.com/$REPO/releases/download"
    const val RELEASES_PAGE = "https://github.com/$REPO/releases"
    /** The processors releases carry their own APK for; anything else gets the universal one. */
    private val BUILT_FOR = listOf("arm64-v8a", "armeabi-v7a", "x86_64")
    private val TAG_IN_URL = Regex("""/releases/tag/v?([0-9][0-9A-Za-z.\-]*)$""")

    /** One file attached to a release. */
    data class Asset(val name: String, val url: String, val bytes: Long)

    data class Release(
        val version: String,
        val page: String,
        val notes: String,
        /** The APK for this phone's processor, or the universal one; null when neither is attached. */
        val apk: Asset?,
        /** SHA256SUMS.txt, when the release has one. */
        val sums: Asset?,
    )

    sealed interface Result {
        data class Newer(val release: Release) : Result
        data object UpToDate : Result
        data class Failed(val reason: String) : Result
    }

    suspend fun check(): Result = withContext(Dispatchers.IO) {
        val abis = Build.SUPPORTED_ABIS.toList()
        val viaApi = runCatching {
            Http.client.newCall(
                Request.Builder().url(LATEST).header("Accept", "application/vnd.github+json").build(),
            ).execute().use { r ->
                // No releases on the fork yet: there is nothing newer to offer.
                if (r.code == 404) return@use Result.UpToDate
                if (!r.isSuccessful) return@use Result.Failed("GitHub answered ${r.code}")
                val release = parse(Json.parseToJsonElement(r.body?.string().orEmpty()).jsonObject, abis)
                    ?: return@use Result.UpToDate
                compare(release)
            }
        }.getOrElse { Result.Failed(it.message ?: "No connection") }
        if (viaApi !is Result.Failed) return@withContext viaApi
        // The API said no (usually its hourly limit); the release page's redirect has none.
        Log.w(TAG, "Release API failed (${viaApi.reason}); reading the releases page")
        runCatching {
            Http.client.newCall(Request.Builder().url(LATEST_PAGE).build()).execute().use { r ->
                if (!r.isSuccessful) return@use Result.Failed("GitHub answered ${r.code}")
                val release = fromPage(r.request.url.toString(), abis) ?: return@use Result.UpToDate
                compare(release)
            }
        }.getOrElse { viaApi }
    }

    private fun compare(release: Release): Result =
        if (isNewer(release.version, BuildConfig.VERSION_NAME)) Result.Newer(release) else Result.UpToDate

    private val _pending = MutableStateFlow<Release?>(null)
    /**
     * A newer release than this one, known from the last manual check. Shown
     * as a dot in Settings until it's installed.
     */
    val pending: StateFlow<Release?> = _pending.asStateFlow()

    /** Reads the pending release a past check remembered, at start. */
    fun init(context: Context) {
        // Automatic checks are gone: cancel a worker an older build left scheduled.
        runCatching { WorkManager.getInstance(context).cancelUniqueWork(WORK) }
            .onFailure { Log.w(TAG, "Couldn't cancel the old update worker", it) }
        val prefs = context.getSharedPreferences("updates", Context.MODE_PRIVATE)
        // Earlier versions checked upstream; what they remembered isn't this fork's release.
        val known = found(prefs)?.takeIf { it.page.startsWith("https://github.com/$REPO/") }
        if (known == null) prefs.edit { remove(K_FOUND) }
        _pending.value = known?.takeIf { isNewer(it.version, BuildConfig.VERSION_NAME) }
        Updater.clearInstalled(context)
    }

    /**
     * [release], or a newer one published since it was found, so the
     * update installed is the latest even when it was found hours ago.
     */
    suspend fun newest(context: Context, release: Release): Release {
        val prefs = context.getSharedPreferences("updates", Context.MODE_PRIVATE)
        if (System.currentTimeMillis() - prefs.getLong("checkedAt", 0) < 2 * 60 * 1000L) return release
        val fresh = (checkNow(context) as? Result.Newer)?.release ?: return release
        return if (isNewer(fresh.version, release.version)) fresh else release
    }

    /** A check made from settings: remembered so the dot agrees with it. */
    suspend fun checkNow(context: Context): Result {
        val result = check()
        val prefs = context.getSharedPreferences("updates", Context.MODE_PRIVATE)
        if (result !is Result.Failed) prefs.edit { putLong("checkedAt", System.currentTimeMillis()) }
        when (result) {
            is Result.Newer -> remember(prefs, result.release)
            Result.UpToDate -> forget(prefs)
            is Result.Failed -> Unit
        }
        return result
    }

    /**
     * The release that github.com/…/releases/latest led to ([finalUrl] ends
     * in /releases/tag/vX.Y.Z), with its files' addresses built from the
     * names every release uses. Sizes and notes aren't known this way.
     */
    internal fun fromPage(finalUrl: String, abis: List<String>): Release? {
        val version = TAG_IN_URL.find(finalUrl.substringBefore('?'))?.groupValues?.get(1) ?: return null
        val abi = abis.firstOrNull { it in BUILT_FOR } ?: "universal"
        val name = "Outro-v$version-$abi.apk"
        return Release(
            version = version,
            page = "$RELEASES_PAGE/tag/v$version",
            notes = "",
            apk = Asset(name, "$DOWNLOADS/v$version/$name", 0),
            sums = Asset("SHA256SUMS.txt", "$DOWNLOADS/v$version/SHA256SUMS.txt", 0),
        )
    }

    private const val TAG = "UpdateCheck"
    private const val K_FOUND = "found"
    /** The worker older builds scheduled to check automatically; cancelled at start now. */
    private const val WORK = "update-check"

    private fun remember(prefs: android.content.SharedPreferences, r: Release) {
        // Never step back: a slower path (the releases page) can lag behind the API.
        val known = found(prefs)
        if (known != null && isNewer(known.version, r.version)) return
        prefs.edit {
            putString(K_FOUND, listOf(r.version, r.page, r.notes, r.apk?.name, r.apk?.url, r.apk?.bytes, r.sums?.url).joinToString(SEP) { it?.toString().orEmpty() })
        }
        _pending.value = r
    }

    private fun forget(prefs: android.content.SharedPreferences) {
        prefs.edit { remove(K_FOUND) }
        _pending.value = null
    }

    private fun found(prefs: android.content.SharedPreferences): Release? {
        val f = prefs.getString(K_FOUND, null)?.split(SEP) ?: return null
        if (f.size < 7) return null
        return Release(
            version = f[0],
            page = f[1],
            notes = f[2],
            apk = if (f[3].isNotEmpty() && f[4].isNotEmpty()) Asset(f[3], f[4], f[5].toLongOrNull() ?: 0) else null,
            sums = f[6].takeIf { it.isNotEmpty() }?.let { Asset("SHA256SUMS.txt", it, 0) },
        )
    }

    /** Joins a remembered release's fields; not a character release notes contain. */
    private const val SEP = "\u001F"

    /** A GitHub release object, with the APK picked for [abis] (most preferred first). */
    internal fun parse(obj: JsonObject, abis: List<String>): Release? {
        val tag = obj.str("tag_name")?.removePrefix("v") ?: return null
        val assets = (obj["assets"] as? JsonArray).orEmpty().mapNotNull { a ->
            val o = a as? JsonObject ?: return@mapNotNull null
            Asset(
                name = o.str("name") ?: return@mapNotNull null,
                url = o.str("browser_download_url") ?: return@mapNotNull null,
                bytes = (o["size"] as? JsonPrimitive)?.longOrNull ?: 0,
            )
        }
        val apks = assets.filter { it.name.endsWith(".apk") }
        val apk = abis.firstNotNullOfOrNull { abi -> apks.firstOrNull { it.name.endsWith("-$abi.apk") } }
            ?: apks.firstOrNull { it.name.endsWith("-universal.apk") }
        return Release(
            version = tag,
            page = obj.str("html_url") ?: RELEASES_PAGE,
            notes = obj.str("body").orEmpty(),
            apk = apk,
            sums = assets.firstOrNull { it.name.startsWith("SHA256SUMS") },
        )
    }

    /** Compares dotted versions number by number: 1.10 is newer than 1.9. */
    fun isNewer(candidate: String, current: String): Boolean {
        val a = candidate.split('.', '-').map { it.toIntOrNull() ?: 0 }
        val b = current.split('.', '-').map { it.toIntOrNull() ?: 0 }
        for (i in 0 until maxOf(a.size, b.size)) {
            val x = a.getOrElse(i) { 0 }
            val y = b.getOrElse(i) { 0 }
            if (x != y) return x > y
        }
        return false
    }

    private fun JsonObject.str(key: String) = (this[key] as? JsonPrimitive)?.contentOrNull
}
