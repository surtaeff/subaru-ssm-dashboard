package kg.forester.sg.ssm

/**
 * What the engine burns, for the fuel count: the stoichiometric air-fuel ratio (by mass) and the density.
 * Petrol stays at 14.7 and 745 g/L, the numbers every refill-calibrated k was learned with.
 */
data class FuelSpec(val kind: Kind, val stoich: Double, val gPerL: Double) {
    enum class Kind { PETROL, DIESEL, ETHANOL }

    companion object {
        /**
         * Petrol, g/L: the middle of EN 228's 720–775 kg/m³ at 15 °C. RomRaider's P203 takes 761; the refills calibrate
         * the fuel count's k against the litres really bought, so this only sets the figures before the first refills
         * (2 % apart), and another constant would shift every calibrated figure by as much: 745 stays.
         */
        val PETROL = FuelSpec(Kind.PETROL, 14.7, 745.0)
        /** EN 590 diesel: 820–845 kg/m³, stoichiometric 14.5. */
        val DIESEL = FuelSpec(Kind.DIESEL, 14.5, 832.0)
        private const val ETHANOL_STOICH = 9.0
        private const val ETHANOL_G_PER_L = 789.0

        /**
         * A blend with [pct] % ethanol by volume (E10, E85, a flex sensor's reading): the stoichiometric ratio by the
         * ethanol's share of the mass, the density by its share of the volume. Under 1 % it is petrol as it was.
         */
        fun ethanol(pct: Double): FuelSpec {
            if (pct.isNaN() || pct < 1.0) return PETROL
            val v = pct.coerceAtMost(100.0) / 100.0
            val e = ETHANOL_G_PER_L * v
            val w = e / (e + PETROL.gPerL * (1 - v))
            return FuelSpec(Kind.ETHANOL, ETHANOL_STOICH * w + PETROL.stoich * (1 - w), e + PETROL.gPerL * (1 - v))
        }
    }
}

/** The fuel of the car now connected. */
object Fuel {
    /** The engine is a diesel (the EE20 by its ROM); set on connecting. */
    @Volatile var diesel = false

    /**
     * Diesel by the engine or by OBD-II's fuel type (PID 51 = 4, when it is read), else the ethanol share a flex sensor
     * (SensorBox or CAN role «eth») or OBD-II PID 52 gives, else petrol.
     */
    fun current(): FuelSpec {
        val rr = kg.forester.sg.data.Repo.rrValues.value
        if (diesel || rr["OBD_51"]?.toInt() == 4) return FuelSpec.DIESEL
        val eth = runCatching { kg.forester.sg.data.SensorBox.role("eth") }.getOrNull()?.toDouble() ?: rr["OBD_52"]
        return eth?.takeIf { it in 0.0..100.0 }?.let { FuelSpec.ethanol(it) } ?: FuelSpec.PETROL
    }

    /** The AFR λ 1 is shown as: 14.5 on a diesel; petrol's 14.7 otherwise (a flex car's gauges read in petrol AFR too). */
    val displayStoich: Float get() = if (diesel) 14.5f else 14.7f
}
