package kg.forester.sg

import kg.forester.sg.ui.CAR3D_UNKNOWN
import kg.forester.sg.ui.CarModels3d
import kg.forester.sg.ui.car3dFromEcu
import kg.forester.sg.ui.car3dPaintId
import kg.forester.sg.ui.car3dStoredId
import kg.forester.sg.ui.car3dShown
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Which 3D car the home screen shows, and the stand-in for a car nobody can name. */
class Car3dChoiceTest {
    /** The bodies generated from photos (render/gen3d), shipped as packs-src/car_<id>. */
    private val generatedIds = listOf("GH", "BH", "BP")

    /** Shipped as packs-src/car_<id>, not in the APK: the generated bodies and the modelled SF. */
    private val packIds = generatedIds + "SF"

    private fun shown(stored: String = "SG", custom: Boolean = false, other: Boolean = false, demo: Boolean = false) =
        car3dShown(stored, custom, other, demo)

    // ---- what is on the screen ----

    @Test fun aKnownSubaruKeepsItsOwnModel() {
        assertEquals("SH", shown("SH"))
        assertEquals("SG", shown("SG"))
        assertEquals("22B", shown("22B"))
    }

    @Test fun anotherMakeGetsTheStandIn() {
        assertEquals(CAR3D_UNKNOWN, shown("SG", other = true))
        // the last Subaru's model is not this car's
        assertEquals(CAR3D_UNKNOWN, shown("SH", other = true))
    }

    @Test fun aModelPickedByHandStays() {
        assertEquals("SH", shown("SH", custom = true, other = true))
        assertEquals("SK", shown("SK", custom = true, other = false))
        assertEquals(CAR3D_UNKNOWN, shown(CAR3D_UNKNOWN, custom = true))
        assertEquals("GC", shown("GC", custom = true, other = true, demo = true))
    }

    @Test fun theStandInPickedByHandStaysInTheDemoToo() {
        assertEquals(CAR3D_UNKNOWN, shown(CAR3D_UNKNOWN, custom = true, demo = true))
    }

    @Test fun theDemoIsASubaru() {
        assertEquals("SG", shown("SG", demo = true))
        assertEquals("SH", shown("SH", demo = true))
        // the demo after a car nobody could name, and the demo with «другая» set by hand
        assertEquals("SG", shown(CAR3D_UNKNOWN, demo = true))
        assertEquals("SG", shown("SG", other = true, demo = true))
    }

    @Test fun anUndeterminedEcuLeftTheStandInStored() {
        assertEquals(CAR3D_UNKNOWN, shown(CAR3D_UNKNOWN))
    }

    // ---- what a connected ECU leaves stored ----

    @Test fun aRomWithoutACarGetsTheStandIn() {
        assertEquals(CAR3D_UNKNOWN, car3dFromEcu("SG", false, null))
        assertEquals(CAR3D_UNKNOWN, car3dFromEcu("SH", false, null))
    }

    @Test fun aKnownRomGetsItsModel() {
        assertEquals("SG", car3dFromEcu("SG", false, "JDM Forester XT 2003 AT"))
        assertEquals("SHNA", car3dFromEcu("SG", false, "USDM Forester 2.5i 2009 AT"))
        // a known car after a ROM nobody knew: back to its own
        assertEquals("BM", car3dFromEcu(CAR3D_UNKNOWN, false, "USDM Legacy GT 2005 MT"))
    }

    @Test fun theBhMadeFromPhotosIsTheDefaultForItsYears() {
        // no modelled BH exists, so the generated one is shown for the BH years: up to 2003 (USDM 2004 too)
        assertEquals("BH", car3dFromEcu("SG", false, "JDM Legacy Lancaster 2001 AT"))
        assertEquals("BH", car3dFromEcu("BM", false, "USDM Outback 2004 AT"))
        assertEquals("BH", car3dFromEcu("SG", false, "EDM Legacy 2.0 1999 MT"))
        assertEquals("BH", car3dFromEcu("SG", false, "JDM Legacy 2.0GT 2003 AT"))
        assertEquals("BM", car3dFromEcu("SG", false, "JDM Legacy 2.0GT 2004 AT"))
        assertEquals("BM", car3dFromEcu("BH", false, "USDM Legacy GT 2005 MT"))
        assertEquals("BM", car3dFromEcu("SG", false, "USDM Legacy GT 2010 MT"))
    }

