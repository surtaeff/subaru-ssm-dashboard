package kg.forester.sg.data

/**
 * USB LTE modems by their vendor id, for «Мобильная сеть в верхней строке» on head units whose SIM sits in a USB modem
 * (Maxim's K2401: 2CB7:0A0B Fibocom MG661, first enumerated as 1782:4D30 before its mode switch). Listing the devices
 * needs no permission. A false hit costs only a hint's wording: the switch works either way.
 */
object UsbModems {
    private val vendors = mapOf(
        0x2CB7 to "Fibocom", 0x1508 to "Fibocom", 0x2C7C to "Quectel", 0x05C6 to "Qualcomm", 0x12D1 to "Huawei",
        0x19D2 to "ZTE", 0x1E0E to "SIMCom", 0x1199 to "Sierra", 0x1BC7 to "Telit", 0x1546 to "u-blox",
        0x1C9E to "Longsung", 0x1782 to "Unisoc", 0x2DEE to "MeiG", 0x1E2D to "Cinterion", 0x2949 to "Neoway",
    )

    /** The maker's name when [vid]:[pid] is a modem; u-blox makes the common USB GPS receivers too (ids below 0x1000). */
    fun name(vid: Int, pid: Int): String? {
        if (vid == 0x1546 && pid < 0x1000) return null
        return vendors[vid]
    }

    /** The first modem among the attached devices (vendor id to product id), by its maker's name. */
    fun find(devices: Collection<Pair<Int, Int>>): String? = devices.firstNotNullOfOrNull { (v, p) -> name(v, p) }
}
