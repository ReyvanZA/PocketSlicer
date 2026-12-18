package io.github.reyvanza.pocketslicer.service

/**
 * Messages between the app process (EngineClient) and the engine process
 * (SliceService). Jobs start with an Intent, so the service can go into the
 * foreground at once; progress and results come back over a Messenger.
 */
object SliceProtocol {
    const val ACTION_SLICE = "io.github.reyvanza.pocketslicer.action.SLICE"
    const val ACTION_CANCEL = "io.github.reyvanza.pocketslicer.action.CANCEL"
    const val EXTRA_JOB = "job"

    // Client to service
    /** replyTo receives progress and results from now on. */
    const val MSG_REGISTER = 1
    const val MSG_UNREGISTER = 2
    /** data: KEY_JOB_ID. */
    const val MSG_CANCEL = 3
    /** Debug builds only: ends the engine process as a native crash would (tests). */
    const val MSG_DEBUG_CRASH = 4
    /** Replies MSG_PID with arg1 = the engine process id (on-phone memory test). */
    const val MSG_GET_PID = 5
    /**
     * Imports a profile. data: KEY_REQUEST (ProfileRequest JSON). Replies
     * MSG_PROFILE_RESULT to replyTo. Runs on the slice worker, after any slice.
     */
    const val MSG_IMPORT_PROFILE = 10

    // Service to client
    /** data: KEY_JOB_ID, KEY_PERCENT, KEY_STAGE. */
    const val MSG_PROGRESS = 101
    /** data: KEY_RESULT (JobJson). */
    const val MSG_RESULT = 102
    const val MSG_PID = 103
    /** data: KEY_RESULT (ProfileRequest id and ProfileOutcome JSON). */
    const val MSG_PROFILE_RESULT = 110

    const val KEY_JOB_ID = "jobId"
    const val KEY_PERCENT = "percent"
    const val KEY_STAGE = "stage"
    const val KEY_RESULT = "result"
    const val KEY_REQUEST = "request"
}
