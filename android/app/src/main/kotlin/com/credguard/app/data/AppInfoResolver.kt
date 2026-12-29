package com.credguard.app.data

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Build
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.graphics.drawable.toBitmap
import com.credguard.app.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

object AppInfoResolver {
    private const val AID_USER_OFFSET = 100_000
    private const val AID_ISOLATED_START = 90_000
    private const val AID_ISOLATED_END = 99_999

    private val KNOWN_PACKAGE_LABELS = mapOf(
        "com.resukisu.resukisu" to "ReSukiSU",
        "org.bakasu.bakasu" to "BakaSU",
        "me.weishu.kernelsu" to "KernelSU",
        "me.weishu.kernelsu.next" to "KernelSU Next",
        "com.rifsxd.ksunext" to "KernelSU Next",
        "com.sukisu.ultra" to "SukiSU Ultra",
        "com.sukisu.manager" to "SukiSU",
        "shirkneko.zako.sukisu" to "SukiSU",
        "irk.stary.sukisu" to "SukiSU",
        "com.sakisu.sakisu" to "SakiSU",
        "com.kowx712.ksu" to "KowSU",
        "com.anatdx.yukisu" to "YukiSU",
        "me.garfieldhan.holysu" to "HolySU",
        "com.topjohnwu.magisk" to "Magisk",
        "io.github.vvb2060.magisk" to "Magisk Alpha",
        "io.github.vvb2060.magisk.lite" to "Magisk Lite",
        "io.github.huskydg.magisk" to "Magisk Delta",
        "nya.kitsune.magisk" to "Kitsune Mask",
        "me.bmax.apatch" to "APatch",
        "org.frknkrc44.hma_oss" to "Hide My Applist",
        "moe.shizuku.privileged.api" to "Shizuku",
        "com.termux" to "Termux",
        "bin.mt.plus" to "MT Manager",
        "bin.mt.plus.canary" to "MT Manager Canary",
        "io.github.muntashirakon.AppManager" to "App Manager",
        "me.zhanghai.android.files" to "Material Files",
        "com.credguard.app" to "CredGuard",
        "com.credguard.probe" to "CredGuard Probe",
    )

    private val infoCache = ConcurrentHashMap<Int, ResolvedAppInfo>()
    private val iconCache = ConcurrentHashMap<Int, ImageBitmap>()

    fun clearLabelCache() {
        infoCache.clear()
    }

    fun getCachedInfo(uid: Int): ResolvedAppInfo? = infoCache[uid]

    fun getIcon(uid: Int): ImageBitmap? = iconCache[uid]

    suspend fun resolveAll(
        context: Context,
        uids: Collection<Int>,
        rootPackageHints: Map<Int, String> = emptyMap(),
    ): Map<Int, ResolvedAppInfo> {
        val unique = uids.distinct().filter { it >= 0 }
        if (unique.isEmpty()) return emptyMap()

        return withContext(Dispatchers.IO) {
            val pm = context.packageManager
            val result = HashMap<Int, ResolvedAppInfo>(unique.size)
            for (uid in unique) {
                val appId = uid % AID_USER_OFFSET
                val hintPkg = rootPackageHints[appId]?.takeIf { it.isNotBlank() && !it.startsWith("uid:") }
                val cached = infoCache[uid]
                if (cached != null && (cached.packageName != null || hintPkg == null)) {
                    result[uid] = cached
                    continue
                }
                val resolved = resolveSingle(context, pm, uid, hintPkg)
                infoCache[uid] = resolved
                result[uid] = resolved
            }
            result
        }
    }

