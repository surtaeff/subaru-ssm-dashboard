package kg.forester.sg

import kg.forester.sg.data.Db
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.util.Properties

/**
 * The database of 1.0-beta19 (version 4) upgraded to version 5 (the gas system's columns) and 6 (the km without counted
 * fuel): the trips and refills stay, the tables come out as a new install makes them, and every query of [Db] runs on
 * them; the same from 1.0-beta27's version 5. Runs the SQL through the sqlite3 tool (the SDK's platform-tools, or the system's); skipped where there is none.
 */
class DbMigrationTest {
    private val sqlite: String? by lazy {
        val sdk = listOf(File("local.properties"), File("../local.properties")).firstOrNull { it.exists() }?.let { f ->
            Properties().apply { f.inputStream().use(::load) }.getProperty("sdk.dir")
        } ?: System.getenv("ANDROID_HOME") ?: System.getenv("ANDROID_SDK_ROOT")
        listOfNotNull(sdk?.let { "$it/platform-tools/sqlite3" }, "/usr/bin/sqlite3", "/usr/local/bin/sqlite3", "/opt/homebrew/bin/sqlite3")
            .firstOrNull { File(it).canExecute() }
    }

    /** Runs [sql] on [db]; what it prints. Fails on any SQL error. */
    private fun run(db: File, sql: String): String {
        val p = ProcessBuilder(sqlite, "-batch", "-bail", db.path).redirectErrorStream(true).start()
        p.outputStream.bufferedWriter().use { it.write(sql.trimEnd().let { s -> if (s.endsWith(";")) s else "$s;" }) }
        val out = p.inputStream.bufferedReader().readText().trim()
        assertEquals("sqlite3 failed on: $sql\n$out", 0, p.waitFor())
        assertTrue(out, !out.contains("Error", ignoreCase = true))
        return out
    }

    private fun temp(): File = File.createTempFile("forester", ".db").apply { delete(); deleteOnExit() }

    private fun schema(db: File, table: String) = run(db, "PRAGMA table_info($table)")

    /** The tables as 1.0-beta19 made them on a new install (Db.onCreate of version 4). */
    private val v4 = listOf(
        """CREATE TABLE trips(id INTEGER PRIMARY KEY AUTOINCREMENT, start INTEGER, end INTEGER,
               km REAL, fuel REAL, city_km REAL, city_l REAL, hwy_km REAL, hwy_l REAL, mix_km REAL, mix_l REAL,
               idle_s REAL, hard_accel INTEGER, hard_brake INTEGER, max_boost REAL, max_rpm INTEGER, idle_l REAL DEFAULT 0)""",
        """CREATE TABLE refills(id INTEGER PRIMARY KEY AUTOINCREMENT, time INTEGER, liters REAL,
               price REAL, full INTEGER, computed REAL)""",
        "CREATE TABLE buckets(time INTEGER PRIMARY KEY, fuel REAL, km REAL)",
        "CREATE TABLE IF NOT EXISTS battery(time INTEGER, type TEXT, value REAL, extra REAL, info TEXT DEFAULT '')",
        "CREATE TABLE IF NOT EXISTS volts(time INTEGER PRIMARY KEY, v REAL, running INTEGER)",
    )

    /** What onUpgrade runs from version 4: the gas system's columns and the km without fuel. */
    private val upgrade = (Db.V5_COLUMNS + Db.V6_COLUMNS).joinToString(";\n") { (t, c) -> Db.addColumnSql(t, c) }
    /** And from version 5 (1.0-beta20 to beta27), whose columns are there already. */
    private val from5 = Db.V6_COLUMNS.joinToString(";\n") { (t, c) -> Db.addColumnSql(t, c) }

    private fun oldWithData(): File {
        val f = temp()
        run(f, v4.joinToString(";\n"))
        run(
            f, """
            INSERT INTO trips(start,end,km,fuel,city_km,city_l,hwy_km,hwy_l,mix_km,mix_l,idle_s,hard_accel,hard_brake,max_boost,max_rpm,idle_l)
                VALUES (1000,2000,42.5,3.5,10,1,30,2,2.5,0.5,60,1,0,80,5200,0.1);
            INSERT INTO refills(time,liters,price,full,computed) VALUES (1500,45.2,62.5,1,0), (2500,20,63,0,30.4);
            INSERT INTO buckets(time,fuel,km) VALUES (10000,0.02,0.2), (20000,0.03,0.3)
            """,
        )
        return f
    }

