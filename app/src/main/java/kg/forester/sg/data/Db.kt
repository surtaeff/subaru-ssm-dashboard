package kg.forester.sg.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

data class Trip(
    val id: Long = 0,
    val startMs: Long,
    val endMs: Long,
    val distanceKm: Double,
    val fuelL: Double,
    val cityKm: Double = 0.0,
    val cityL: Double = 0.0,
    val hwyKm: Double = 0.0,
    val hwyL: Double = 0.0,
    val mixKm: Double = 0.0,
    val mixL: Double = 0.0,
    val idleS: Double = 0.0,
    val hardAccel: Int = 0,
    val hardBrake: Int = 0,
    val maxBoostKpa: Double = 0.0,
    val maxRpm: Int = 0,
    val idleL: Double = 0.0,
    /**
     * With a gas system (ГБО): gas burnt (litres, m³ of methane), km driven on gas and the petrol that gas stands for.
     * [fuelL] stays the engine's whole burn in petrol litres, gas included: the consumption, the modes and the range
     * read the same with or without gas; the petrol that really left the tank is [petrolL].
     */
    val gasL: Double = 0.0,
    val gasKm: Double = 0.0,
    val gasEqL: Double = 0.0,
    /**
     * Km of [distanceKm] whose fuel nobody counted: a car that gives nothing to count it by, or the road covered by GPS
     * while the ECU was silent (see [kg.forester.sg.service.GpsPath]). They are left out of the average, not taken as
     * driven on nothing.
     */
    val noFuelKm: Double = 0.0,
) {
    /** Never negative: trips saved before the clock-jump fix can end before they began. */
    val durationS: Long get() = ((endMs - startMs) / 1000).coerceAtLeast(0)
    /** The km the litres belong to: what the average is counted on. */
    val fuelKm: Double get() = (distanceKm - noFuelKm).coerceAtLeast(0.0)
    /** Null without the km for it, and without litres: no car drives half a kilometre on nothing, the fuel wasn't counted. */
    val per100: Double? get() = if (fuelKm > 0.5 && fuelL > 0) fuelL / fuelKm * 100 else null
    /** The engine ran and the car hardly moved: a stop, whatever is known of its fuel. */
    val parked: Boolean get() = distanceKm <= 0.5
    /** The litres are worth showing: a trip of a car whose fuel can't be counted has none, not 0.0. */
    val fuelKnown: Boolean get() = fuelL > 0
    val avgSpeed: Double get() = if (durationS > 0) distanceKm / (durationS / 3600.0) else 0.0
    /** Petrol that left the tank: the engine's burn less what ran on gas. */
    val petrolL: Double get() = (fuelL - gasEqL).coerceAtLeast(0.0)
    /** Gas per 100 km on gas, once there are 0.5 km of it. */
    val gasPer100: Double? get() = if (gasKm > 0.5) gasL / gasKm * 100 else null
}

data class Refill(
    val id: Long = 0,
    val timeMs: Long,
    val liters: Double,
    val pricePerL: Double,
    val full: Boolean,
    val odoComputedL: Double, // computed fuel used since previous full refill
    /** Gas (ГБО) rather than petrol: litres of propane or m³ of methane, its own counters and coefficient. */
    val gas: Boolean = false,
    /** The coefficient of this fuel when the refill was added, before it calibrated anything; 0 = not known (older rows). */
    val kBefore: Double = 0.0,
)

/**
 * 10-second consumption buckets for the charts; as in [Trip], [gasEqL] is the part of [fuelL] burnt as gas, [gasL] that
 * gas, [noFuelKm] the part of [km] whose fuel wasn't counted.
 */
data class Bucket(
    val timeMs: Long, val fuelL: Double, val km: Double, val gasL: Double = 0.0, val gasEqL: Double = 0.0, val noFuelKm: Double = 0.0,
) {
    val petrolL: Double get() = (fuelL - gasEqL).coerceAtLeast(0.0)
    /** The km the litres belong to. */
    val fuelKm: Double get() = (km - noFuelKm).coerceAtLeast(0.0)
}

/** [info]: further numbers of the reading as "key=value;key=value" (parked_h, intake_c, crank_rpm, recovery_s, idle_v, rev_v…). */
data class BatteryEvent(val timeMs: Long, val type: String, val value: Double, val extra: Double, val info: String = "") {
    fun num(key: String): Double? = info.split(';').firstOrNull { it.startsWith("$key=") }?.substringAfter('=')?.toDoubleOrNull()
}

