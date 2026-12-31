package id.surya.smartteleprompter.session

// Main thread only. A replacement screen may bind before or after validation.
internal class TakeStatus {
    var pending = false
        private set
    private var lastResult: String? = null
    private var listener: ((String) -> Unit)? = null

    fun begin(): Boolean {
        if (pending) return false
        pending = true
        lastResult = null
        return true
    }

    fun complete(message: String) {
        pending = false
        lastResult = message
        listener?.invoke(message)
    }

    // When false, keep Start disabled until complete notifies this screen.
    fun attach(ready: String, onReady: (String) -> Unit): Boolean {
        listener = onReady
        if (pending) return false
        onReady(lastResult ?: ready)
        return true
    }

    fun detach(onReady: (String) -> Unit) {
        if (listener === onReady) listener = null
    }
}
