package app.recorder.domain

/** A piece of the original timeline, in frames. The list always covers [0, total) without gaps. */
data class Seg(val start: Long, val end: Long, val keep: Boolean = true) {
    val length get() = end - start
}

/** Pure edit operations used by the editor. Every call returns a new list so undo is just keeping the old one. */
object SegmentOps {
    fun whole(total: Long) = listOf(Seg(0, total))

    fun split(list: List<Seg>, at: Long): List<Seg> = list.flatMap { s ->
        if (at > s.start && at < s.end) listOf(s.copy(end = at), s.copy(start = at)) else listOf(s)
    }

    /** Keep only [from, to]; everything outside is marked removed. */
    fun trim(list: List<Seg>, from: Long, to: Long): List<Seg> {
        val a = minOf(from, to); val b = maxOf(from, to)
        return split(split(list, a), b).map { s -> if (s.start >= a && s.end <= b) s else s.copy(keep = false) }
    }

    /** Flip keep/remove for the piece that contains [at]. */
    fun toggleAt(list: List<Seg>, at: Long): List<Seg> =
        list.map { s -> if (at >= s.start && at < s.end) s.copy(keep = !s.keep) else s }

    fun keptFrames(list: List<Seg>): Long = list.filter { it.keep }.sumOf { it.length }

    /** Adjacent pieces with the same flag merge, so repeated edits do not pile up. */
    fun normalized(list: List<Seg>): List<Seg> {
        val out = ArrayList<Seg>()
        for (s in list) {
            val last = out.lastOrNull()
            if (last != null && last.keep == s.keep && last.end == s.start) out[out.size - 1] = last.copy(end = s.end) else out += s
        }
        return out
    }
}
