package com.hypr.obsync.data.local

import androidx.room.migration.Migration

/**
 * Explicit Room database migrations for [ObsyncDatabase].
 *
 * Never re-enable destructive fallback migrations in production builds: users
 * store vault links, sync logs, and conflict snapshots in `obsync.db`.
 * Add every future `vN -> vN+1` [Migration] to [ALL] and verify against
 * `app/schemas/com.hypr.obsync.data.local.ObsyncDatabase/<N>.json`.
 */
object ObsyncDatabaseMigrations {
    val ALL: Array<Migration> = emptyArray()
}
