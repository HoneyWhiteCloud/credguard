package com.credguard.app.data

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.annotation.StringRes
import androidx.core.net.toUri
import com.credguard.app.R

enum class Vendor(@param:StringRes val guidance: Int) {
    XIAOMI(R.string.cg_xiaomi), OPPO(R.string.cg_oppo), VIVO(R.string.cg_vivo),
    SAMSUNG(R.string.cg_samsung), HUAWEI(R.string.cg_huawei), AOSP(R.string.cg_aosp)
}

data class OemProfile(val vendor: Vendor, val rom: String, val features: List<String>)

object OemCompatibilityManager {
    private val roms = linkedMapOf(
        "ro.mi.os.version.name" to (Vendor.XIAOMI to "HyperOS"),
        "ro.miui.ui.version.name" to (Vendor.XIAOMI to "MIUI"),
        "ro.oxygen.version" to (Vendor.OPPO to "OxygenOS"),
        "ro.build.version.oplusrom" to (Vendor.OPPO to "ColorOS"),
        "ro.vivo.os.build.display.id" to (Vendor.VIVO to "OriginOS / FuntouchOS"),
        "ro.vivo.os.version" to (Vendor.VIVO to "OriginOS / FuntouchOS"),
        "ro.build.version.oneui" to (Vendor.SAMSUNG to "One UI"),
        "ro.build.version.magic" to (Vendor.HUAWEI to "MagicOS"),
        "ro.build.version.emui" to (Vendor.HUAWEI to "EMUI / HarmonyOS"),
        "ro.lineage.version" to (Vendor.AOSP to "LineageOS"),
        "ro.evolution.version" to (Vendor.AOSP to "Evolution X"),
    )
    val keys = roms.keys

    fun detect(manufacturer: String, brand: String, props: Map<String, String>): OemProfile {
        val found = roms.entries.firstOrNull { !props[it.key].isNullOrBlank() }
        val names = setOf(manufacturer.lowercase(), brand.lowercase())
        val fallback = when {
            names.any { it in setOf("xiaomi", "redmi", "poco") } -> Vendor.XIAOMI to "Xiaomi"
            names.any { it in setOf("oppo", "oneplus", "realme") } -> Vendor.OPPO to "OPPO / OnePlus / realme"
            names.any { it in setOf("vivo", "iqoo") } -> Vendor.VIVO to "vivo"
            "samsung" in names -> Vendor.SAMSUNG to "One UI"
            names.any { it == "honor" || it == "huawei" } -> Vendor.HUAWEI to "Huawei / Honor"
            "google" in names -> Vendor.AOSP to "Pixel"
            else -> Vendor.AOSP to "Android / AOSP"
        }
        val (vendor, label) = found?.value ?: fallback
        val version = props[found?.key].orEmpty()
        val features = listOf("knox", "rkp", "uh").filter { props["feature_$it"] == "1" }.map { it.uppercase() }
        return OemProfile(vendor, "$label $version".trim(), features)
    }

    fun open(context: Context, vendor: Vendor, battery: Boolean) {
        val pkg = context.packageName
        val targets = when (vendor) {
            Vendor.XIAOMI -> if (battery) listOf("com.miui.powerkeeper/.ui.HiddenAppsConfigActivity")
                else listOf("com.miui.securitycenter/com.miui.permcenter.autostart.AutoStartManagementActivity")
            Vendor.OPPO -> listOf(
                "com.oplus.battery/.startupapp.view.StartupAppListActivity",
                "com.coloros.safecenter/.permission.startup.StartupAppListActivity",
                "com.oppo.safe/.permission.startup.StartupAppListActivity",
            )
            Vendor.VIVO -> listOf("com.vivo.permissionmanager/.activity.BgStartUpManagerActivity",
                "com.iqoo.secure/.ui.phoneoptimize.AddWhiteListActivity")
            Vendor.HUAWEI -> listOf("com.huawei.systemmanager/.startupmgr.ui.StartupNormalAppListActivity",
                "com.hihonor.systemmanager/.startupmgr.ui.StartupNormalAppListActivity")
            Vendor.SAMSUNG -> listOf("com.samsung.android.lool/com.samsung.android.sm.battery.ui.BatteryActivity")
            else -> emptyList()
        }
        for (target in targets) {
            val component = ComponentName.unflattenFromString(target) ?: continue
            val intent = Intent().setComponent(component).putExtra("package_name", pkg)
                .putExtra("package_label", context.getString(R.string.app_name))
            if (runCatching { context.startActivity(intent) }.isSuccess) return
        }
        val fallbacks = listOf(
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, "package:$pkg".toUri()),
            Intent(Settings.ACTION_SETTINGS),
        )
        for (intent in fallbacks) {
            if (runCatching { context.startActivity(intent) }.isSuccess) return
        }
    }
}
