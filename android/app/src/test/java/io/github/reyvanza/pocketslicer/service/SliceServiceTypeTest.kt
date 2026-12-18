package io.github.reyvanza.pocketslicer.service

import android.content.pm.ServiceInfo
import org.junit.Assert.assertEquals
import org.junit.Test

class SliceServiceTypeTest {
    @Test
    fun android14AndLaterUseSpecialUseWhichHasNoDailyLimit() {
        assertEquals(ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE, SliceService.foregroundType(34))
        assertEquals(ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE, SliceService.foregroundType(35))
        assertEquals(ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE, SliceService.foregroundType(36))
    }

    @Test
    fun olderVersionsKeepDataSync() {
        assertEquals(ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC, SliceService.foregroundType(29))
        assertEquals(ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC, SliceService.foregroundType(33))
    }
}
