package com.timecue.tv.usage

class ForegroundResolver(private val ignoredPackages: () -> Set<String> = { emptySet() }) {
    data class UsageEvidence(
        val pkg: String,
        val wallMs: Long,
        val pausedSince: Boolean,
    )

    var current: String? = null
        private set
    private var evidenceWallMs = Long.MIN_VALUE

    fun onWindowChanged(pkg: String, isActivity: Boolean, wallMs: Long): String? {
        if (!isActivity || pkg in ignoredPackages()) return current
        current = pkg
        evidenceWallMs = wallMs
        return current
    }

    fun onUsageEvidence(evidence: UsageEvidence?): String? {
        if (evidence == null || evidence.wallMs <= evidenceWallMs) return current
        current = if (evidence.pausedSince) null else evidence.pkg
        evidenceWallMs = evidence.wallMs
        return current
    }

    fun reset() {
        current = null
        evidenceWallMs = Long.MIN_VALUE
    }
}
