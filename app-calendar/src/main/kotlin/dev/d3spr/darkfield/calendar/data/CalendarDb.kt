package dev.d3spr.darkfield.calendar.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

/**
 * The app's own calendar database, private to the app: no provider, no
 * account, nothing synced. Events keep their series as an RRULE plus a list
 * of removed occurrences, and [Recurrence] expands them on read.
 */
internal class CalendarDb(context: Context) : SQLiteOpenHelper(context, NAME, null, VERSION) {

    override fun onConfigure(db: SQLiteDatabase) {
        db.setForeignKeyConstraintsEnabled(true)
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE calendars (
                _id INTEGER PRIMARY KEY,
                name TEXT NOT NULL,
                color INTEGER NOT NULL,
                position INTEGER NOT NULL DEFAULT 0
            )""",
        )
        db.execSQL(
            """CREATE TABLE events (
                _id INTEGER PRIMARY KEY,
                calendar_id INTEGER NOT NULL REFERENCES calendars(_id),
                title TEXT NOT NULL,
                all_day INTEGER NOT NULL,
                start INTEGER NOT NULL,
                `end` INTEGER NOT NULL,
                tz TEXT NOT NULL,
                rrule TEXT,
                location TEXT,
                description TEXT,
                reminders TEXT NOT NULL DEFAULT '',
                last_end INTEGER,
                uid TEXT
            )""",
        )
        db.execSQL("CREATE INDEX events_window ON events(start, last_end)")
        db.execSQL("CREATE INDEX events_uid ON events(uid)")
        db.execSQL(
            """CREATE TABLE exdates (
                event_id INTEGER NOT NULL REFERENCES events(_id) ON DELETE CASCADE,
                at INTEGER NOT NULL,
                PRIMARY KEY (event_id, at)
            )""",
        )
        // One calendar to start with, so quick add works straight away.
        db.insert("calendars", null, ContentValues().apply {
            put("name", "Personal")
            put("color", 0xFF8EC5FF.toInt())
            put("position", 0)
        })
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) {
            // UIDs for .ics import and export; existing events get random ones.
            db.execSQL("ALTER TABLE events ADD COLUMN uid TEXT")
            db.execSQL("UPDATE events SET uid = lower(hex(randomblob(16))) || '@darkfield'")
            db.execSQL("CREATE INDEX events_uid ON events(uid)")
        }
    }

    companion object {
        const val NAME = "calendar.db"
        private const val VERSION = 2
    }
}
