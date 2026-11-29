package org.loka.lite.device

import android.content.pm.ApplicationInfo
import java.util.Locale

/**
 * Dynamically categorises launchable applications on the user's device into [AppCategory]
 * domains using OS metadata (`ApplicationInfo.category`), declared intent signals, and
 * token-safe package/name heuristics.
 */
object AppCategorizer {

    private data class DomainRule(
        val category: AppCategory,
        val packageTokens: Set<String>,
        val nameTokens: Set<String>,
        val containsStems: Set<String> = emptySet()
    )

    private val domainRules: List<DomainRule> = listOf(
        DomainRule(
            category = AppCategory.FINANCE,
            packageTokens = setOf(
                "bank", "netbanking", "upi", "gpay", "phonepe", "paytm", "paypal", "bhim",
                "wallet", "cred", "zerodha", "groww", "kite", "angelone", "sbi", "hdfc",
                "icici", "axis", "kotak", "razorpay", "slice", "jupiter", "finance", "invest",
                "paisa", "money"
            ),
            nameTokens = setOf(
                "bank", "banking", "upi", "gpay", "phonepe", "paytm", "paypal", "bhim",
                "wallet", "cred", "zerodha", "groww", "finance", "invest", "stocks", "mutual"
            ),
            containsStems = setOf(
                "bank", "upi", "gpay", "phonepe", "paytm", "paypal", "wallet", "finance",
                "invest", "zerodha", "groww", "paisa"
            )
        ),
        DomainRule(
            category = AppCategory.SECURITY,
            packageTokens = setOf(
                "malwarebytes", "antimalware", "antivirus", "avast", "avg", "bitdefender",
                "kaspersky", "norton", "mcafee", "authenticator", "lastpass", "bitwarden",
                "1password", "dashlane", "nordpass", "protonpass", "keeper", "enpass", "vpn",
                "wireguard", "openvpn"
            ),
            nameTokens = setOf(
                "malwarebytes", "antivirus", "security", "authenticator", "lastpass",
                "bitwarden", "1password", "dashlane", "nordpass", "protonpass", "keeper", "vpn"
            ),
            containsStems = setOf(
                "malwarebytes", "antimalware", "antivirus", "authenticator", "lastpass",
                "bitwarden", "1password", "dashlane", "nordpass", "protonpass"
            )
        ),
        DomainRule(
            category = AppCategory.HEALTH,
            packageTokens = setOf(
                "health", "shealth", "samsunghealth", "fit", "fitness", "strava", "myfitnesspal",
                "pedometer", "workout", "yoga", "calm", "headspace", "practo", "1mg", "pharmeasy",
                "apollo", "netmeds", "cult", "meditation", "wellbeing"
            ),
            nameTokens = setOf(
                "health", "fit", "fitness", "strava", "workout", "gym", "yoga", "calm",
                "headspace", "practo", "1mg", "pharmeasy", "apollo", "meditation", "doctor",
                "pharmacy"
            ),
            containsStems = setOf(
                "health", "fitness", "workout", "pedometer", "meditation", "pharmeasy",
                "practo", "myfitnesspal"
            )
        ),
        DomainRule(
            category = AppCategory.GAMES,
            packageTokens = setOf(
                "game", "games", "pubg", "bgmi", "freefire", "codm", "minecraft", "roblox",
                "chess", "ludo", "sudoku", "solitaire", "supercell", "gameloft", "zynga",
                "miniclip", "rovio", "genshin"
            ),
            nameTokens = setOf(
                "game", "games", "pubg", "bgmi", "minecraft", "roblox", "chess", "ludo",
                "sudoku", "solitaire", "candy", "clash", "brawl", "genshin"
            )
        ),
        DomainRule(
            category = AppCategory.COMMUNICATION,
            packageTokens = setOf(
                "whatsapp", "telegram", "signal", "messenger", "messaging", "mms", "dialer",
                "contacts", "gmail", "outlook", "zoom", "meet", "teams", "slack", "discord",
                "skype", "viber", "truecaller"
            ),
            nameTokens = setOf(
                "whatsapp", "telegram", "signal", "messenger", "messages", "phone", "contacts",
                "gmail", "outlook", "mail", "zoom", "meet", "teams", "slack", "discord",
                "truecaller"
            )
        ),
        DomainRule(
            category = AppCategory.SOCIAL,
            packageTokens = setOf(
                "instagram", "facebook", "katana", "twitter", "snapchat", "linkedin", "reddit",
                "pinterest", "threads", "tumblr", "quora", "sharechat"
            ),
            nameTokens = setOf(
                "instagram", "facebook", "twitter", "x", "snapchat", "linkedin", "reddit",
                "pinterest", "threads", "quora", "sharechat"
            )
        ),
        DomainRule(
            category = AppCategory.MEDIA,
            packageTokens = setOf(
                "youtube", "spotify", "netflix", "primevideo", "hotstar", "jiocinema", "sonyliv",
                "zee5", "mxplayer", "vlc", "gaana", "wynk", "saavn", "audible", "podcast",
                "gallery", "photos", "camera", "twitch", "soundcloud", "music"
            ),
            nameTokens = setOf(
                "youtube", "spotify", "netflix", "prime", "hotstar", "jiocinema", "sonyliv",
                "zee5", "vlc", "music", "gaana", "saavn", "audible", "gallery", "photos",
                "camera", "twitch"
            )
        ),
        DomainRule(
            category = AppCategory.SHOPPING,
            packageTokens = setOf(
                "amazon", "mshop", "flipkart", "myntra", "ajio", "nykaa", "meesho", "zepto",
                "blinkit", "instamart", "bigbasket", "swiggy", "zomato", "ebay", "etsy",
                "shopify", "tatacliq", "croma"
            ),
            nameTokens = setOf(
                "amazon", "flipkart", "myntra", "ajio", "nykaa", "meesho", "zepto", "blinkit",
                "bigbasket", "swiggy", "zomato", "ebay", "shop", "shopping"
            )
        ),
        DomainRule(
            category = AppCategory.TRAVEL_MAPS,
            packageTokens = setOf(
                "maps", "uber", "olacabs", "rapido", "lyft", "irctc", "makemytrip", "goibibo",
                "redbus", "booking", "airbnb", "agoda", "waze", "moovit", "ixigo"
            ),
            nameTokens = setOf(
                "maps", "uber", "ola", "rapido", "lyft", "irctc", "makemytrip", "goibibo",
                "redbus", "booking", "airbnb", "waze", "metro", "transit", "flight"
            )
        ),
        DomainRule(
            category = AppCategory.PRODUCTIVITY,
            packageTokens = setOf(
                "docs", "sheets", "slides", "drive", "dropbox", "onedrive", "notion", "obsidian",
                "evernote", "keep", "notes", "todo", "tasks", "calendar", "clock", "alarm",
                "calculator", "office", "acrobat", "files"
            ),
            nameTokens = setOf(
                "docs", "sheets", "slides", "drive", "dropbox", "onedrive", "notion", "obsidian",
                "evernote", "keep", "notes", "todo", "tasks", "calendar", "clock", "calculator",
                "files"
            )
        ),
        DomainRule(
            category = AppCategory.UTILITIES,
            packageTokens = setOf(
                "settings", "browser", "chrome", "brave", "firefox", "opera", "edge",
                "duckduckgo", "vending", "weather", "recorder", "compass", "translate",
                "scanner"
            ),
            nameTokens = setOf(
                "settings", "browser", "chrome", "brave", "firefox", "opera", "edge",
                "duckduckgo", "play store", "weather", "recorder", "translate", "scanner"
            )
        )
    )

