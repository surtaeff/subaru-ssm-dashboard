package kg.forester.sg.ecuflash

import kg.forester.sg.rom.RomChecksum

/** What stands against a write. Every one is a refusal in words: none can be agreed to and passed over. */
object FlashRules {
    const val LEAST_VOLTS = 12.0
    const val LEAST_PHONE = 30

    /** What is wrong with [rom] by itself: known before the ECU is read. */
    fun alone(family: EcuFamily, rom: ByteArray): String? = when {
        rom.size != family.romSize -> "размер файла не тот: в блоке ${family.romSize / 1024} КБ, в файле ${rom.size / 1024} КБ"
        RomChecksum.state(rom) == RomChecksum.State.BAD -> "контрольная сумма файла не сходится. Откройте его в редакторе и сохраните: редактор её исправит"
        RomChecksum.state(rom) == RomChecksum.State.UNKNOWN -> "контрольную сумму этого файла приложение проверить не умеет"
        else -> null
    }

    /**
     * [rom] into an ECU that holds [copy]; [id] stands at [idAt] in the ROMs of this version. Null: nothing against it.
     */
    fun file(family: EcuFamily, copy: ByteArray, rom: ByteArray, id: String, idAt: Int): String? {
        require(copy.size == family.romSize)
        alone(family, rom)?.let { return it }
        fun named(b: ByteArray) = String(b, idAt, id.length, Charsets.ISO_8859_1)
        if (id.isEmpty() || idAt < 0 || idAt + id.length > rom.size || named(copy) != id) return "версия прошивки в блоке не та, что в описании"
        if (named(rom) != id) return "файл от другой версии прошивки: в блоке $id, в файле ${named(rom).filter { it in ' '..'~' }}"
        if ((0 until EcuFamily.BOOT).any { rom[it] != copy[it] }) return "файл отличается от блока в первых 32 КБ: там загрузчик, его приложение не трогает"
        val empty = family.blocks.firstOrNull { b -> (b.start until b.end).all { rom[it] == (-1).toByte() } && (b.start until b.end).any { copy[it] != (-1).toByte() } }
        if (empty != null) return "в файле пусто там, где в блоке программа ($empty)"
        // the ROM's last word: with it erased the ECU stays in its bootloader
        fun ends(b: ByteArray) = (b.size - 4 until b.size).any { b[it] != (-1).toByte() }
        if (ends(copy) && !ends(rom)) return "в файле стёрт конец прошивки: блок её не запустит"
        if (RomChecksum.state(rom) == RomChecksum.State.OFF && RomChecksum.state(copy) != RomChecksum.State.OFF) return "в файле отключена проверка контрольной суммы, а в блоке она включена"
        if (blocks(family, copy, rom).isEmpty()) return "в блоке уже точно такая прошивка, записывать нечего. Правки редактор сохраняет в новый файл, в его имени есть edit: записывайте его"
        return null
    }

    /** The blocks that differ, and the last one with them: only they are erased. */
    fun blocks(family: EcuFamily, copy: ByteArray, rom: ByteArray): List<FlashBlock> = family.withLast(family.blocks.filter { b -> (b.start until b.end).any { copy[it] != rom[it] } })

    /** The car and the phone just before. [phone]: percent, null where there is no battery (a head unit). [volts]: null where nothing measures it. */
    fun now(rpm: Int?, volts: Double?, phone: Int?, charging: Boolean): String? = when {
        rpm == null -> "блок не сказал обороты: непонятно, заглушен ли двигатель"
        rpm > 0 -> "двигатель работает ($rpm об/мин): заглушите его и включите только зажигание"
        else -> power(volts, phone, charging)
    }

    fun power(volts: Double?, phone: Int?, charging: Boolean): String? = when {
        volts != null && volts < LEAST_VOLTS -> "напряжение %.1f В, а нужно хотя бы 12: зарядите аккумулятор и снимите зарядное, при записи его быть не должно".format(java.util.Locale.US, volts)
        phone != null && phone < LEAST_PHONE && !charging -> "телефон заряжен на $phone %, а нужно хотя бы $LEAST_PHONE: поставьте его на зарядку"
        else -> null
    }
}
