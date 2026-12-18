package kg.forester.sg

import kg.forester.sg.service.LogColumns
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 1.0-beta20 brought optional log columns from several sides at once: λ («Смесь: λ»), the gas system's (ГБО) and the
 * header in full words. With all of them off a file starts with beta19's header, byte for byte (tuning tools and the
 * drivers' own scripts read it), and each set, switched on, comes after the old columns.
 */
class LogHeaderBeta19Test {
    private val beta19 = "Time,rpm,speed_kmh,coolant_c,intake_c,battery_v,throttle_pct,pedal_pct,load_grev,avcs_deg,alt_duty_pct," +
        "maf_gs,inj_pw_ms,inj_duty_pct,af_corr_pct,af_learn_pct,afr,fuel_lh,timing_deg,knock_deg,iam,fbkc_deg,flkc_deg,atm_kpa," +
        "map_kpa,boost_kpa,target_boost_kpa,wgdc_pct,gps_speed_kmh,gps_alt_m,gps_lat,gps_lon,gear,atf_c,turbine_rpm,lockup_pct," +
        "converter_slip_pct,lockup_state,fwd_fuse,transfer_pct,front_wheel_kmh,rear_wheel_kmh,fuel_sensor_v,fuel_sensor_ohm," +
        "oil_c,oil_estimated,boost_error_kpa,lat_g,lon_g,ve_pct,kca_deg,boost_bar,epoch_ms"

    private fun offered(wideband: Boolean, lpg: Boolean, lambda: Boolean) =
        LogColumns.offered(widebandOn = wideband, lpgOn = lpg, lambda = lambda)

    @Test fun everyNewOptionOffGivesBeta19sHeader() {
        assertEquals(beta19, LogColumns.header(LogColumns.names(offered(false, false, false), full = false)))
    }

    @Test fun eachOptionComesAfterTheOldColumns() {
        val old = offered(false, false, false).map { it.key }
        val all = offered(true, true, true).map { it.key }
        assertEquals(old, all.take(old.size))
        assertEquals(
            listOf(LogColumns.LAMBDA, "wideband_afr", "wideband_lambda", "wideband_status", "wideband_age_ms", "wideband_demo", "fuel_mode", "gas_lh"),
            all.drop(old.size),
        )
        // any one of them alone: the old columns untouched in front
        for ((w, g, l) in listOf(Triple(true, false, false), Triple(false, true, false), Triple(false, false, true))) {
            assertEquals(old, offered(w, g, l).map { it.key }.take(old.size))
        }
    }

    @Test fun theNewColumnsHaveFullNamesInOneCell() {
        for (c in offered(true, true, true).filter { it.key in setOf(LogColumns.LAMBDA, "fuel_mode", "gas_lh") }) {
            val n = LogColumns.fullName(c)
            assertEquals(n, false, ',' in n || '"' in n)
            assertEquals(c.key, LogColumns.keyOf(n))
        }
        assertEquals("Расход газа (л/ч или м³/ч)", LogColumns.fullName(LogColumns.all.single { it.key == "gas_lh" }))
    }
}
