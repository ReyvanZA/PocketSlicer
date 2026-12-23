package io.github.reyvanza.pocketslicer.service

object SliceProtocol {
    const val ACTION_SLICE = "io.github.reyvanza.pocketslicer.action.SLICE"
    const val ACTION_CANCEL = "io.github.reyvanza.pocketslicer.action.CANCEL"
    const val EXTRA_JOB = "job"
    const val EXTRA_CLIENT = "client"

    const val MSG_REGISTER = 1
    const val MSG_UNREGISTER = 2
    const val MSG_CANCEL = 3
    const val MSG_DEBUG_CRASH = 4
    const val MSG_GET_PID = 5
    const val MSG_IMPORT_PROFILE = 10
    const val MSG_GET_PROFILE_VALUES = 6
    const val MSG_INSPECT_MODEL = 7
    const val MSG_GET_SETTING_DEFS = 8
    const val MSG_GET_RUNNING_JOB = 9
    const val MSG_CANCEL_INSPECT = 11

    const val MSG_PROGRESS = 101
    const val MSG_RESULT = 102
    const val MSG_PID = 103
    const val MSG_PROFILE_RESULT = 110
    const val MSG_PROFILE_VALUES = 104
    const val MSG_MODEL_INFO = 105
    const val MSG_SETTING_DEFS = 106
    const val MSG_RUNNING_JOB = 107
    const val MSG_INSPECT_PROGRESS = 108

    const val KEY_JOB_ID = "jobId"
    const val KEY_PERCENT = "percent"
    const val KEY_STAGE = "stage"
    const val KEY_RESULT = "result"
    const val KEY_REQUEST = "request"
    const val KEY_REQUEST_ID = "requestId"
    const val KEY_REQUEST_IDS = "requestIds"
    const val KEY_KEYS = "keys"
    const val KEY_PROFILE_PATH = "profilePath"
    const val KEY_VALUES = "values"
    const val KEY_ERROR = "error"
}
