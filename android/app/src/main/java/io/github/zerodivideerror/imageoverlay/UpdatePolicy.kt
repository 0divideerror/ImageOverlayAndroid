package io.github.zerodivideerror.imageoverlay

/** The public distribution is separate from the private source repository. */
internal object UpdatePolicy {
    const val SITE = "https://0divideerror.github.io/imageoverlay-site/"
    const val MAX_METADATA_BYTES = 64 * 1024
    const val INTERVAL_MS = 24L * 60 * 60 * 1000
    private val apkName = Regex("ImageOverlay-[A-Za-z0-9][A-Za-z0-9._-]*\\.apk")
    private val versionName = Regex("[0-9]+\\.[0-9]+\\.[0-9]+(?:-preview)?")
    private val sha256 = Regex("[0-9a-fA-F]{64}")

    /** Return the official page in the effective app language. */
    fun website(english: Boolean) = if (english) SITE + "en/" else SITE

    /** A preview endpoint is never requested while preview updates are disabled. */
    fun channels(preview: Boolean) = if (preview) listOf(UpdateChannel.STABLE, UpdateChannel.PREVIEW) else listOf(UpdateChannel.STABLE)

    /** Require a complete day since the last attempt, including after a backwards clock change. */
    fun due(
        enabled: Boolean,
        last: Long?,
        now: Long,
    ): Boolean = enabled && now >= 0 && (last == null || (last in 0..now && now - last >= INTERVAL_MS))

    /** Constrain metadata to the expected channel, code, bounded text, and a single local APK filename. */
    fun validate(
        channel: UpdateChannel,
        code: Long,
        version: String,
        apk: String,
        hash: String,
        japanese: String,
        english: String,
    ): UpdateRelease {
        require(code in 1..2100000000)
        require(version.length <= 64 && versionName.matches(version))
        require(version.endsWith("-preview") == (channel == UpdateChannel.PREVIEW))
        require(apk.length <= 180 && apkName.matches(apk) && !apk.contains(".."))
        require(sha256.matches(hash))
        require(japanese.isNotBlank() && japanese.length <= 16000 && english.isNotBlank() && english.length <= 16000)
        return UpdateRelease(channel, code, version, SITE + apk, japanese, english)
    }

    /** Compare numeric version components before the channel; a final release follows its preview. */
    private fun order(version: String): VersionOrder {
        require(version.length <= 64 && versionName.matches(version))
        val parts = version.removeSuffix("-preview").split(".").map { it.toBigInteger() }
        return VersionOrder(parts[0], parts[1], parts[2], !version.endsWith("-preview"))
    }

    /** A version key cannot overflow even for untrusted numeric metadata. */
    private data class VersionOrder(
        val major: java.math.BigInteger,
        val minor: java.math.BigInteger,
        val patch: java.math.BigInteger,
        val stable: Boolean,
    ) : Comparable<VersionOrder> {
        /** Compare semantic precedence without considering Android's installation code. */
        override fun compareTo(other: VersionOrder): Int =
            compareValuesBy(this, other, { it.major }, { it.minor }, { it.patch }, { it.stable })
    }

    /** Select the newest installable semantic release; only previews can repeat a version name. */
    fun newest(
        installed: Long,
        installedVersion: String,
        preview: Boolean,
        releases: List<UpdateRelease>,
    ): UpdateRelease? {
        val current = order(installedVersion)
        val stable = releases.filter { it.channel == UpdateChannel.STABLE }.maxOfOrNull { order(it.version) }
        return releases
            .filter { release ->
                val candidate = order(release.version)
                release.code > installed &&
                    (release.channel == UpdateChannel.STABLE || (preview && (stable == null || candidate > stable))) &&
                    (candidate > current || (candidate == current && release.channel == UpdateChannel.PREVIEW))
            }.maxWithOrNull(compareBy<UpdateRelease> { order(it.version) }.thenBy { it.code })
    }
}

/** Metadata channels have fixed URLs; input cannot select a remote host or path. */
internal enum class UpdateChannel(
    val filename: String,
) {
    STABLE("latest.json"),
    PREVIEW("preview.json"),
}

/** Validated metadata for an update; the APK is downloaded by the user's browser, never by the app. */
internal data class UpdateRelease(
    val channel: UpdateChannel,
    val code: Long,
    val version: String,
    val apkUrl: String,
    val japanese: String,
    val english: String,
)