    suspend fun listInstalledApps(
        context: Context,
        rootPackageHints: Map<Int, String> = emptyMap(),
    ): List<InstalledAppItem> = withContext(Dispatchers.IO) {
        val pm = context.packageManager
        val apps = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getInstalledApplications(PackageManager.ApplicationInfoFlags.of(0L))
            } else {
                @Suppress("DEPRECATION")
                pm.getInstalledApplications(0)
            }
        }.getOrDefault(emptyList())

        val packagesPerUid = apps.groupingBy { it.uid }.eachCount()
        val seenUids = HashSet<Int>()
        val items = ArrayList<InstalledAppItem>(apps.size + rootPackageHints.size)
        for (app in apps) {
            val uid = app.uid % AID_USER_OFFSET
            if (uid < 10_000 || !seenUids.add(uid)) continue
            val pkg = app.packageName
            val primaryLabel = runCatching { pm.getApplicationLabel(app).toString() }.getOrNull().orEmpty().ifBlank { pkg }
            val label = sharedUidLabel(context, primaryLabel, packagesPerUid.getValue(app.uid))
            val isSys = (app.flags and ApplicationInfo.FLAG_SYSTEM) != 0 ||
                (app.flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0
            if (!iconCache.containsKey(uid)) {
                runCatching {
                    pm.getApplicationIcon(app).toBitmap(width = 96, height = 96).asImageBitmap()
                }.getOrNull()?.let { iconCache[uid] = it }
            }
            infoCache.putIfAbsent(uid, ResolvedAppInfo(uid, label, pkg, isSys))
            items.add(InstalledAppItem(uid = uid, label = label, packageName = pkg, isSystem = isSys))
        }

        // Merge root-discovered apps hidden from PackageManager (e.g. via Hide My Applist).
        for ((rawAppId, pkg) in rootPackageHints) {
            val uid = rawAppId % AID_USER_OFFSET
            if (uid < 10_000 || pkg.isBlank() || pkg.startsWith("uid:") || !seenUids.add(uid)) continue
            val label = friendlyLabelForHiddenPackage(pm, pkg, uid)
            infoCache[uid] = ResolvedAppInfo(uid, label, pkg, isSystem = false)
            items.add(InstalledAppItem(uid = uid, label = label, packageName = pkg, isSystem = false))
        }

        items.sortWith(compareBy<InstalledAppItem> { it.isSystem }.thenBy { it.label.lowercase() })
        items
    }

    private fun resolveSingle(
        context: Context,
        pm: PackageManager,
        uid: Int,
        rootHintPkg: String? = null,
    ): ResolvedAppInfo {
        val appId = uid % AID_USER_OFFSET
        when (appId) {
            0 -> return ResolvedAppInfo(uid, "root", null, isSystem = true)
            1000 -> {
                resolvePackageVisual(pm, "android", uid)
                return ResolvedAppInfo(uid, context.getString(R.string.app_label_android_system), "android", isSystem = true)
            }
            2000 -> {
                resolvePackageVisual(pm, "com.android.shell", uid)
                return ResolvedAppInfo(uid, context.getString(R.string.app_label_adb_shell), "com.android.shell", isSystem = true)
            }
        }
        if (appId in AID_ISOLATED_START..AID_ISOLATED_END) {
            return ResolvedAppInfo(uid, context.getString(R.string.app_label_isolated, appId), null, isSystem = false)
        }

        val packages = pm.getPackagesForUid(uid)?.takeIf { it.isNotEmpty() }
            ?: if (uid != appId) pm.getPackagesForUid(appId) else null

        val primaryPkg = packages?.firstOrNull()
        if (primaryPkg != null) {
            val label = resolvePackageVisual(pm, primaryPkg, uid)
            val appInfo = getAppInfoCompat(pm, primaryPkg)
            val isSys = appInfo != null &&
                ((appInfo.flags and ApplicationInfo.FLAG_SYSTEM) != 0 ||
                    (appInfo.flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0)
            val displayLabel = sharedUidLabel(context, label, packages.size)
            return ResolvedAppInfo(uid, displayLabel, primaryPkg, isSystem = isSys)
        }

        if (!rootHintPkg.isNullOrBlank()) {
            val label = friendlyLabelForHiddenPackage(pm, rootHintPkg, uid)
            return ResolvedAppInfo(
                uid = uid,
                label = label,
                packageName = rootHintPkg,
                isSystem = appId < 10_000,
            )
        }

        return ResolvedAppInfo(
            uid = uid,
            label = if (appId < 10_000) {
                context.getString(R.string.app_label_sys_service, appId)
            } else {
                context.getString(R.string.app_label_unknown_app, appId)
            },
            packageName = null,
            isSystem = appId < 10_000,
        )
    }

    private fun sharedUidLabel(context: Context, label: String, packageCount: Int): String {
        if (packageCount <= 1) return label
        val others = packageCount - 1
        return context.resources.getQuantityString(R.plurals.app_label_multi_pkg, others, label, others)
    }

    private fun friendlyLabelForHiddenPackage(pm: PackageManager, pkg: String, uid: Int): String {
        val pmResolved = resolvePackageVisual(pm, pkg, uid)
        if (pmResolved != pkg) return pmResolved
        KNOWN_PACKAGE_LABELS[pkg]?.let { return it }
        val tail = pkg.substringAfterLast('.').takeIf { it.length >= 2 } ?: return pkg
        return tail.replaceFirstChar { if (it.isLowerCase()) it.titlecase() else it.toString() }
    }

    private fun resolvePackageVisual(pm: PackageManager, pkg: String, uid: Int): String {
        val appInfo = getAppInfoCompat(pm, pkg) ?: return pkg
        val label = runCatching { pm.getApplicationLabel(appInfo).toString() }.getOrNull().orEmpty()
        if (!iconCache.containsKey(uid)) {
            runCatching {
                pm.getApplicationIcon(appInfo).toBitmap(width = 96, height = 96).asImageBitmap()
            }.getOrNull()?.let { bmp ->
                iconCache[uid] = bmp
            }
        }
        return label.ifBlank { pkg }
    }

    private fun getAppInfoCompat(pm: PackageManager, pkg: String): ApplicationInfo? = runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.getApplicationInfo(pkg, PackageManager.ApplicationInfoFlags.of(0L))
        } else {
            @Suppress("DEPRECATION")
            pm.getApplicationInfo(pkg, 0)
        }
    }.getOrNull()
}
