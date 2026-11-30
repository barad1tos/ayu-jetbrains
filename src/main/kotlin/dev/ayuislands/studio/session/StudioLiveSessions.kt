package dev.ayuislands.studio.session

import dev.ayuislands.studio.model.StudioList
import dev.ayuislands.studio.model.StudioSessionRecord

/** Open Settings views publish immutable drafts independently of the recovery journal. */
internal class StudioLiveSessions {
    private val sessions = mutableMapOf<Registration, StudioSessionRecord>()

    fun track(session: StudioSessionRecord): Registration =
        synchronized(sessions) {
            Registration().also { sessions[it] = session }
        }

    fun snapshot(): StudioList<StudioSessionRecord> = synchronized(sessions) { StudioList(sessions.values) }

    fun attachedIds(): Set<String> = synchronized(sessions) { sessions.values.map { it.id }.toSet() }

    inner class Registration : AutoCloseable {
        fun update(session: StudioSessionRecord) {
            synchronized(sessions) {
                sessions.replace(this, session)
            }
        }

        override fun close() {
            synchronized(sessions) {
                sessions.remove(this)
            }
        }
    }
}
