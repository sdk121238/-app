package com.example.vitiligo.sync

import com.example.vitiligo.data.remote.BackendException
import com.example.vitiligo.data.sync.UploadFailure
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UploadFailureTest {
    @Test fun networkAndRateLimitsRetryAutomatically() {
        assertTrue(UploadFailure.from(BackendException(0, "NETWORK_UNAVAILABLE")).automaticRetry)
        assertTrue(UploadFailure.from(BackendException(429, "RATE_LIMITED")).automaticRetry)
    }

    @Test fun authenticationAndMissingImagesNeedAttention() {
        assertFalse(UploadFailure.from(BackendException(401, "SESSION_EXPIRED")).automaticRetry)
        val legacy = UploadFailure.fromStored("本机原图缺失，无法上传")
        assertEquals(UploadFailure.MISSING_IMAGE, legacy)
        assertFalse(legacy.automaticRetry)
    }
}