class Db(ctx: Context) : SQLiteOpenHelper(ctx, "forester.db", null, VERSION) {

    override fun onCreate(db: SQLiteDatabase) {
        CREATE.forEach(db::execSQL)
        createV2(db)
    }

    private fun createV2(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE IF NOT EXISTS battery(time INTEGER, type TEXT, value REAL, extra REAL, info TEXT DEFAULT '')")
        db.execSQL("CREATE TABLE IF NOT EXISTS volts(time INTEGER PRIMARY KEY, v REAL, running INTEGER)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) createV2(db)
        if (oldVersion < 3) db.execSQL("ALTER TABLE trips ADD COLUMN idle_l REAL DEFAULT 0")
        if (oldVersion in 2..3) db.execSQL("ALTER TABLE battery ADD COLUMN info TEXT DEFAULT ''")
        // the gas system (ГБО): columns added, nothing taken away; a column already there is left as it is (a backup
        // of version 5 written as 4 for older builds, see BACKUP_AS; a newer database stamped 5, see VERSION)
        // and the km without counted fuel (version 6), the same way
        if (oldVersion < 6) (V5_COLUMNS + V6_COLUMNS).forEach { (table, column) ->
            if (!hasColumn(db, table, column.substringBefore(' '))) db.execSQL(addColumnSql(table, column))
        }
    }

    /**
     * A database from a newer build (a backup restored into this one, or the app taken back a version): its added
     * columns don't hurt this build, which names the columns it reads. The default throws and the app can't start
     * without its data being wiped; the trips and refills are worth more than a strict version check.
     */
    override fun onDowngrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {}

    private fun hasColumn(db: SQLiteDatabase, table: String, column: String): Boolean =
        db.rawQuery("PRAGMA table_info($table)", null).use { c ->
            val name = c.getColumnIndex("name")
            var found = false
            while (c.moveToNext()) if (c.getString(name).equals(column, ignoreCase = true)) found = true
            found
        }

    companion object {
        /**
         * The schema's version. NB with the empty [onDowngrade]: a newer database opened here is stamped with this
         * version, and the newer build's own step from it runs again on it once that build is back. Every step of
         * [onUpgrade] must therefore be one that may find its work already done (look before adding, IF NOT EXISTS).
         */
        const val VERSION = 6

        /**
         * A backup's database of version [BACKUP_FROM] with no gas refills is written as version [BACKUP_AS] (see
         * Backup.write), so 1.0-beta19 and older restore it instead of failing to open it ("can't downgrade"): versions
         * 5 and 6 only add columns at the rows' ends, with defaults, and those builds read the rows by position and
         * write them by name. Gas refills would read there as petrol ones (in the journal and the calibration): a
         * database with any keeps its version (1.0-beta20 and newer open it, see [onDowngrade]). This build upgrades a
         * relabelled copy back with nothing to do (the columns are looked for first). Only from 6: a later version's
         * changes need their own check before it is relabelled.
         */
        const val BACKUP_FROM = 6
        const val BACKUP_AS = 4

        private val SQLITE_MAGIC = "SQLite format 3\u0000".toByteArray(Charsets.US_ASCII)

        /**
         * [head], a database file's first 100 bytes: its schema version (the user_version at offset 60, big-endian)
         * set to [to] when it is [from]; true when changed. Anything but a SQLite header of version [from] is left as it is.
         */
        fun relabel(head: ByteArray, from: Int, to: Int): Boolean {
            if (head.size < 100 || SQLITE_MAGIC.indices.any { head[it] != SQLITE_MAGIC[it] }) return false
            val v = (60..63).fold(0) { acc, i -> (acc shl 8) or (head[i].toInt() and 0xff) }
            if (v != from) return false
            for (i in 0..3) head[60 + i] = (to ushr (24 - 8 * i)).toByte()
            return true
        }

        /** The tables of trips, refills and the charts' buckets as a new install makes them: the columns of each version in order. */
        val CREATE = listOf(
            """CREATE TABLE trips(id INTEGER PRIMARY KEY AUTOINCREMENT, start INTEGER, end INTEGER,
               km REAL, fuel REAL, city_km REAL, city_l REAL, hwy_km REAL, hwy_l REAL, mix_km REAL, mix_l REAL,
               idle_s REAL, hard_accel INTEGER, hard_brake INTEGER, max_boost REAL, max_rpm INTEGER, idle_l REAL DEFAULT 0,
               gas_l REAL DEFAULT 0, gas_km REAL DEFAULT 0, gas_eq_l REAL DEFAULT 0, nofuel_km REAL DEFAULT 0)""",
            """CREATE TABLE refills(id INTEGER PRIMARY KEY AUTOINCREMENT, time INTEGER, liters REAL,
               price REAL, full INTEGER, computed REAL, fuel INTEGER DEFAULT 0, k REAL DEFAULT 0)""",
            "CREATE TABLE buckets(time INTEGER PRIMARY KEY, fuel REAL, km REAL, gas REAL DEFAULT 0, gas_eq REAL DEFAULT 0, nofuel_km REAL DEFAULT 0)",
        )

        /** Version 5: the gas system's columns, appended in the order [CREATE] has them. */
        val V5_COLUMNS = listOf(
            "trips" to "gas_l REAL DEFAULT 0", "trips" to "gas_km REAL DEFAULT 0", "trips" to "gas_eq_l REAL DEFAULT 0",
            "refills" to "fuel INTEGER DEFAULT 0", "refills" to "k REAL DEFAULT 0",
            "buckets" to "gas REAL DEFAULT 0", "buckets" to "gas_eq REAL DEFAULT 0",
        )

        /** Version 6: the km whose fuel wasn't counted (see [Trip.noFuelKm]); 0 on every older row, which so reads as before. */
        val V6_COLUMNS = listOf("trips" to "nofuel_km REAL DEFAULT 0", "buckets" to "nofuel_km REAL DEFAULT 0")

        fun addColumnSql(table: String, column: String) = "ALTER TABLE $table ADD COLUMN $column"

        // the queries by name, so the migration test runs them on an upgraded copy of the tables (DbMigrationTest)
        const val TRIP_COLUMNS = "id,start,end,km,fuel,city_km,city_l,hwy_km,hwy_l,mix_km,mix_l,idle_s,hard_accel,hard_brake," +
            "max_boost,max_rpm,idle_l,gas_l,gas_km,gas_eq_l,nofuel_km"
        const val REFILL_COLUMNS = "id,time,liters,price,full,computed,fuel,k"

        fun tripsSql(limit: Int) = "SELECT $TRIP_COLUMNS FROM trips ORDER BY start DESC LIMIT $limit"

        /** Newest first; [gas] null: both fuels. */
        fun refillsSql(gas: Boolean?) =
            "SELECT $REFILL_COLUMNS FROM refills" + (if (gas == null) "" else " WHERE fuel=${if (gas) 1 else 0}") + " ORDER BY time DESC, id DESC"

        /** Petrol (the engine's burn less what ran on gas) and gas from a time on. */
        const val USED_SINCE_SQL = "SELECT COALESCE(SUM(fuel-gas_eq),0), COALESCE(SUM(gas),0) FROM buckets WHERE time>=?"

        fun bucketsSql(stepMs: Long, offMs: Long) =
            "SELECT ((time+$offMs)/$stepMs)*$stepMs-$offMs AS t, SUM(fuel), SUM(km), SUM(gas), SUM(gas_eq), SUM(nofuel_km) FROM buckets WHERE time>=? GROUP BY t ORDER BY t"

        /** The km and the litres the all-time average is counted on: the trips whose fuel was counted, their km without it left out. */
        const val FUEL_TOTALS_SQL = "SELECT COALESCE(SUM(MAX(km-nofuel_km,0)),0), COALESCE(SUM(fuel),0) FROM trips WHERE fuel>0"

        /**
         * A 10 s bucket goes in by adding, in two steps (SQLite 3.22 of Android 9 has no upsert): an empty row if there
         * is none, then the sums. The same 10 s come twice when the app starts anew within them, when the clock is
         * moved and when a trip ends; a REPLACE there threw away what the first one held.
         */
        val BUCKET_ADD_SQL = listOf(
            "INSERT OR IGNORE INTO buckets(time,fuel,km,gas,gas_eq,nofuel_km) VALUES(?,0,0,0,0,0)",
            "UPDATE buckets SET fuel=fuel+?, km=km+?, gas=gas+?, gas_eq=gas_eq+?, nofuel_km=nofuel_km+? WHERE time=?",
        )

        /** The buckets before [before] merged into [step] slots: every column summed, or the gas would be lost on the way. */
        fun compactSql(step: Long, before: Long) = listOf(
            "DROP TABLE IF EXISTS agg",
            "CREATE TEMP TABLE agg AS SELECT (time/$step)*$step AS t, SUM(fuel) AS f, SUM(km) AS k, SUM(gas) AS g, SUM(gas_eq) AS ge, SUM(nofuel_km) AS nf " +
                "FROM buckets WHERE time<$before GROUP BY t",
            "DELETE FROM buckets WHERE time<$before",
            "INSERT INTO buckets(time,fuel,km,gas,gas_eq,nofuel_km) SELECT t, f, k, g, ge, nf FROM agg",
            "DROP TABLE agg",
        )
    }

    fun addBatteryEvent(e: BatteryEvent) {
        val cv = ContentValues().apply { put("time", e.timeMs); put("type", e.type); put("value", e.value); put("extra", e.extra); put("info", e.info) }
        writableDatabase.insert("battery", null, cv)
    }

    /** Removes implausible crank records (a real start always pulls the battery well below 11.5 V). */
    fun purgeBogusCranks() {
        writableDatabase.delete("battery", "type='crank' AND value>11.5", null)
        // 0 V and the like: a dead line read as volts (1.0-beta2), no battery reads that with the ECU awake
        writableDatabase.delete("battery", "type IN ('crank','resting','charging') AND value<${kg.forester.sg.service.BatteryMonitor.MIN_VALID_V}", null)
        writableDatabase.delete("volts", "v<${kg.forester.sg.service.BatteryMonitor.MIN_VALID_V}", null)
    }

    fun batteryEvents(limit: Int = 100): List<BatteryEvent> =
        readableDatabase.rawQuery("SELECT time,type,value,extra,info FROM battery ORDER BY time DESC LIMIT $limit", null).use { c ->
            val out = ArrayList<BatteryEvent>()
            while (c.moveToNext()) out += BatteryEvent(c.getLong(0), c.getString(1), c.getDouble(2), c.getDouble(3), c.getString(4) ?: "")
            out
        }

    fun addVolt(timeMs: Long, v: Double, running: Boolean) {
        val cv = ContentValues().apply { put("time", timeMs); put("v", v); put("running", if (running) 1 else 0) }
        writableDatabase.insertWithOnConflict("volts", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
    }

    /** (time, avg volts) since [fromMs] grouped by [stepMs]. */
    fun volts(fromMs: Long, stepMs: Long): List<Pair<Long, Double>> =
        readableDatabase.rawQuery(
            "SELECT (time/$stepMs)*$stepMs AS t, AVG(v) FROM volts WHERE time>=? GROUP BY t ORDER BY t",
            arrayOf(fromMs.toString())
        ).use { c ->
            val out = ArrayList<Pair<Long, Double>>()
            while (c.moveToNext()) out += c.getLong(0) to c.getDouble(1)
            out
        }

    fun upsertTrip(t: Trip): Long {
        val cv = ContentValues().apply {
            put("start", t.startMs); put("end", t.endMs); put("km", t.distanceKm); put("fuel", t.fuelL)
            put("city_km", t.cityKm); put("city_l", t.cityL); put("hwy_km", t.hwyKm); put("hwy_l", t.hwyL)
            put("mix_km", t.mixKm); put("mix_l", t.mixL); put("idle_s", t.idleS)
            put("hard_accel", t.hardAccel); put("hard_brake", t.hardBrake)
            put("max_boost", t.maxBoostKpa); put("max_rpm", t.maxRpm); put("idle_l", t.idleL)
            put("gas_l", t.gasL); put("gas_km", t.gasKm); put("gas_eq_l", t.gasEqL); put("nofuel_km", t.noFuelKm)
        }
        return if (t.id == 0L) writableDatabase.insert("trips", null, cv)
        else {
            writableDatabase.update("trips", cv, "id=?", arrayOf(t.id.toString())); t.id
        }
    }

    fun trips(limit: Int = 200): List<Trip> =
        // the columns by name: the table of an upgraded install has them in the same order, but nothing rests on that
        readableDatabase.rawQuery(tripsSql(limit), null).use { c ->
            val out = ArrayList<Trip>()
            while (c.moveToNext()) {
                out += Trip(
                    id = c.getLong(0), startMs = c.getLong(1), endMs = c.getLong(2),
                    distanceKm = c.getDouble(3), fuelL = c.getDouble(4),
                    cityKm = c.getDouble(5), cityL = c.getDouble(6), hwyKm = c.getDouble(7), hwyL = c.getDouble(8),
                    mixKm = c.getDouble(9), mixL = c.getDouble(10), idleS = c.getDouble(11),
                    hardAccel = c.getInt(12), hardBrake = c.getInt(13), maxBoostKpa = c.getDouble(14),
                    maxRpm = c.getInt(15),
                    idleL = c.getDouble(16),
                    gasL = c.getDouble(17), gasKm = c.getDouble(18), gasEqL = c.getDouble(19), noFuelKm = c.getDouble(20),
                )
            }
            out
        }

    /** Every km driven and every litre burnt: the odometer's figure. The average over them is [fuelTotals]'s. */
    fun totals(): Pair<Double, Double> =
        readableDatabase.rawQuery("SELECT COALESCE(SUM(km),0), COALESCE(SUM(fuel),0) FROM trips", null).use { c ->
            c.moveToFirst(); c.getDouble(0) to c.getDouble(1)
        }

    /** Km and litres of the all-time average: see [FUEL_TOTALS_SQL]. */
    fun fuelTotals(): Pair<Double, Double> =
        readableDatabase.rawQuery(FUEL_TOTALS_SQL, null).use { c -> c.moveToFirst(); c.getDouble(0) to c.getDouble(1) }

    /**
     * Petrol and gas burnt from [fromMs] on, by the charts' buckets (kept 35 days, by 10 min after two days): what went
     * after a refill entered with an earlier time. The bucket still being filled (up to 10 s) is not in it.
     */
    fun usedSince(fromMs: Long): Pair<Double, Double> =
        readableDatabase.rawQuery(USED_SINCE_SQL, arrayOf(fromMs.toString())).use { c -> c.moveToFirst(); c.getDouble(0).coerceAtLeast(0.0) to c.getDouble(1).coerceAtLeast(0.0) }

    private fun refillValues(r: Refill) = ContentValues().apply {
        put("time", r.timeMs); put("liters", r.liters); put("price", r.pricePerL)
        put("full", if (r.full) 1 else 0); put("computed", r.odoComputedL)
        put("fuel", if (r.gas) 1 else 0); put("k", r.kBefore)
    }

    fun addRefill(r: Refill): Long = writableDatabase.insert("refills", null, refillValues(r))

    /** The row of [r]'s id takes [r]'s values. */
    fun updateRefill(r: Refill) {
        writableDatabase.update("refills", refillValues(r), "id=?", arrayOf(r.id.toString()))
    }

    fun deleteRefill(id: Long) {
        writableDatabase.delete("refills", "id=?", arrayOf(id.toString()))
    }

    /** Newest first; [gas] null: both fuels, else that fuel's only. */
    fun refills(gas: Boolean? = null): List<Refill> =
        readableDatabase.rawQuery(refillsSql(gas), null).use { c ->
            val out = ArrayList<Refill>()
            while (c.moveToNext()) out += Refill(
                c.getLong(0), c.getLong(1), c.getDouble(2), c.getDouble(3), c.getInt(4) == 1, c.getDouble(5),
                gas = c.getInt(6) == 1, kBefore = c.getDouble(7),
            )
            out
        }

    /** Merges 10 s buckets older than [compactBefore] into 10 min ones and drops data older than [dropBefore]. */
    fun compact(compactBefore: Long, dropBefore: Long) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.delete("buckets", "time<?", arrayOf(dropBefore.toString()))
            db.delete("volts", "time<?", arrayOf(dropBefore.toString()))
            // Re-aggregate everything older than the cut-off into 10-min slots (idempotent; SQLite 3.22 has no upsert).
            compactSql(600_000L, compactBefore).forEach(db::execSQL)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    /** Adds [b] to its 10 s, on top of what is there already (see [BUCKET_ADD_SQL]). */
    fun addBucket(b: Bucket) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.execSQL(BUCKET_ADD_SQL[0], arrayOf<Any>(b.timeMs))
            db.execSQL(BUCKET_ADD_SQL[1], arrayOf<Any>(b.fuelL, b.km, b.gasL, b.gasEqL, b.noFuelKm, b.timeMs))
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    /** Buckets since [fromMs], aggregated into [stepMs] slots. */
    /** Sums per [stepMs], aligned to local time ([offMs] = time zone offset), so days start at local midnight. */
    fun buckets(fromMs: Long, stepMs: Long, offMs: Long = 0): List<Bucket> =
        readableDatabase.rawQuery(bucketsSql(stepMs, offMs), arrayOf(fromMs.toString())).use { c ->
            val out = ArrayList<Bucket>()
            while (c.moveToNext()) out += Bucket(c.getLong(0), c.getDouble(1), c.getDouble(2), c.getDouble(3), c.getDouble(4), c.getDouble(5))
            out
        }
}
