package dev.johboh.workouttracker.data.repo

import androidx.room.withTransaction
import dev.johboh.workouttracker.data.db.ActiveSessionEntity
import dev.johboh.workouttracker.data.db.AppDatabase
import dev.johboh.workouttracker.data.diagnostics.DiagnosticsLog
import dev.johboh.workouttracker.data.diagnostics.SessionChanges
import dev.johboh.workouttracker.domain.format.DomainJson
import dev.johboh.workouttracker.domain.model.Session
import dev.johboh.workouttracker.domain.model.SessionMode
import dev.johboh.workouttracker.domain.time.Clock
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * The single active session. Every change reads the row, applies a pure SessionOps function and
 * writes it back in one transaction under a mutex; screens show only what Room emits, so nothing
 * looks saved before it is on disk.
 */
class SessionRepo(private val db: AppDatabase, private val clock: Clock) {
    private val dao = db.activeSession()
    private val mutex = Mutex()

    val session: Flow<Session?> = dao.observe().map { it?.let(::decode) }.distinctUntilChanged()

    suspend fun current(): Session? = dao.get()?.let(::decode)

    /** Starts a session. False if one exists already: there is never a second one. */
    suspend fun start(s: Session): Boolean = mutex.withLock {
        db.withTransaction {
            if (dao.get() != null) return@withTransaction false
            dao.insert(row(s, revision = 0))
            DiagnosticsLog.log("workout") { SessionChanges.started(s) }
            true
        }
    }

    /** Applies [op] to the session and stores the result. Returns the new session, or null if none. */
    suspend fun update(op: (Session) -> Session): Session? = mutex.withLock {
        db.withTransaction {
            val current = dao.get() ?: return@withTransaction null
            val s = decode(current)
            val out = op(s)
            if (out !== s && out != s) {
                dao.update(row(out, current.revision + 1))
                if (DiagnosticsLog.on) SessionChanges.of(s, out).forEach { DiagnosticsLog.write("workout", it) }
            }
            out
        }
    }

    /** Ends the session without saving anything. */
    suspend fun discard() = mutex.withLock {
        dao.delete()
        DiagnosticsLog.log("workout") { "Discarded" }
    }

    /**
     * Runs [block] with the session inside the session lock and a transaction, for the finish: the
     * workout is written and the session removed atomically.
     */
    suspend fun <T> finish(block: suspend (Session) -> T): T? = mutex.withLock {
        db.withTransaction {
            val current = dao.get() ?: return@withTransaction null
            val result = block(decode(current))
            dao.delete()
            DiagnosticsLog.log("workout") { "Finished" }
            result
        }
    }

    private fun row(s: Session, revision: Long) = ActiveSessionEntity(
        clientId = s.clientId,
        mode = if (s.mode is SessionMode.Edit) "edit" else "live",
        body = DomainJson.local.encodeToString(Session.serializer(), s),
        revision = revision,
        updatedAt = clock.now(),
    )

    private fun decode(e: ActiveSessionEntity): Session = DomainJson.local.decodeFromString(Session.serializer(), e.body)
}
