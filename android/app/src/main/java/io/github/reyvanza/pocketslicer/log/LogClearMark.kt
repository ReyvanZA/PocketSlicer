package io.github.reyvanza.pocketslicer.log

object LogClearMark {
    @Volatile
    var clearedAt: Long? = null
        private set

    fun clear(nowMillis: Long = System.currentTimeMillis()) {
        clearedAt = nowMillis
    }

    fun reset() {
        clearedAt = null
    }
}
