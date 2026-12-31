package id.surya.smartteleprompter.recording

internal object TakeSpace {
    private const val RESERVE = 64L * 1024 * 1024
    private const val GROWTH = 32L * 1024 * 1024

    // Free space already excludes staged bytes. Budget for a second copy.
    fun canRecord(free: Long, staged: Long) =
        free >= RESERVE + GROWTH && staged in 0..(free - RESERVE - GROWTH)

    fun canExport(free: Long, staged: Long) =
        free >= RESERVE && staged in 1..(free - RESERVE)
}
