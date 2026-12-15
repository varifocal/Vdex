package moe.n4tsu.dextop.plasma

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Resources
import android.graphics.drawable.Drawable
import org.xmlpull.v1.XmlPullParser

/** Metadata for an installed Android icon pack app. */
internal data class IconPackInfo(
    val packageName: String,
    val label: String,
)

/** Parsed mappings from an icon pack's appfilter.xml. */
internal data class AppFilterMap(
    val componentToDrawable: Map<String, String>,
    val packageToDrawable: Map<String, String>,
) {
    fun lookup(packageName: String, activityName: String? = null): String? {
        if (!activityName.isNullOrBlank()) {
            val normalized = if (activityName.startsWith(".")) "$packageName$activityName" else activityName
            componentToDrawable["$packageName/$normalized"]?.let { return it }
            componentToDrawable["$packageName/$activityName"]?.let { return it }
        }
        return packageToDrawable[packageName]
    }
}

/** Pure-Kotlin parser for standard Android icon pack appfilter.xml files. */
internal object AppFilterParser {
    private val itemTagRegex = Regex("""<item\b[^>]*>""", RegexOption.IGNORE_CASE)
    private val attrRegex = Regex("""\b(component|drawable)\s*=\s*"([^"]+)"""", RegexOption.IGNORE_CASE)

    fun parseXmlText(xml: String): AppFilterMap {
        val byComponent = HashMap<String, String>()
        val byPackage = HashMap<String, String>()
        for (match in itemTagRegex.findAll(xml)) {
            var component: String? = null
            var drawable: String? = null
            for (attr in attrRegex.findAll(match.value)) {
                when (attr.groupValues[1].lowercase()) {
                    "component" -> component = attr.groupValues[2]
                    "drawable" -> drawable = attr.groupValues[2]
                }
            }
            recordEntry(component, drawable, byComponent, byPackage)
        }
        return AppFilterMap(byComponent, byPackage)
    }

    internal fun recordEntry(
        rawComponent: String?,
        rawDrawable: String?,
        byComponent: MutableMap<String, String>,
        byPackage: MutableMap<String, String>,
    ) {
        val comp = rawComponent?.trim() ?: return
        val drawable = rawDrawable?.trim() ?: return
        if (drawable.isEmpty()) return
        if (!comp.startsWith("ComponentInfo{") || !comp.endsWith("}")) return
        val inner = comp.substring("ComponentInfo{".length, comp.length - 1).trim()
        val slash = inner.indexOf('/')
        if (slash <= 0 || slash >= inner.length - 1) return
        val pkg = inner.substring(0, slash)
        val cls = inner.substring(slash + 1)
        val normalizedCls = if (cls.startsWith(".")) "$pkg$cls" else cls
        byComponent["$pkg/$normalizedCls"] = drawable
        byPackage.putIfAbsent(pkg, drawable)
    }
}

/**
 * Discovers installed Android icon pack apps and resolves themed drawables from
 * their appfilter.xml and drawable resources.
 */
internal class IconPackManager(private val context: Context) {
    @Volatile private var currentPack: String = ""
    @Volatile private var packResources: Resources? = null
    @Volatile private var filterMap: AppFilterMap = AppFilterMap(emptyMap(), emptyMap())
    private val cache = HashMap<String, Drawable?>()

    val activePackage: String get() = currentPack

    /** Loads [packageName] (or clears to system icons when blank). */
    @Synchronized
    fun loadPack(packageName: String) {
        val target = packageName.trim()
        if (target == currentPack && (target.isEmpty() || packResources != null)) return
        currentPack = target
        cache.clear()
        if (target.isEmpty()) {
            packResources = null
            filterMap = AppFilterMap(emptyMap(), emptyMap())
            return
        }
        val res = runCatching { context.packageManager.getResourcesForApplication(target) }.getOrNull()
        if (res == null) {
            packResources = null
            filterMap = AppFilterMap(emptyMap(), emptyMap())
            return
        }
        packResources = res
        filterMap = loadAppFilter(res, target)
    }

    /** Resolves a themed icon drawable for [packageName]/[activityName], or null if unmapped. */
    fun resolveIcon(packageName: String, activityName: String? = null): Drawable? {
        val pack = currentPack
        val res = packResources ?: return null
        if (pack.isEmpty()) return null
        val key = if (activityName.isNullOrBlank()) packageName else "$packageName/$activityName"
        synchronized(cache) {
            if (cache.containsKey(key)) return cache[key]
        }
        val drawableName = filterMap.lookup(packageName, activityName)
        val resolved = if (drawableName != null) {
            val resId = res.getIdentifier(drawableName, "drawable", pack)
            if (resId != 0) runCatching { res.getDrawable(resId, null) }.getOrNull() else null
        } else {
            null
        }
        synchronized(cache) { cache[key] = resolved }
        return resolved
    }

    private fun loadAppFilter(res: Resources, pack: String): AppFilterMap {
        val xmlId = res.getIdentifier("appfilter", "xml", pack)
        if (xmlId != 0) {
            runCatching {
                val parser = res.getXml(xmlId)
                val byComponent = HashMap<String, String>()
                val byPackage = HashMap<String, String>()
                var event = parser.eventType
                while (event != XmlPullParser.END_DOCUMENT) {
                    if (event == XmlPullParser.START_TAG && parser.name.equals("item", ignoreCase = true)) {
                        val comp = parser.getAttributeValue(null, "component")
                        val drawable = parser.getAttributeValue(null, "drawable")
                        AppFilterParser.recordEntry(comp, drawable, byComponent, byPackage)
                    }
                    event = parser.next()
                }
                parser.close()
                if (byComponent.isNotEmpty() || byPackage.isNotEmpty()) {
                    return AppFilterMap(byComponent, byPackage)
                }
            }
        }
        return runCatching {
            res.assets.open("appfilter.xml").bufferedReader().use { AppFilterParser.parseXmlText(it.readText()) }
        }.getOrElse { AppFilterMap(emptyMap(), emptyMap()) }
    }

    companion object {
        private val ICON_PACK_ACTIONS = listOf(
            "org.adw.launcher.THEMES",
            "com.novalauncher.THEME",
            "com.anddoes.launcher.THEME",
            "com.teslacoilsw.launcher.THEME",
            "com.fede.launcher.THEME_ICONPACK",
            "com.gau.go.launcherex.theme",
        )

        /** Lists all installed Android icon pack apps sorted by display name. */
        fun installedPacks(context: Context): List<IconPackInfo> {
            val pm = context.packageManager
            val seen = LinkedHashMap<String, IconPackInfo>()
            for (action in ICON_PACK_ACTIONS) {
                val matches = runCatching {
                    pm.queryIntentActivities(Intent(action), PackageManager.MATCH_ALL)
                }.getOrDefault(emptyList())
                for (ri in matches) {
                    val pkg = ri.activityInfo?.packageName ?: continue
                    if (pkg == context.packageName || seen.containsKey(pkg)) continue
                    val label = runCatching {
                        pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
                    }.getOrElse { pkg }
                    seen[pkg] = IconPackInfo(pkg, label)
                }
            }
            return seen.values.sortedBy { it.label.lowercase() }
        }
    }
}