    @Test fun theModelledSfIsTheDefaultForItsYears() {
        // a modelled body (goldenblack4's «Subaru Forester 1997», CC BY 4.0), not one made from photos
        assertEquals("SF", car3dFromEcu("SH", false, "USDM Forester 2.5L 2001 AT"))
        assertEquals("SF", car3dFromEcu("SG", false, "EDM Forester 2.0 S-turbo 1999 MT"))
        assertEquals("SF", car3dFromEcu("SG", false, "JDM Forester STB 1998 AT"))
        assertEquals("SF", car3dFromEcu("SGNA", false, "USDM Forester 2.5L 2002 AT"))
        assertEquals("SF", car3dFromEcu("SG", false, "EDM Forester 2.0 2002 MT"))
        // the JDM SG came out in February 2002; from 2003 on it is the SG everywhere
        assertEquals("SG", car3dFromEcu("SF", false, "JDM Forester XT 2002 AT"))
        assertEquals("SG", car3dFromEcu("SF", false, "JDM Forester XT 2003 AT"))
        assertEquals("SGNA", car3dFromEcu("SF", false, "USDM Forester 2.5X 2003 AT"))
        // no year in the name: not guessed to be the oldest one
        assertTrue(car3dFromEcu("SF", false, "JDM Forester XT AT") in setOf("SG", "SGNA"))
        // picked by hand it stays on any Forester
        assertEquals("SF", car3dFromEcu("SF", true, "JDM Forester XT 2005 AT"))
        assertEquals("Forester SF 1997–2002", CarModels3d.first { it.first == "SF" }.second)
    }

    @Test fun theOtherBodiesMadeFromPhotosAreOnlyPickedByHand() {
        // a car of their years keeps the nearest modelled body, as in beta19
        assertEquals("GV", car3dFromEcu("SG", false, "USDM Impreza WRX 2009 MT"))
        assertEquals("GG", car3dFromEcu("SG", false, "ADM Impreza WRX 2007 MT"))
        assertEquals("BM", car3dFromEcu("SG", false, "EDM Outback 3.0R 2008 AT"))
        val optIn = listOf("GH", "BP")
        for (car in listOf("USDM Impreza WRX 2009 MT", "EDM Impreza 2.0R 2008 AT", "JDM Legacy 2.0GT 2006 AT",
                "EDM Outback 3.0R 2008 AT", "USDM Outback 2.5i 2012 AT", "USDM Legacy 2.5i 2007 AT")) {
            assertFalse(car, car3dFromEcu("SG", false, car) in optIn)
        }
        for (id in optIn) {
            // picked by hand it stays; with «Автоматически» back the ECU's own choice returns
            assertEquals(id, car3dFromEcu(id, true, "USDM Legacy GT 2005 MT"))
            assertEquals(id, "BM", car3dFromEcu(id, false, "USDM Legacy GT 2005 MT"))
        }
        // all three are listed, and marked as made from photos in «Машина на экране»
        for (id in generatedIds) assertTrue(id, CarModels3d.first { it.first == id }.second.endsWith("(из фото, бета)"))
        assertEquals("only the generated ones are marked", generatedIds.size, CarModels3d.count { "из фото" in it.second })
    }