    @Test fun anUpgradedDatabaseIsWhatANewInstallMakes() {
        assumeTrue("no sqlite3 tool here", sqlite != null)
        val old = oldWithData()
        run(old, upgrade)
        val fresh = temp()
        run(fresh, Db.CREATE.joinToString(";\n"))
        for (t in listOf("trips", "refills", "buckets")) assertEquals(t, schema(fresh, t), schema(old, t))
    }

    @Test fun theTripsAndRefillsStayAndTheNewColumnsAreZero() {
        assumeTrue("no sqlite3 tool here", sqlite != null)
        val old = oldWithData()
        run(old, upgrade)
        assertEquals("1|1000|42.5|3.5|5200|0.1", run(old, "SELECT id,start,km,fuel,max_rpm,idle_l FROM trips"))
        assertEquals("1", run(old, "SELECT COUNT(*) FROM trips WHERE gas_l=0 AND gas_km=0 AND gas_eq_l=0"))
        assertEquals("1|1500|45.2|1\n2|2500|20.0|0", run(old, "SELECT id,time,liters,full FROM refills ORDER BY id"))
        // every old refill is petrol, with no coefficient kept
        assertEquals("2", run(old, "SELECT COUNT(*) FROM refills WHERE fuel=0 AND k=0"))
        assertEquals("2", run(old, "SELECT COUNT(*) FROM buckets WHERE gas=0 AND gas_eq=0"))
        // the app's queries read it: petrol refills are all of them, gas ones none
        assertEquals(2, run(old, Db.refillsSql(false)).lines().size)
        assertEquals("", run(old, Db.refillsSql(true)))
        assertEquals(1, run(old, Db.tripsSql(10)).lines().size)
        assertEquals("42.5|3.5|1", run(old, "SELECT SUM(km), SUM(fuel), SUM(gas_l) = 0 FROM trips"))
    }

    /** A database of 1.0-beta27: its trips read after the upgrade as they did before it. */
    @Test fun aVersionFiveDatabaseGetsTheKmWithoutFuel() {
        assumeTrue("no sqlite3 tool here", sqlite != null)
        val db = oldWithData()
        run(db, Db.V5_COLUMNS.joinToString(";\n") { (t, c) -> Db.addColumnSql(t, c) })
        run(db, "INSERT INTO trips(start,end,km,fuel,gas_l,gas_km,gas_eq_l) VALUES (3000,4000,10,1.2,0.5,4,0.4)")
        val before = run(db, "SELECT id,start,end,km,fuel,gas_l,gas_km,gas_eq_l FROM trips ORDER BY id")
        run(db, from5)
        assertEquals(before, run(db, "SELECT id,start,end,km,fuel,gas_l,gas_km,gas_eq_l FROM trips ORDER BY id"))
        assertEquals("0", run(db, "SELECT COUNT(*) FROM trips WHERE nofuel_km<>0"))
        assertEquals("0", run(db, "SELECT COUNT(*) FROM buckets WHERE nofuel_km<>0"))
        val fresh = temp()
        run(fresh, Db.CREATE.joinToString(";\n"))
        for (t in listOf("trips", "refills", "buckets")) assertEquals(t, schema(fresh, t), schema(db, t))
        // the trip's 21 columns in the order Db.trips reads them, the new one last
        assertEquals(21, run(db, Db.tripsSql(1)).split('|').size)
        assertEquals("0.0", run(db, Db.tripsSql(1)).split('|').last())
    }

    @Test fun theAllTimeAverageLeavesOutKmWithoutFuel() {
        assumeTrue("no sqlite3 tool here", sqlite != null)
        val db = temp()
        run(db, Db.CREATE.joinToString(";\n"))
        run(db, "INSERT INTO trips(start,end,km,fuel,nofuel_km) VALUES (1,2,101.3,11,1.3), (3,4,50,0,50), (5,6,30,0,0)")
        assertEquals(listOf(100.0, 11.0), run(db, Db.FUEL_TOTALS_SQL).split('|').map { it.toDouble() })
    }

