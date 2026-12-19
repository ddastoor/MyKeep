package com.example.domain

/**
 * Line-based diff used to preview what restoring an earlier version would change.
 */
object VersionDiff {

    enum class Kind { SAME, ADDED, REMOVED }

    data class Line(val kind: Kind, val text: String)

    data class Summary(val added: Int, val removed: Int) {
        val isUnchanged: Boolean get() = added == 0 && removed == 0
    }

    /** Longest-common-subsequence diff from [old] to [new]. Inputs are capped to keep it cheap. */
    fun diffLines(old: String, new: String, maxLines: Int = 400): List<Line> {
        val a = old.lines().take(maxLines)
        val b = new.lines().take(maxLines)
        val n = a.size
        val m = b.size
        val lcs = Array(n + 1) { IntArray(m + 1) }
        for (i in n - 1 downTo 0) {
            for (j in m - 1 downTo 0) {
                lcs[i][j] = if (a[i] == b[j]) lcs[i + 1][j + 1] + 1 else maxOf(lcs[i + 1][j], lcs[i][j + 1])
            }
        }
        val out = mutableListOf<Line>()
        var i = 0
        var j = 0
        while (i < n && j < m) {
            when {
                a[i] == b[j] -> { out.add(Line(Kind.SAME, a[i])); i++; j++ }
                lcs[i + 1][j] >= lcs[i][j + 1] -> { out.add(Line(Kind.REMOVED, a[i])); i++ }
                else -> { out.add(Line(Kind.ADDED, b[j])); j++ }
            }
        }
        while (i < n) out.add(Line(Kind.REMOVED, a[i++]))
        while (j < m) out.add(Line(Kind.ADDED, b[j++]))
        return out
    }

    fun summarize(lines: List<Line>): Summary =
        Summary(added = lines.count { it.kind == Kind.ADDED }, removed = lines.count { it.kind == Kind.REMOVED })
}
