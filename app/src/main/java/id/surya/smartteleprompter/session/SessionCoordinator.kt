package id.surya.smartteleprompter.session

enum class Result { Cancelled, Completed, Failed }

// Serialize commands and callbacks on the main thread.
class SessionCoordinator {
    companion object {
        // Activity recreation can overlap the previous recorder's final callback.
        val process = SessionCoordinator()
    }

    private enum class Phase { Idle, Starting, Recording, Cancelling, Stopping }
    private var phase = Phase.Idle
    private var current = 0L

    fun start(): Long? {
        if (phase != Phase.Idle) return null
        phase = Phase.Starting
        return ++current
    }

    fun canPrepare(id: Long) = id == current && phase == Phase.Starting

    fun started(id: Long): Boolean {
        if (!canPrepare(id)) return false
        phase = Phase.Recording
        return true
    }

    // True instructs the owner to close the recording handle exactly once.
    fun stop(id: Long): Boolean {
        if (id != current) return false
        phase = when (phase) {
            Phase.Starting -> Phase.Cancelling
            Phase.Recording -> Phase.Stopping
            else -> return false
        }
        return true
    }

    fun canCapture(id: Long) = id == current && phase == Phase.Stopping

    // Supply validated media results after finalization, including recorder errors.
    fun finish(id: Long, videoValid: Boolean, audioValid: Boolean): Result? {
        if (id != current || phase == Phase.Idle) return null
        val result = when {
            phase == Phase.Cancelling -> Result.Cancelled
            phase == Phase.Stopping && videoValid && audioValid -> Result.Completed
            else -> Result.Failed
        }
        phase = Phase.Idle
        return result
    }
}