    /** Ten seconds that come twice (an app started anew, a clock set, a trip ended): both parts stay. It was a REPLACE. */
    @Test fun aBucketAddsToWhatIsThere() {
        assumeTrue("no sqlite3 tool here", sqlite != null)
        val db = temp()
        run(db, Db.CREATE.joinToString(";\n"))
        fun add(time: Long, vararg v: Double) {
            val (insert, update) = Db.BUCKET_ADD_SQL
            run(db, insert.replace("?", "$time"))
            run(db, (v.map { "$it" } + "$time").fold(update) { q, x -> q.replaceFirst("?", x) })
        }
        add(10_000, 0.02, 0.2, 0.0, 0.0, 0.0)
        add(10_000, 0.01, 0.1, 0.036, 0.005, 0.05)
        add(20_000, 0.03, 0.3, 0.0, 0.0, 0.0)
        val rows = run(db, "SELECT time,fuel,km,gas,gas_eq,nofuel_km FROM buckets ORDER BY time").lines().map { r -> r.split('|').map { it.toDouble() } }
        assertEquals(2, rows.size)
        listOf(10_000.0, 0.03, 0.3, 0.036, 0.005, 0.05).forEachIndexed { i, x -> assertEquals("column $i", x, rows[0][i], 1e-9) }
        listOf(20_000.0, 0.03, 0.3, 0.0, 0.0, 0.0).forEachIndexed { i, x -> assertEquals("column $i", x, rows[1][i], 1e-9) }
    }

    @Test fun theUpgradeIsAnAddOnlyAndRunsOnce() {
        assumeTrue("no sqlite3 tool here", sqlite != null)
        val old = oldWithData()
        run(old, upgrade)
        // nothing dropped or renamed: every statement adds a column
        assertTrue((Db.V5_COLUMNS + Db.V6_COLUMNS).all { (t, c) -> Db.addColumnSql(t, c).startsWith("ALTER TABLE $t ADD COLUMN ") && "DEFAULT 0" in c })
        // the helper skips a column already there (onUpgrade checks PRAGMA table_info first): running it twice would fail
        val again = runCatching { run(old, upgrade) }
        assertTrue("a second ALTER must fail, which is why onUpgrade looks first", again.isFailure)
    }

    @Test fun theQueriesOnTheBucketsKeepTheGas() {
        assumeTrue("no sqlite3 tool here", sqlite != null)
        val db = temp()
        run(db, Db.CREATE.joinToString(";\n"))
        run(
            db, """
            INSERT INTO buckets(time,fuel,km,gas,gas_eq,nofuel_km) VALUES (10000,0.02,0.2,0,0,0.1), (20000,0.03,0.3,0.036,0.03,0), (700000,0.05,0.5,0.06,0.05,0.2)
            """,
        )
        // petrol = the engine's burn less what ran on gas; gas as burnt
        val (petrol, gas) = run(db, Db.USED_SINCE_SQL.replace("?", "0")).split('|').map { it.toDouble() }
        assertEquals(0.02, petrol, 1e-9)
        assertEquals(0.096, gas, 1e-9)
        run(db, Db.compactSql(600_000L, 600_000L).joinToString(";\n"))
        // the two old 10 s buckets became one 10 min bucket, the gas summed with the rest
        assertEquals("0|2", run(db, "SELECT MIN(time), COUNT(*) FROM buckets"))
        val row = run(db, "SELECT fuel,km,gas,gas_eq,nofuel_km FROM buckets WHERE time=0").split('|').map { it.toDouble() }
        assertEquals(listOf(0.05, 0.5, 0.036, 0.03, 0.1), row.map { Math.round(it * 1e6) / 1e6 })
        // the charts' days: one row of time and the five sums
        val day = run(db, Db.bucketsSql(86_400_000L, 0).replace("?", "0")).lines()
        assertEquals(1, day.size)
        assertEquals(6, day[0].split('|').size)
    }

    /** A copy of [db] as Backup.write puts it in the zip: its header relabelled when [older]. */
    private fun backupCopy(db: File, older: Boolean): File {
        val bytes = db.readBytes()
        val head = bytes.copyOfRange(0, 100)
        if (older) Db.relabel(head, Db.BACKUP_FROM, Db.BACKUP_AS)
        return temp().apply { writeBytes(head + bytes.copyOfRange(100, bytes.size)) }
    }

