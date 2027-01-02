package com.hwb.aianswerer.ui.pages

import com.hwb.aianswerer.api.diagnostics.AvailabilityReport
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeAvailabilityVersionTest {
    private val overlay = ReadinessItem(ReadinessItemId.OVERLAY, "Overlay", "Granted", ReadinessSeverity.OK)
    private val tested = HomeAvailabilityVersion(4, HomeReadinessSummary(listOf(overlay)), recordAudioPermissionGranted = true)
    private val completed = CheckedHomeAvailability(AvailabilityReport(emptyList()), tested)

    @Test fun `local model or extension change invalidates the previous report`() {
        assertFalse(completed.isStale(tested.copy()))
        assertTrue(completed.isStale(tested.copy(configRevision = 5)))
        assertTrue(completed.isStale(tested.copy(recordAudioPermissionGranted = false)))
    }

    @Test fun `permission change invalidates a report without spurious staleness on unchanged refresh`() {
        val unchanged = HomeReadinessSummary(listOf(overlay.copy()))
        assertFalse(completed.isStale(HomeAvailabilityVersion(4, unchanged, recordAudioPermissionGranted = true)))
        val permissionRevoked = HomeReadinessSummary(listOf(overlay.copy(severity = ReadinessSeverity.WARN)))
        assertTrue(completed.isStale(tested.copy(readiness = permissionRevoked)))
    }
}
