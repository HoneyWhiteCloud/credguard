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

    private val infoCache = ConcurrentHashMap<Int, ResolvedAppInfo>()
    private val iconCache = ConcurrentHashMap<Int, ImageBitmap>()

    fun clearLabelCache() {
        infoCache.clear()
    }

    fun getCachedInfo(uid: Int): ResolvedAppInfo? = infoCache[uid]

    fun getIcon(uid: Int): ImageBitmap? = iconCache[uid]

    suspend fun resolveAll(context: Context, uids: Collection<Int>): Map<Int, ResolvedAppInfo> {
        val unique = uids.distinct().filter { it >= 0 }
        if (unique.isEmpty()) return emptyMap()

        return withContext(Dispatchers.IO) {
            val pm = context.packageManager
            val result = HashMap<Int, ResolvedAppInfo>(unique.size)
            for (uid in unique) {
                val cached = infoCache[uid]
                if (cached != null) {
                    result[uid] = cached
                    continue
                }
                val resolved = resolveSingle(context, pm, uid)
                infoCache[uid] = resolved
                result[uid] = resolved
            }
            result
        }
    }

    suspend fun listInstalledApps(context: Context): List<InstalledAppItem> = withContext(Dispatchers.IO) {
        val pm = context.packageManager
        val apps = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getInstalledApplications(PackageManager.ApplicationInfoFlags.of(0L))
            } else {
                @Suppress("DEPRECATION")
                pm.getInstalledApplications(0)
            }
        }.getOrDefault(emptyList())

        val seenUids = HashSet<Int>()
        val items = ArrayList<InstalledAppItem>(apps.size)
        for (app in apps) {
            val uid = app.uid % AID_USER_OFFSET
            if (uid < 10_000 || !seenUids.add(uid)) continue
            val pkg = app.packageName
            val label = runCatching { pm.getApplicationLabel(app).toString() }.getOrNull().orEmpty().ifBlank { pkg }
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
        items.sortWith(compareBy<InstalledAppItem> { it.isSystem }.thenBy { it.label.lowercase() })
        items
    }

    private fun resolveSingle(context: Context, pm: PackageManager, uid: Int): ResolvedAppInfo {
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
            val displayLabel = if (packages.size > 1) {
                context.getString(R.string.app_label_multi_pkg, label, packages.size)
            } else {
                label
            }
            return ResolvedAppInfo(uid, displayLabel, primaryPkg, isSystem = isSys)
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