    @Test fun aBackupWithoutGasRefillsOpensInTheOlderBuilds() {
        assumeTrue("no sqlite3 tool here", sqlite != null)
        val db = oldWithData()
        run(db, upgrade)
        run(db, "PRAGMA user_version=6")
        // a trip and a petrol refill of this build, gas columns and all
        run(db, "INSERT INTO trips(start,end,km,fuel,gas_l,gas_km,gas_eq_l) VALUES (3000,4000,10,1.2,0.5,4,0.4)")
        run(db, "INSERT INTO refills(time,liters,price,full,computed,fuel,k) VALUES (3500,30,64,1,40,0,1.05)")
        val copy = backupCopy(db, older = true)
        // 1.0-beta19 sees its own version (no «can't downgrade»), a sound file and the rows by position as it reads them
        assertEquals("4", run(copy, "PRAGMA user_version"))
        assertEquals("ok", run(copy, "PRAGMA integrity_check"))
        assertEquals("3|3500|30.0|64.0|1|40.0", run(copy, "SELECT * FROM refills ORDER BY time DESC").lines().first().split('|').take(6).joinToString("|"))
        assertEquals("3000|4000|10.0|1.2", run(copy, "SELECT * FROM trips ORDER BY start DESC").lines().first().split('|').subList(1, 5).joinToString("|"))
        // what 1.0-beta19 writes (by name, no gas columns) goes in with the defaults
        run(copy, "INSERT INTO refills(time,liters,price,full,computed) VALUES (5000,20,65,0,10)")
        run(copy, "INSERT INTO buckets(time,fuel,km) VALUES (30000,0.01,0.1)")
        assertEquals("0|0.0", run(copy, "SELECT fuel,k FROM refills WHERE time=5000"))
        // back in this build: onUpgrade from 4 finds every column there and adds none (a second ADD would fail)
        val names = run(copy, "SELECT name FROM pragma_table_info('trips') UNION ALL SELECT name FROM pragma_table_info('refills') " +
            "UNION ALL SELECT name FROM pragma_table_info('buckets')").lines().toSet()
        (Db.V5_COLUMNS + Db.V6_COLUMNS).forEach { (_, c) -> assertTrue(c, c.substringBefore(' ') in names) }
        // the data are the same bytes past the header
        assertEquals(run(db, "SELECT COUNT(*) FROM refills"), run(backupCopy(db, older = false), "SELECT COUNT(*) FROM refills"))
        assertEquals("6", run(backupCopy(db, older = false), "PRAGMA user_version"))
    }

    @Test fun onlyASqliteHeaderOfTheVersionGivenIsRelabelled() {
        val head = ByteArray(100).also { "SQLite format 3\u0000".toByteArray(Charsets.US_ASCII).copyInto(it) }
        head[63] = 5
        assertTrue(Db.relabel(head, 5, 4))
        assertEquals(listOf<Byte>(0, 0, 0, 4), head.copyOfRange(60, 64).toList())
        // already 4, a later version, not SQLite, too short: left alone
        assertTrue(!Db.relabel(head, 5, 4))
        head[63] = 6
        assertTrue(!Db.relabel(head, 5, 4))
        assertEquals(6.toByte(), head[63])
        val other = head.copyOf().also { it[0] = 'X'.code.toByte(); it[63] = 5 }
        assertTrue(!Db.relabel(other, 5, 4))
        assertTrue(!Db.relabel(ByteArray(50), 5, 4))
        // the backup relabels from 6 only (columns added at the rows' ends, as in 5): a later schema needs its own look
        // before it is offered to older builds
        assertEquals(6, Db.BACKUP_FROM)
        assertEquals(4, Db.BACKUP_AS)
    }

    @Test fun theVersionAndTheUpgradeStepAgree() {
        val src = listOf(File("src/main/java/kg/forester/sg/data/Db.kt"), File("app/src/main/java/kg/forester/sg/data/Db.kt")).first { it.exists() }.readText()
        assertEquals(6, Db.VERSION)
        assertTrue(src.contains("if (oldVersion < 6) (V5_COLUMNS + V6_COLUMNS).forEach"))
        // a newer database (a backup of a later version restored) opens instead of crashing the app
        assertTrue(src.contains("override fun onDowngrade"))
        // the columns a new install makes are the upgrade's, nothing more
        val created = Db.CREATE.joinToString(" ")
        (Db.V5_COLUMNS + Db.V6_COLUMNS).forEach { (_, c) -> assertTrue(c, created.contains(c)) }
    }
}
