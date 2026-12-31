package com.example.collagemaker.history

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        CollageDraftEntity::class,
        DraftMediaAssetEntity::class,
        DraftAssetCrossRefEntity::class
    ],
    version = 2,
    exportSchema = true
)
abstract class CollageDatabase : RoomDatabase() {
    abstract fun draftDao(): CollageDraftDao

    companion object {
        private const val DATABASE_NAME = "collage_maker.db"

        val MIGRATION_1_2: Migration = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE collage_drafts ADD COLUMN has_video INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE collage_drafts ADD COLUMN duration_ms INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE draft_media_assets ADD COLUMN media_type TEXT NOT NULL DEFAULT 'IMAGE'")
                db.execSQL("ALTER TABLE draft_media_assets ADD COLUMN duration_ms INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE draft_media_assets ADD COLUMN has_audio INTEGER NOT NULL DEFAULT 0")
            }
        }

        fun create(context: Context): CollageDatabase =
            Room.databaseBuilder(
                context.applicationContext,
                CollageDatabase::class.java,
                DATABASE_NAME
            )
                .addMigrations(MIGRATION_1_2)
                .build()
    }
}
