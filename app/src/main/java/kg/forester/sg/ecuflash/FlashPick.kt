package kg.forester.sg.ecuflash

/** Which of the USB devices is the cable to the ECU: the wrong one must not be written to. */
object FlashPick {
    enum class Kind { OPENPORT2, OPENPORT13, KKL, ELM, OTHER }

    /** [current]: the ECU loop has it open; [answered]: an ECU answered on it in this run. */
    class Cable(val name: String, val kind: Kind, val current: Boolean = false, val answered: Boolean = false)

    /** The device's name, or in words why there is none. */
    fun choose(all: List<Cable>): Pair<String?, String?> {
        val usable = all.filter { it.kind == Kind.OPENPORT2 || it.kind == Kind.OPENPORT13 || it.kind == Kind.KKL }
        val pick = usable.filter { it.current && it.answered }.singleOrNull() ?: usable.filter { it.answered }.singleOrNull()
            ?: usable.filter { it.kind == Kind.OPENPORT2 }.singleOrNull() ?: usable.filter { it.kind == Kind.OPENPORT13 }.singleOrNull() ?: usable.singleOrNull()
        return when {
            pick != null -> pick.name to null
            usable.isNotEmpty() -> null to "на USB несколько похожих кабелей: оставьте только кабель блока двигателя"
            all.any { it.kind == Kind.ELM } -> null to "ELM327 для этого не годится: он не умеет нужных скоростей. Подойдёт OpenPort 2.0, а для блоков с K-Line ещё OpenPort 1.3 или обычный KKL"
            else -> null to "кабель не найден. Нужен OpenPort 2.0, а для блоков с K-Line подойдёт и OpenPort 1.3 или обычный KKL, подключённый по USB"
        }
    }
}
