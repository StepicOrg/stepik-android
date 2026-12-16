package org.stepik.android.migration_wrapper

import androidx.sqlite.db.SupportSQLiteDatabase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.stepic.droid.storage.migration.MigrationFrom81To82
import org.stepic.droid.storage.structure.DbStructureCourse

class MigrationWrapperFrom81To82 : MigrationWrapper(MigrationFrom81To82) {
    private val courseId = -3924L

    override fun beforeTest(db: SupportSQLiteDatabase) {
        db.execSQL(
            "INSERT INTO ${DbStructureCourse.TABLE_NAME} (${DbStructureCourse.Columns.ID}) VALUES (?)",
            arrayOf(courseId)
        )
    }

    override fun afterTest(db: SupportSQLiteDatabase) {
        db.query(
            "SELECT ${DbStructureCourse.Columns.PRODUCT_KIND} FROM ${DbStructureCourse.TABLE_NAME} WHERE ${DbStructureCourse.Columns.ID} = ?",
            arrayOf(courseId)
        ).use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("plain", cursor.getString(0))
        }
    }
}