    @Test fun theBodiesMadeFromPhotosAndTheSfArePacks() {
        // GH/BH/BP and SF frames live in packs-src (content packs, tools/packs/build_packs.py), not in the APK's
        // assets; build_packs.py wants each one in CarModels3d and its full set of frames
        val bundled = listOf("src/main/assets", "app/src/main/assets").map(::File).first { it.isDirectory }.list()!!.toSet()
        val packs = listOf("../packs-src", "packs-src").map(::File).first { it.isDirectory }
        for (id in packIds) {
            val dir = "car_" + id.lowercase()
            assertTrue(id, CarModels3d.any { it.first == id })
            assertFalse(id, dir in bundled)
            val names = File(packs, dir).list()!!.toSet()
            for (kind in listOf("car", "white", "mask")) assertEquals(id + " " + kind, 72, names.count { it.startsWith(kind + "_") && it.endsWith(".webp") })
            assertTrue(id, "plates.json" in names && "meta.json" in names)
            assertTrue(id, File(packs, "$dir/meta.json").readText().contains("\"driveFrame\""))
        }
    }

    @Test fun anInstallOnAKnownCarIsNotChanged() {
        // same answer as the stored one: nothing moves on the first connection after the update
        assertEquals("GD", car3dFromEcu("GD", false, "USDM Impreza STi 2005 MT"))
    }

    @Test fun aNamedCarWithNoModelOfItsOwnKeepsWhatItHad() {
        // the ECU names it, so it is determined: no stand-in, as before
        assertEquals("SH", car3dFromEcu("SH", false, "USDM Tribeca 2006 AT"))
        assertEquals("SG", car3dFromEcu("SG", false, "USDM Baja Turbo 2005 MT"))
        // but the stand-in doesn't stay on a car that has a name
        assertEquals("SG", car3dFromEcu(CAR3D_UNKNOWN, false, "USDM Tribeca 2006 AT"))
    }

    @Test fun theEcuDoesNotTouchAModelPickedByHand() {
        assertEquals("GC", car3dFromEcu("GC", true, null))
        assertEquals("GC", car3dFromEcu("GC", true, "JDM Forester XT 2003 AT"))
        assertEquals(CAR3D_UNKNOWN, car3dFromEcu(CAR3D_UNKNOWN, true, "JDM Forester XT 2003 AT"))
    }

    // ---- the list and the asset ----

    @Test fun theStandInIsInTheList() {
        assertTrue(CarModels3d.any { it.first == CAR3D_UNKNOWN })
        assertEquals("the ids stay unique", CarModels3d.size, CarModels3d.map { it.first }.toSet().size)
    }

    /** Plain frames in the model's own livery, no paint passes; the old stand-in's folder is gone. */
    @Test fun theStandInsFolderHasFramesPlatesAndMeta() {
        val assets = listOf("src/main/assets", "app/src/main/assets").map(::File).first { it.isDirectory }
        val names = File(assets, "car_gt3r").list()!!.toSet()
        assertEquals(72, names.count { it.startsWith("car_") && it.endsWith(".webp") })
        assertEquals(setOf("plates.json", "meta.json"), names.filterNot { it.startsWith("car_") }.toSet())
        val meta = File(assets, "car_gt3r/meta.json").readText()
        assertTrue(meta, "\"driveFrame\": 43" in meta && "exhaust2X" in meta)
        assertFalse(meta, "NaN" in meta)
        assertFalse(File(assets, "car_ray").exists())
    }

    @Test fun theStandInIsNeverRepainted() {
        for (p in listOf("red", "black", "white", "chameleon", "custom:2563EB")) assertEquals("chameleon", car3dPaintId(CAR3D_UNKNOWN, p))
        assertEquals("red", car3dPaintId("SG", "red"))
        assertEquals("custom:2563EB", car3dPaintId("SK", "custom:2563EB"))
    }

    @Test fun theOldStandInStoredBecomesTheNewOne() {
        assertEquals(CAR3D_UNKNOWN, car3dStoredId("RAY"))
        assertEquals("SG", car3dStoredId("SG"))
        assertEquals(CAR3D_UNKNOWN, car3dStoredId(CAR3D_UNKNOWN))
    }
}
