package kg.forester.sg.service

/**
 * What the screen says when the ECU did not answer the connection's init, by what the line showed. Up to 1.0-beta19
 * every such car got «ЭБУ не отвечает (…). Зажигание включено?»: 3LGVHJL9 (an FTDI cable that heard nothing of its own
 * request, then a CH340 that did), JZZMNWPT (0 bytes back, ever) and SNRKMNGA (the echo, no answer) needed different
 * things done.
 */
object NoAnswerText {
    /**
     * [echo]: a K-line cable heard its own request back (true) or nothing at all (false); null for an adapter that
     * frames the bytes itself (ELM327, OpenPort 2.0, CAN), where there is no echo to go by. [obdFailed]: standard OBD-II
     * was tried too and got nothing. [obdBare]: it did answer that, with no value to show (a Hitachi unit on a bench listed
     * PID 01 alone, and was told to be silent). [noSsm]: an ELM327 clone that can't speak SSM on the K-line
     * (Elm327.ignoresBypass): another adapter is what helps, not a journal, which such a car was asked for.
     */
    fun of(adapter: String, echo: Boolean?, obdFailed: Boolean, obdBare: Boolean = false, noSsm: Boolean = false): String = if (noSsm && obdBare)
        "Блок отвечает, но показаний по стандартному OBD-II не даёт: нужен протокол Subaru (SSM), а этот адаптер не умеет его по K-линии ($adapter). " +
            "Подойдёт кабель KKL или OpenPort 2.0"
    else if (noSsm) of(adapter, echo, obdFailed) + " Этот адаптер не умеет протокол Subaru (SSM) по K-линии: для машин примерно до 2008 года нужен кабель KKL или OpenPort 2.0"
    else if (obdBare && echo != false)
        "Блок отвечает по стандартному OBD-II, но показаний по нему не даёт, а по SSM (Subaru) молчит ($adapter). Отправьте журнал: Настройки → Система"
    else when (echo) {
        // the K-line's 12 V come from the car (pin 16): a cable that doesn't hear itself is not on a live line
        false -> "Кабель не слышит сам себя ($adapter): проверьте, что он до конца вставлен в разъём OBD и получает питание " +
            // the cable for the old units has separate lines (pins 12 and 13): no echo is how it should be
            "(контакт 16), попробуйте другой USB-порт или кабель. Для машин до 1999 года с кабелем на контакты 12 и 13 это нормально, " +
            "подождите минуту: приложение спросит и по старому протоколу"
        true -> if (obdFailed) "K-линия в порядке, но ЭБУ не отвечает ни по SSM (Subaru), ни по стандартному OBD-II ($adapter). Зажигание включено?"
            // the CAN on a stock Subaru is the ECU's own SSM over CAN: an OpenPort 2.0 or an ELM327 does it; «CAN-адаптер»
            // (CANable, RealDash) only listens to a Link ECU's dash stream and gets nothing from a stock ECU
            else "K-линия в порядке, но ЭБУ молчит ($adapter). Зажигание включено? У Subaru примерно с 2008 года (Forester SH и новее) ЭБУ " +
                "отвечает только по CAN: выберите OpenPort 2.0 или ELM327 (шина «Авто» или CAN)"
        null -> if (obdFailed) "ЭБУ не отвечает ни по SSM (Subaru), ни по стандартному OBD-II ($adapter). Зажигание включено?"
            else "ЭБУ не отвечает ($adapter). Зажигание включено?"
    }
}
