package me.rerere.rikkahub.utils.update

import me.rerere.rikkahub.utils.Version

/**
 * 版本名与 versionCode 的组合比较规则。
 *
 * 远程版本满足以下任一条件即视为更高：
 * - 语义化 versionName 严格高于本地；
 * - 远程与本地都提供 versionCode，且远程 versionCode 严格更高。
 *
 * 旧 release 没有 versionCode 时只比较 versionName；双方都没有 versionCode 时不会
 * 仅凭相同版本名提示更新。
 */
object UpdateVersionPolicy {
    fun isRemoteNewer(
        remoteVersion: String,
        remoteVersionCode: Int?,
        localVersion: String,
        localVersionCode: Int?,
    ): Boolean {
        val nameCompare = Version(remoteVersion).compareTo(Version(localVersion))
        if (nameCompare > 0) return true
        return remoteVersionCode != null &&
            localVersionCode != null &&
            remoteVersionCode > localVersionCode
    }

    fun isNewerThanIgnored(
        remoteVersion: String,
        remoteVersionCode: Int?,
        ignoredVersion: String,
        ignoredVersionCode: Int?,
    ): Boolean {
        val nameCompare = Version(remoteVersion).compareTo(Version(ignoredVersion))
        if (nameCompare > 0) return true
        if (nameCompare < 0) return false
        return remoteVersionCode != null &&
            ignoredVersionCode != null &&
            remoteVersionCode > ignoredVersionCode
    }

    fun shouldPrompt(
        remoteVersion: String,
        remoteVersionCode: Int?,
        localVersion: String,
        localVersionCode: Int?,
        ignoredVersion: String?,
        ignoredVersionCode: Int?,
    ): Boolean {
        if (!isRemoteNewer(remoteVersion, remoteVersionCode, localVersion, localVersionCode)) {
            return false
        }
        if (ignoredVersion == null) return true
        return isNewerThanIgnored(
            remoteVersion = remoteVersion,
            remoteVersionCode = remoteVersionCode,
            ignoredVersion = ignoredVersion,
            ignoredVersionCode = ignoredVersionCode,
        )
    }

    /** 选择多个候选 release 中的最高者：先 versionName，再 versionCode。 */
    fun compareCandidates(
        firstVersion: String,
        firstVersionCode: Int?,
        secondVersion: String,
        secondVersionCode: Int?,
    ): Int {
        val nameCompare = Version(firstVersion).compareTo(Version(secondVersion))
        if (nameCompare != 0) return nameCompare
        return (firstVersionCode ?: Int.MIN_VALUE).compareTo(secondVersionCode ?: Int.MIN_VALUE)
    }
}
