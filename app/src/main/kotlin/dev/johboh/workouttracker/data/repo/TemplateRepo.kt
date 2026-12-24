package dev.johboh.workouttracker.data.repo

import androidx.room.withTransaction
import dev.johboh.workouttracker.data.db.AppDatabase
import dev.johboh.workouttracker.data.db.MetaKeys
import dev.johboh.workouttracker.data.db.OutboxKind
import dev.johboh.workouttracker.data.db.SyncMetaEntity
import dev.johboh.workouttracker.data.db.TemplateEntity
import dev.johboh.workouttracker.data.net.ServerTemplateDto
import dev.johboh.workouttracker.domain.format.DomainJson
import dev.johboh.workouttracker.domain.model.Template
import dev.johboh.workouttracker.domain.time.Clock
import java.util.UUID
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

/** A template as the UI lists it. */
data class TemplateItem(
    val id: String,
    val template: Template,
    val lastUsedAt: Long?,
    val updatedAt: Long,
    /** Changed here and not yet on the server. */
    val pending: Boolean,
)

/**
 * The user's saved workouts. Every local change is written together with its outbox item in one
 * transaction, so nothing is lost if the app dies before the sync.
 */
class TemplateRepo(private val db: AppDatabase, private val clock: Clock) {
    private val dao = db.templates()
    private val outbox = db.outbox()

    fun observeAll(): Flow<List<TemplateItem>> = dao.observeLive().map { list -> list.map { it.item() } }

    fun observe(id: String): Flow<TemplateItem?> = dao.observe(id).map { it?.item() }

    fun observeCount(): Flow<Int> = dao.observeCount()

    suspend fun get(id: String): TemplateItem? = dao.get(id)?.takeUnless { it.deleted }?.item()

    /** Creates ([id] null) or replaces a template, and queues the upload. Returns the id. */
    suspend fun save(id: String?, template: Template): String = db.withTransaction {
        val key = id ?: newId()
        val old = dao.get(key)
        // A local edit means the last carry-over can no longer be undone; a new template has none.
        val body = template.copy(canUndo = false, lastDone = template.lastDone.takeIf { old != null })
        dao.upsert(
            TemplateEntity(
                id = key,
                name = template.name,
                body = encode(body),
                serverRev = old?.serverRev,
                dirty = true,
                deleted = false,
                lastUsedAt = old?.lastUsedAt,
                updatedAt = clock.now(),
                version = (old?.version ?: 0) + 1,
            ),
        )
        outbox.enqueue(OutboxKind.PutTemplate, key, clock.now())
        key
    }

    /** A copy named "<name> (copy)". Returns the new id. */
    suspend fun duplicate(id: String): String? {
        val t = get(id)?.template ?: return null
        return save(null, t.copy(name = "${t.name} (copy)"))
    }

    /** Hides the template at once and queues the DELETE; the row goes when the server confirms. */
    suspend fun delete(id: String) = db.withTransaction {
        val old = dao.get(id) ?: return@withTransaction
        dao.upsert(old.copy(deleted = true, dirty = true, updatedAt = clock.now(), version = old.version + 1))
        outbox.enqueue(OutboxKind.DeleteTemplate, id, clock.now())
    }

    suspend fun markUsed(id: String) = dao.setLastUsed(id, clock.now())

    /** A live template's name and server revision (null until first pushed). */
    data class Rev(val name: String, val rev: Long?)

    /** Every live template's revision, by id: to see what a sync brought. */
    suspend fun revisions(): Map<String, Rev> = dao.observeLive().first().associate { it.id to Rev(it.name, it.serverRev) }

    // ---------------------------------------------------------------- for the sync

    /** The local row, deleted or not. */
    suspend fun entity(id: String): TemplateEntity? = dao.get(id)

    suspend fun pushed(id: String, rev: Long, version: Int) = dao.markPushed(id, rev, version)

    /** The server confirmed a DELETE: drop the row, unless it was recreated meanwhile. */
    suspend fun deleteConfirmed(id: String) = db.withTransaction {
        if (dao.get(id)?.deleted == true) dao.deleteById(id)
    }

    /**
     * Applies `GET /templates?since_rev=` in one transaction with the new revision. Local copies with
     * changes not yet pushed are left alone; a tombstone removes a clean local copy.
     */
    suspend fun applyServer(templates: List<ServerTemplateDto>, rev: Long) = db.withTransaction {
        for (st in templates) {
            val local = dao.get(st.id)
            if (local?.dirty == true) continue
            val t = st.template()
            if (t == null) {
                if (local != null) dao.deleteById(st.id)
                continue
            }
            dao.upsert(
                TemplateEntity(
                    id = st.id,
                    name = t.name,
                    body = encode(t),
                    serverRev = st.rev,
                    dirty = false,
                    deleted = false,
                    lastUsedAt = local?.lastUsedAt,
                    updatedAt = local?.updatedAt ?: clock.now(),
                    version = local?.version ?: 0,
                ),
            )
        }
        db.syncMeta().put(SyncMetaEntity(MetaKeys.TEMPLATES_REV, rev.toString()))
    }

    companion object {
        fun newId(): String = UUID.randomUUID().toString()

        fun encode(t: Template): String = DomainJson.template.encodeToString(Template.serializer(), t)

        fun decode(body: String): Template = DomainJson.template.decodeFromString(Template.serializer(), body)

        private fun TemplateEntity.item() = TemplateItem(id, decode(body), lastUsedAt, updatedAt, dirty)
    }
}
