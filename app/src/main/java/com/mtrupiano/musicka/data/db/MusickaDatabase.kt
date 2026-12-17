package com.mtrupiano.musicka.data.db

import android.content.Context
import androidx.room.AutoMigration
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [SourceEntity::class, TrackEntity::class, PlaylistEntity::class, PlaylistEntryEntity::class, TrustedNetworkEntity::class],
    version = 5,
    exportSchema = true,
    autoMigrations = [AutoMigration(from = 1, to = 2), AutoMigration(from = 2, to = 3), AutoMigration(from = 4, to = 5)],
)
abstract class MusickaDatabase : RoomDatabase() {
    abstract fun sourceDao(): SourceDao
    abstract fun trackDao(): TrackDao
    abstract fun playlistDao(): PlaylistDao

    companion object {
        fun create(context: Context): MusickaDatabase =
            Room.databaseBuilder(context, MusickaDatabase::class.java, "musicka.db")
                .addMigrations(MIGRATION_3_4)
                .build()

        /** Moves each source's single trusted network into [TrustedNetworkEntity] rows. */
        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(CREATE_TRUSTED_NETWORKS)
                db.execSQL(
                    """
                    INSERT INTO trusted_networks (sourceId, networkId, label, addedAt)
                    SELECT id, trustedNetwork, COALESCE(trustedNetworkLabel, 'the network it was added on'), 0
                    FROM sources WHERE trustedNetwork IS NOT NULL
                    """.trimIndent()
                )
                // In place rather than rebuilding the table, which could cascade-delete tracks.
                db.execSQL("ALTER TABLE sources DROP COLUMN trustedNetwork")
                db.execSQL("ALTER TABLE sources DROP COLUMN trustedNetworkLabel")
            }
        }

        // Must match the exported schema (schemas/.../4.json) exactly, or Room rejects the migration.
        private const val CREATE_TRUSTED_NETWORKS = "CREATE TABLE IF NOT EXISTS `trusted_networks` (" +
            "`sourceId` INTEGER NOT NULL, `networkId` TEXT NOT NULL, `label` TEXT NOT NULL, `addedAt` INTEGER NOT NULL, " +
            "PRIMARY KEY(`sourceId`, `networkId`), " +
            "FOREIGN KEY(`sourceId`) REFERENCES `sources`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )"
    }
}
