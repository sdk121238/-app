package com.example.vitiligo.domain

import com.example.vitiligo.domain.model.clinicAreaChangePercent
import com.example.vitiligo.domain.model.isClinicAreaChangeAttention
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ClinicAreaChangeTest {
    @Test fun computesSignedChangeFromUnroundedAreas() {
        assertEquals(105.0, requireNotNull(clinicAreaChangePercent(200.0, 410.0)), 0.001)
        assertEquals(-30.0, requireNotNull(clinicAreaChangePercent(200.0, 140.0)), 0.001)
    }

    @Test fun ignoresMissingAndInvalidMeasurements() {
        assertNull(clinicAreaChangePercent(null, 180.0))
        assertNull(clinicAreaChangePercent(180.0, null))
        assertNull(clinicAreaChangePercent(0.0, 180.0))
        assertNull(clinicAreaChangePercent(180.0, 0.0))
        assertNull(clinicAreaChangePercent(Double.POSITIVE_INFINITY, 180.0))
    }

    @Test fun thresholdIncludesBothDirectionsAndBoundary() {
        assertTrue(isClinicAreaChangeAttention(30.0))
        assertTrue(isClinicAreaChangeAttention(-30.0))
        assertFalse(isClinicAreaChangeAttention(29.99))
        assertFalse(isClinicAreaChangeAttention(Double.POSITIVE_INFINITY))
    }
}
