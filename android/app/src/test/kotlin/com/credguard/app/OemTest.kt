package com.credguard.app

import com.credguard.app.data.*
import org.junit.Assert.*
import org.junit.Test

class OemTest {
    @Test fun propertiesOverrideBrand() {
        fun detect(key: String) = OemCompatibilityManager.detect("Google", "", mapOf(key to "15"))
        assertEquals(Vendor.OPPO, detect("ro.oxygen.version").vendor)
        assertEquals(Vendor.VIVO, detect("ro.vivo.os.version").vendor)
        assertEquals(Vendor.HUAWEI, detect("ro.build.version.magic").vendor)
        assertEquals("One UI 15", detect("ro.build.version.oneui").rom)
        assertEquals("HyperOS 15", detect("ro.mi.os.version.name").rom)
        assertEquals(Vendor.XIAOMI, OemCompatibilityManager.detect("", "POCO", emptyMap()).vendor)
        assertEquals(Vendor.AOSP, OemCompatibilityManager.detect("Xiaomi", "", mapOf("ro.lineage.version" to "23")).vendor)
    }
}
