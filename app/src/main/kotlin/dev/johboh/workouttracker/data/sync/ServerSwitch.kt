package dev.johboh.workouttracker.data.sync

import androidx.room.withTransaction
import dev.johboh.workouttracker.data.db.AppDatabase
import dev.johboh.workouttracker.data.db.MetaKeys
import dev.johboh.workouttracker.data.db.OutboxKind
import dev.johboh.workouttracker.data.db.SyncMetaEntity
import dev.johboh.workouttracker.data.db.SyncState
import dev.johboh.workouttracker.data.net.ApiClient
import dev.johboh.workouttracker.data.net.ApiResult
import dev.johboh.workouttracker.data.net.HealthDto
import dev.johboh.workouttracker.data.net.WorkoutsDto
import dev.johboh.workouttracker.domain.format.DomainJson
import dev.johboh.workouttracker.domain.time.Clock
import kotlinx.serialization.Serializable

/**
 * Which server this phone has synced with, and what happens when it is another one. A workout the server had and no
 * longer has was deleted there, so it goes here too. That must never be read from a server that never had it: with
 * another server, what it does not have is sent to it first.
 */
class ServerSwitch(
    private val db: AppDatabase,
    private val clock: Clock,
    private val address: suspend () -> String,
) {
    /** [id]: from the server itself, null before 0.3.0; the same data at another address has the same. */
    @Serializable
    private data class Known(val url: String, val id: String? = null) {
        fun isAt(url: String, id: String?) = if (id != null && this.id != null) id == this.id else url == this.url
    }

    /** What is at an address, before it is used. */
    sealed interface Found {
        /** Nothing to ask about. */
        data object Fine : Found

        /** Another server, which has [there] workouts; [here] of this phone's it does not have. */
        data class Others(val there: Int, val here: Int) : Found
        data class Unusable(val message: String) : Found
    }

    suspend fun look(url: String): Found {
        val api = ApiClient({ url })
        val health = when (val h = api.call { health() }) {
            is ApiResult.Offline -> return Found.Unusable("No server answers at this address. Check the address and the connection, then try again.")
            is ApiResult.HttpError -> return Found.Unusable("What answers at this address is not a Workout Tracker server.")
            is ApiResult.Ok -> h.value
        }
        if (!health.ok) return Found.Unusable("What answers at this address is not a Workout Tracker server.")
        if (known()?.isAt(url, health.id) == true || db.workouts().count() == 0) return Found.Fine
        val there = when (val r = api.call { workouts(LIMIT) }) {
            is ApiResult.Ok -> r.value
            else -> return Found.Unusable("The server answers, but not with its workouts. Try again.")
        }
        val keys = there.keys()
        val starts = there.workouts.mapTo(HashSet()) { it.start }
        // One that starts at the same millisecond is the same one: both have it from the same file.
        val here = db.workouts().all().count { it.key !in keys && it.start !in starts }
        return if (there.workouts.isEmpty() || here == 0) Found.Fine else Found.Others(there.workouts.size, here)
    }

    /** To be called before the address is changed: apps from before 0.5.0 did not note it. */
    suspend fun remember() {
        val url = address()
        if (url.isNotEmpty() && db.syncMeta().get(MetaKeys.SERVER) == null && hasSynced()) note(Known(url))
    }

    /**
     * A sync has reached the server. The first time with another one than before, what only this phone has is queued
     * for it. Null when it can go on, else what went wrong.
     */
    suspend fun reached(api: ApiClient, health: HealthDto): SyncResult? {
        val url = address()
        val now = Known(url, health.id)
        val known = known()
        if (known == null || known.isAt(url, health.id)) {
            // A server that was updated has got an id.
            if (known != now) note(Known(url, health.id ?: known?.id))
            return null
        }
        val workouts = when (val r = api.call { workouts(LIMIT) }) {
            is ApiResult.Ok -> r.value
            is ApiResult.Offline -> return SyncResult.Offline
            is ApiResult.HttpError -> return SyncResult.Failed(r.message, r.retryable)
        }
        val templates = when (val r = api.call { templates(0) }) {
            is ApiResult.Ok -> r.value.templates.mapTo(HashSet()) { it.id }
            is ApiResult.Offline -> return SyncResult.Offline
            is ApiResult.HttpError -> return SyncResult.Failed(r.message, r.retryable)
        }
        db.withTransaction {
            queue(workouts.keys(), templates)
            note(now)
        }
        return null
    }

    private suspend fun queue(workouts: Set<String>, templates: Set<String>) {
        val outbox = db.outbox()
        val waiting = outbox.all()
        for (t in db.templates().all()) {
            if (t.deleted || t.dirty || t.id in templates) continue
            db.templates().upsert(t.copy(dirty = true, serverRev = null))
            outbox.enqueue(OutboxKind.PutTemplate, t.id, clock.now())
        }
        for (w in db.workouts().all().sortedBy { it.start }) {
            if (w.syncState != SyncState.Uploaded || w.key in workouts) continue
            // It has updated its template already. One without an id of its own was imported by the server before.
            val id = w.clientId ?: java.util.UUID.randomUUID().toString()
            val new = w.copy(key = id, clientId = id, syncState = SyncState.Queued, carried = true)
            db.workouts().put(new, db.workouts().entries(w.key).map { it.copy(workoutKey = id) })
            if (id != w.key) db.workouts().delete(listOf(w.key))
            outbox.enqueue(OutboxKind.PutWorkout, id, clock.now())
        }
        // Those that waited already come after the templates they update. What the other server refused, this one may take.
        for (i in waiting) {
            if (i.kind != OutboxKind.PutWorkout) outbox.unblock(i.id) else outbox.enqueue(OutboxKind.PutWorkout, i.key, clock.now())
        }
        for (e in db.exercises().all()) if (e.custom && !e.onlyHere) db.exercises().update(e.copy(onlyHere = true))
        listOf(MetaKeys.TEMPLATES_REV, MetaKeys.LAST_LIBRARY_SYNC, MetaKeys.LAST_HISTORY_SYNC).forEach { db.syncMeta().delete(it) }
    }

    private suspend fun known(): Known? = db.syncMeta().get(MetaKeys.SERVER)?.let { DomainJson.local.decodeFromString(Known.serializer(), it) }
        ?: address().takeIf { it.isNotEmpty() && hasSynced() }?.let { Known(it) }

    private suspend fun hasSynced() = db.syncMeta().get(MetaKeys.LAST_HISTORY_SYNC) != null || db.syncMeta().get(MetaKeys.TEMPLATES_REV) != null

    private suspend fun note(k: Known) = db.syncMeta().put(SyncMetaEntity(MetaKeys.SERVER, DomainJson.local.encodeToString(Known.serializer(), k)))

    private fun WorkoutsDto.keys(): Set<String> = workouts.mapTo(HashSet()) { it.clientId ?: dev.johboh.workouttracker.data.db.WorkoutEntity.importedKey(it.start) }

    private companion object {
        const val LIMIT = 100_000
    }
}
