---
name: wealth-db-migration
description: Safely change the Wealth Tracker Room schema (add/alter a column, entity or table in WealthDatabase) without losing the owner's financial data. Use for any edit to an @Entity, @Dao query shape, or version in tools/wealthtracker/data/db.
---

# Wealth Tracker schema change

`WealthDatabase` (`wealth_tracker_database`) holds real portfolio history. Data loss is unacceptable; there is no destructive fallback on upgrade.

1. **Read first**: `tools/wealthtracker/data/db/WealthDatabase.kt` (current `version`, existing `MIGRATION_x_y` objects) and the latest `app/schemas/com.prajwal.utilities.tools.wealthtracker.data.db.WealthDatabase/<version>.json`.
2. **Change the entity** (`HoldingEntity`, `AssetSnapshotEntity`, `TransactionEntity`, `DividendEventEntity`, …). New columns need a Kotlin default **and** must be `NOT NULL DEFAULT …` (or nullable) in SQL so existing rows migrate.
3. **Bump `version`** by exactly one.
4. **Write `MIGRATION_<old>_<new>`** next to the others, using backtick-quoted identifiers like the existing ones, e.g.
   ```kotlin
   private val MIGRATION_11_12 = object : Migration(11, 12) {
       override fun migrate(db: SupportSQLiteDatabase) {
           db.execSQL("ALTER TABLE `holdings` ADD COLUMN `foo` REAL NOT NULL DEFAULT 0.0")
       }
   }
   ```
   SQLite can't drop/alter columns in place: for those, create a new table, copy, drop, rename — inside the migration.
5. **Register it** in `.addMigrations(...)` in `getDatabase`.
6. **Build** so KSP exports the new schema: `JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home" ./gradlew assembleDebug`. Confirm `app/schemas/.../<new>.json` was created and compare it with the previous one — the column types, nullability and defaults in the JSON must match what your migration SQL produces, or Room will throw at startup.
7. **Backup/restore**: if the change adds data the user would miss after a restore, update `data/BackupModels.kt` (`WealthBackup`) and the export/import code in the repository. New backup fields must have defaults so older backup files still import.
8. **Tests**: `./gradlew testDebugUnitTest`. Update any test fixtures that construct the changed entity.
9. Tell the user the version bump and that the migration runs on next app launch on their phone; suggest taking an in-app backup before installing.
