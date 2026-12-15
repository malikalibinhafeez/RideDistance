package com.ridedistance.app.utils

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PermissionHelperTest {
    @Test
    fun matchesLegacyAndCurrentInDrivePackages() {
        assertTrue(PermissionHelper.isInDrivePackage("sinet.startup.inDriver"))
        assertTrue(PermissionHelper.isInDrivePackage("sinet.startup.inDriver.driver"))
        assertTrue(PermissionHelper.isInDrivePackage("com.indrive.app"))
    }

    @Test
    fun rejectsUnrelatedAndBlankPackages() {
        assertFalse(PermissionHelper.isInDrivePackage("com.ridedistance.app"))
        assertFalse(PermissionHelper.isInDrivePackage("com.ubercab"))
        assertFalse(PermissionHelper.isInDrivePackage(""))
        assertFalse(PermissionHelper.isInDrivePackage(null))
    }
}
