package com.mtrupiano.musicka.data.db

import android.content.Context
import androidx.room.AutoMigration
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [SourceEntity::class, TrackEntity::class, PlaylistEntity::class, PlaylistEntryEntity::class],
    version = 3,
    exportSchema = true,
    autoMigrations = [AutoMigration(from = 1, to = 2), AutoMigration(from = 2, to = 3)],
)
abstract class MusickaDatabase : RoomDatabase() {
    abstract fun sourceDao(): SourceDao
    abstract fun trackDao(): TrackDao
    abstract fun playlistDao(): PlaylistDao

    companion object {
        fun create(context: Context): MusickaDatabase =
            Room.databaseBuilder(context, MusickaDatabase::class.java, "musicka.db").build()
    }
}