    fun categorize(
        packageName: String,
        appName: String,
        osCategory: Int = ApplicationInfo.CATEGORY_UNDEFINED,
        isLegacyGame: Boolean = false,
        supportsGeoUrls: Boolean = false,
        supportsWebUrls: Boolean = false
    ): AppCategory {
        if (isLegacyGame || osCategory == ApplicationInfo.CATEGORY_GAME) {
            return AppCategory.GAMES
        }

        val pkgTokens = tokenize(packageName)
        val nameTokens = tokenize(appName)
        val normalizedPkg = packageName.lowercase(Locale.ROOT)
        val normalizedName = appName.lowercase(Locale.ROOT).trim()

        // Evaluate specific high-priority domains (Finance, Security, Health, Games, Communication)
        // before broad OS categories so e.g. a health or banking app isn't lumped into PRODUCTIVITY.
        for (rule in domainRules) {
            if (pkgTokens.any(rule.packageTokens::contains) ||
                nameTokens.any(rule.nameTokens::contains) ||
                rule.nameTokens.any { token -> token.contains(' ') && normalizedName.contains(token) } ||
                rule.containsStems.any { stem -> normalizedPkg.contains(stem) || normalizedName.contains(stem) }
            ) {
                return rule.category
            }
        }

        mapOsCategory(osCategory)?.let { return it }

        if (supportsGeoUrls) return AppCategory.TRAVEL_MAPS
        if (supportsWebUrls) return AppCategory.UTILITIES

        return AppCategory.OTHER
    }

    fun categorize(entry: InstalledAppEntry): AppCategory = categorize(
        packageName = entry.packageName,
        appName = entry.appName,
        supportsGeoUrls = entry.supportsGeoUrls,
        supportsWebUrls = entry.supportsWebUrls
    )

    private fun mapOsCategory(osCategory: Int): AppCategory? = when (osCategory) {
        ApplicationInfo.CATEGORY_GAME -> AppCategory.GAMES
        ApplicationInfo.CATEGORY_AUDIO,
        ApplicationInfo.CATEGORY_VIDEO,
        ApplicationInfo.CATEGORY_IMAGE -> AppCategory.MEDIA
        ApplicationInfo.CATEGORY_SOCIAL -> AppCategory.SOCIAL
        ApplicationInfo.CATEGORY_NEWS -> AppCategory.MEDIA
        ApplicationInfo.CATEGORY_MAPS -> AppCategory.TRAVEL_MAPS
        ApplicationInfo.CATEGORY_PRODUCTIVITY -> AppCategory.PRODUCTIVITY
        ApplicationInfo.CATEGORY_ACCESSIBILITY -> AppCategory.UTILITIES
        else -> null
    }

    private fun tokenize(raw: String): Set<String> = raw
        .replace(Regex("([\\p{Ll}\\p{N}])([\\p{Lu}])"), "$1 $2")
        .lowercase(Locale.ROOT)
        .split(Regex("[^\\p{L}\\p{N}]+"))
        .filter(String::isNotBlank)
        .toSet()
}
