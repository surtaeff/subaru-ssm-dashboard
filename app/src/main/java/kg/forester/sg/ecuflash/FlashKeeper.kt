package kg.forester.sg.ecuflash

/**
 * When the foreground service may end. Android ends the whole app when a service is stopped between its start and its own
 * startForeground, and a job that fails at once (no cable) is over that early: then the service, once up, ends itself.
 */
class FlashKeeper {
    private var working = false
    private var up = false

    @Synchronized fun begin() { working = true }
    /** The work is over. True: the service is up and may be stopped from outside. */
    @Synchronized fun over(): Boolean { working = false; return up }
    /** The service has shown itself. True: there is nothing to stay for any more. */
    @Synchronized fun shown(): Boolean { up = true; return !working }
    @Synchronized fun gone() { up = false }
}
