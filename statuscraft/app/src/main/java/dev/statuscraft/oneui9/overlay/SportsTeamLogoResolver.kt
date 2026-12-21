package dev.statuscraft.oneui9.overlay

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.LruCache
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Resolves team abbreviations, official brand colors, inferred leagues, and asynchronously
 * fetches/caches team crest bitmaps from ESPN's public CDN when a sports notification
 * (such as Google App league-follow `intupdate.f` alerts) omits team logo bitmaps.
 */
object SportsTeamLogoResolver {

    private data class TeamEntry(
        val league: String,
        val displayAbbrev: String,
        val espnSport: String,
        val espnLeague: String,
        val espnCode: String,
        val fallbackEspnCode: String? = null,
        val brandColor: Int,
        val aliases: List<String>
    ) {
        val cacheKey: String = "${league.lowercase(Locale.US)}:${displayAbbrev.lowercase(Locale.US)}"
    }

    private data class DynamicLeagueSpec(
        val canonicalLeague: String,
        val espnSport: String,
        val espnLeague: String
    )

    private const val LOGO_MAX_PX = 96
    private const val DISK_CACHE_DIR = "sports_logos"
    private const val DISK_PNG_TTL_MS = 30L * 24L * 60L * 60L * 1000L
    private const val DISK_DIR_JSON_TTL_MS = 14L * 24L * 60L * 60L * 1000L
    private const val MAX_DISK_PNG_FILES = 140
    private const val MAX_IMAGE_BYTES = 512 * 1024
    private const val MAX_DIRECTORY_JSON_BYTES = 768 * 1024
    private const val CONNECT_TIMEOUT_MS = 4000
    private const val READ_TIMEOUT_MS = 5000
    private const val NEGATIVE_BACKOFF_MS = 30L * 60L * 1000L
    private const val USER_AGENT = "StatusCraft/1.1"

    private val mainHandler = Handler(Looper.getMainLooper())
    private val fetchExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "StatusCraft-SportsLogos").apply { isDaemon = true }
    }

    private val memoryCache = LruCache<String, Bitmap>(64)
    private val inFlightKeys = ConcurrentHashMap.newKeySet<String>()
    private val failedUntilMs = ConcurrentHashMap<String, Long>()
    private val pendingCallbacks = ConcurrentHashMap<String, MutableList<() -> Unit>>()
    private val diskPruneLock = Any()

    // Canonical display-league -> ESPN API sport/league slugs for dynamic fallback lookups.
    private val dynamicLeagueSpecs: Map<String, DynamicLeagueSpec> = mapOf(
        "NFL" to DynamicLeagueSpec("NFL", "football", "nfl"),
        "NBA" to DynamicLeagueSpec("NBA", "basketball", "nba"),
        "MLB" to DynamicLeagueSpec("MLB", "baseball", "mlb"),
        "NHL" to DynamicLeagueSpec("NHL", "hockey", "nhl"),
        "WNBA" to DynamicLeagueSpec("WNBA", "basketball", "wnba"),
        "MLS" to DynamicLeagueSpec("MLS", "soccer", "usa.1"),
        "NWSL" to DynamicLeagueSpec("NWSL", "soccer", "usa.nwsl"),
        "PREMIER LEAGUE" to DynamicLeagueSpec("Premier League", "soccer", "eng.1"),
        "LA LIGA" to DynamicLeagueSpec("La Liga", "soccer", "esp.1"),
        "SERIE A" to DynamicLeagueSpec("Serie A", "soccer", "ita.1"),
        "BUNDESLIGA" to DynamicLeagueSpec("Bundesliga", "soccer", "ger.1"),
        "LIGUE 1" to DynamicLeagueSpec("Ligue 1", "soccer", "fra.1"),
        "CHAMPIONS LEAGUE" to DynamicLeagueSpec("Champions League", "soccer", "uefa.champions"),
        "EUROPA LEAGUE" to DynamicLeagueSpec("Europa League", "soccer", "uefa.europa"),
        "NCAAF" to DynamicLeagueSpec("NCAAF", "football", "college-football"),
        "CFB" to DynamicLeagueSpec("NCAAF", "football", "college-football"),
        "NCAA" to DynamicLeagueSpec("NCAA", "football", "college-football"),
        "NCAAB" to DynamicLeagueSpec("NCAAB", "basketball", "mens-college-basketball"),
        "CBB" to DynamicLeagueSpec("NCAAB", "basketball", "mens-college-basketball")
    )

    private fun nfl(
        abbrev: String,
        espnCode: String,
        color: Int,
        vararg aliases: String,
        fallback: String? = null
    ) = TeamEntry(
        league = "NFL",
        displayAbbrev = abbrev,
        espnSport = "football",
        espnLeague = "nfl",
        espnCode = espnCode,
        fallbackEspnCode = fallback,
        brandColor = color,
        aliases = aliases.toList() + abbrev.lowercase(Locale.US)
    )

    private fun nba(
        abbrev: String,
        espnCode: String,
        color: Int,
        vararg aliases: String,
        fallback: String? = null
    ) = TeamEntry(
        league = "NBA",
        displayAbbrev = abbrev,
        espnSport = "basketball",
        espnLeague = "nba",
        espnCode = espnCode,
        fallbackEspnCode = fallback,
        brandColor = color,
        aliases = aliases.toList() + abbrev.lowercase(Locale.US)
    )

    private fun mlb(
        abbrev: String,
        espnCode: String,
        color: Int,
        vararg aliases: String,
        fallback: String? = null
    ) = TeamEntry(
        league = "MLB",
        displayAbbrev = abbrev,
        espnSport = "baseball",
        espnLeague = "mlb",
        espnCode = espnCode,
        fallbackEspnCode = fallback,
        brandColor = color,
        aliases = aliases.toList() + abbrev.lowercase(Locale.US)
    )

    private fun nhl(
        abbrev: String,
        espnCode: String,
        color: Int,
        vararg aliases: String,
        fallback: String? = null
    ) = TeamEntry(
        league = "NHL",
        displayAbbrev = abbrev,
        espnSport = "hockey",
        espnLeague = "nhl",
        espnCode = espnCode,
        fallbackEspnCode = fallback,
        brandColor = color,
        aliases = aliases.toList() + abbrev.lowercase(Locale.US)
    )

    private fun wnba(
        abbrev: String,
        espnCode: String,
        color: Int,
        vararg aliases: String,
        fallback: String? = null
    ) = TeamEntry(
        league = "WNBA",
        displayAbbrev = abbrev,
        espnSport = "basketball",
        espnLeague = "wnba",
        espnCode = espnCode,
        fallbackEspnCode = fallback,
        brandColor = color,
        aliases = aliases.toList() + abbrev.lowercase(Locale.US)
    )

    private fun rgb(hex: Int): Int = 0xFF000000.toInt() or hex

    private val allTeams: List<TeamEntry> = listOf(
        // NFL (32)
        nfl("ARI", "ari", rgb(0x97233F), "arizona cardinals", "cardinals", "arizona", "cards"),
        nfl("ATL", "atl", rgb(0xA71930), "atlanta falcons", "falcons"),
        nfl("BAL", "bal", rgb(0x241773), "baltimore ravens", "ravens"),
        nfl("BUF", "buf", rgb(0x00338D), "buffalo bills", "bills"),
        nfl("CAR", "car", rgb(0x0085CA), "carolina panthers", "panthers"),
        nfl("CHI", "chi", rgb(0x0B162A), "chicago bears", "bears"),
        nfl("CIN", "cin", rgb(0xFB4F14), "cincinnati bengals", "bengals"),
        nfl("CLE", "cle", rgb(0x311D00), "cleveland browns", "browns"),
        nfl("DAL", "dal", rgb(0x003594), "dallas cowboys", "cowboys"),
        nfl("DEN", "den", rgb(0xFB4F14), "denver broncos", "broncos"),
        nfl("DET", "det", rgb(0x0076B6), "detroit lions", "lions"),
        nfl("GB", "gb", rgb(0x203731), "green bay packers", "packers", "gnb"),
        nfl("HOU", "hou", rgb(0x03202F), "houston texans", "texans"),
        nfl("IND", "ind", rgb(0x002C5F), "indianapolis colts", "colts"),
        nfl("JAX", "jax", rgb(0x006778), "jacksonville jaguars", "jaguars", "jags", "jac"),
        nfl("KC", "kc", rgb(0xE31837), "kansas city chiefs", "chiefs", "kan"),
        nfl("LV", "lv", rgb(0x111111), "las vegas raiders", "raiders", "oakland raiders", "lvr"),
        nfl("LAC", "lac", rgb(0x0080C6), "los angeles chargers", "la chargers", "chargers"),
        nfl("LAR", "lar", rgb(0x003594), "los angeles rams", "la rams", "rams"),
        nfl("MIA", "mia", rgb(0x008E97), "miami dolphins", "dolphins", "fins"),
        nfl("MIN", "min", rgb(0x4F2683), "minnesota vikings", "vikings", "vikes"),
        nfl("NE", "ne", rgb(0x002244), "new england patriots", "patriots", "pats", "nwe"),
        nfl("NO", "no", rgb(0xD3BC8D), "new orleans saints", "saints", "nor"),
        nfl("NYG", "nyg", rgb(0x0B2265), "new york giants", "ny giants", "giants"),
        nfl("NYJ", "nyj", rgb(0x125740), "new york jets", "ny jets", "jets"),
        nfl("PHI", "phi", rgb(0x004C54), "philadelphia eagles", "eagles"),
        nfl("PIT", "pit", rgb(0xFFB612), "pittsburgh steelers", "steelers"),
        nfl("SF", "sf", rgb(0xAA0000), "san francisco 49ers", "sf 49ers", "49ers", "niners", "sfo"),
        nfl("SEA", "sea", rgb(0x002244), "seattle seahawks", "seahawks", "hawks nfl"),
        nfl("TB", "tb", rgb(0xD50A0A), "tampa bay buccaneers", "buccaneers", "bucs", "tam"),
        nfl("TEN", "ten", rgb(0x0C2340), "tennessee titans", "titans"),
        nfl("WAS", "wsh", rgb(0x5A1414), "washington commanders", "commanders", "wsh", fallback = "was"),

        // NBA (30)
        nba("ATL", "atl", rgb(0xE03A3E), "atlanta hawks", "hawks"),
        nba("BOS", "bos", rgb(0x007A33), "boston celtics", "celtics"),
        nba("BKN", "bkn", rgb(0x111111), "brooklyn nets", "ny nets", "nets", "brk"),
        nba("CHA", "cha", rgb(0x1D1160), "charlotte hornets", "hornets", "cho"),
        nba("CHI", "chi", rgb(0xCE1141), "chicago bulls", "bulls"),
        nba("CLE", "cle", rgb(0x860038), "cleveland cavaliers", "cavaliers", "cavs"),
        nba("DAL", "dal", rgb(0x00538C), "dallas mavericks", "mavericks", "mavs"),
        nba("DEN", "den", rgb(0x0E2240), "denver nuggets", "nuggets"),
        nba("DET", "det", rgb(0xC8102E), "detroit pistons", "pistons"),
        nba("GSW", "gs", rgb(0x1D428A), "golden state warriors", "warriors", "dubs", "gs", fallback = "gsw"),
        nba("HOU", "hou", rgb(0xCE1141), "houston rockets", "rockets"),
        nba("IND", "ind", rgb(0x002D62), "indiana pacers", "pacers"),
        nba("LAC", "lac", rgb(0xC8102E), "los angeles clippers", "la clippers", "clippers"),
        nba("LAL", "lal", rgb(0x552583), "los angeles lakers", "la lakers", "lakers"),
        nba("MEM", "mem", rgb(0x5D76A9), "memphis grizzlies", "grizzlies", "grizz"),
        nba("MIA", "mia", rgb(0x98002E), "miami heat", "heat"),
        nba("MIL", "mil", rgb(0x00471B), "milwaukee bucks", "bucks"),
        nba("MIN", "min", rgb(0x0C2340), "minnesota timberwolves", "timberwolves", "wolves", "t-wolves"),
        nba("NOP", "no", rgb(0x0C2340), "new orleans pelicans", "pelicans", "pels", fallback = "nop"),
        nba("NYK", "ny", rgb(0x006BB6), "new york knicks", "ny knicks", "knicks", fallback = "nyk"),
        nba("OKC", "okc", rgb(0x007AC1), "oklahoma city thunder", "okc thunder", "thunder"),
        nba("ORL", "orl", rgb(0x0077C0), "orlando magic", "magic"),
        nba("PHI", "phi", rgb(0x006BB6), "philadelphia 76ers", "76ers", "sixers", "phila"),
        nba("PHX", "phx", rgb(0x1D1160), "phoenix suns", "suns", "pho"),
        nba("POR", "por", rgb(0xE03A3E), "portland trail blazers", "trail blazers", "blazers"),
        nba("SAC", "sac", rgb(0x5A2D81), "sacramento kings", "kings"),
        nba("SAS", "sa", rgb(0x1F2937), "san antonio spurs", "spurs", fallback = "sas"),
        nba("TOR", "tor", rgb(0xCE1141), "toronto raptors", "raptors", "raps"),
        nba("UTA", "utah", rgb(0x002B5C), "utah jazz", "jazz", "utah", fallback = "uta"),
        nba("WAS", "wsh", rgb(0x002B5C), "washington wizards", "wizards", "wsh", fallback = "was"),

        // MLB (30)
        mlb("ARI", "ari", rgb(0xA71930), "arizona diamondbacks", "diamondbacks", "d-backs", "dbacks", "az"),
        mlb("ATL", "atl", rgb(0xCE1141), "atlanta braves", "braves"),
        mlb("BAL", "bal", rgb(0xDF4601), "baltimore orioles", "orioles", "os"),
        mlb("BOS", "bos", rgb(0xBD3039), "boston red sox", "red sox"),
        mlb("CHC", "chc", rgb(0x0E3386), "chicago cubs", "cubs"),
        mlb("CWS", "chw", rgb(0x27251F), "chicago white sox", "white sox", "chw", fallback = "cws"),
        mlb("CIN", "cin", rgb(0xC6011F), "cincinnati reds", "reds"),
        mlb("CLE", "cle", rgb(0x00385D), "cleveland guardians", "guardians"),
        mlb("COL", "col", rgb(0x333366), "colorado rockies", "rockies"),
        mlb("DET", "det", rgb(0x0C2340), "detroit tigers", "tigers"),
        mlb("HOU", "hou", rgb(0xEB6E1F), "houston astros", "astros"),
        mlb("KC", "kc", rgb(0x004687), "kansas city royals", "royals", "kcr"),
        mlb("LAA", "laa", rgb(0xBA0021), "los angeles angels", "la angels", "angels"),
        mlb("LAD", "lad", rgb(0x005A9C), "los angeles dodgers", "la dodgers", "dodgers"),
        mlb("MIA", "mia", rgb(0x00A3E0), "miami marlins", "marlins"),
        mlb("MIL", "mil", rgb(0x12284B), "milwaukee brewers", "brewers"),
        mlb("MIN", "min", rgb(0x002B5C), "minnesota twins", "twins"),
        mlb("NYM", "nym", rgb(0x002D72), "new york mets", "ny mets", "mets"),
        mlb("NYY", "nyy", rgb(0x0C2340), "new york yankees", "ny yankees", "yankees", "yanks"),
        mlb("ATH", "ath", rgb(0x003831), "athletics", "oakland athletics", "sacramento athletics", "as", "oak", fallback = "oak"),
        mlb("PHI", "phi", rgb(0xE81828), "philadelphia phillies", "phillies"),
        mlb("PIT", "pit", rgb(0x27251F), "pittsburgh pirates", "pirates", "bucs mlb"),
        mlb("SD", "sd", rgb(0x2F241D), "san diego padres", "padres", "sdp"),
        mlb("SF", "sf", rgb(0xFD5A1E), "san francisco giants", "sf giants", "giants", "sfg"),
        mlb("SEA", "sea", rgb(0x005C5C), "seattle mariners", "mariners", "ms"),
        mlb("STL", "stl", rgb(0xC41E3A), "st louis cardinals", "st. louis cardinals", "cardinals"),
        mlb("TB", "tb", rgb(0x092C5C), "tampa bay rays", "rays", "tbr"),
        mlb("TEX", "tex", rgb(0x003278), "texas rangers", "rangers"),
        mlb("TOR", "tor", rgb(0x134A8E), "toronto blue jays", "blue jays", "jays"),
        mlb("WAS", "wsh", rgb(0xAB0003), "washington nationals", "nationals", "nats", "wsh", fallback = "was"),

        // NHL (32)
        nhl("ANA", "ana", rgb(0xF47A38), "anaheim ducks", "ducks"),
        nhl("BOS", "bos", rgb(0xFFB81C), "boston bruins", "bruins"),
        nhl("BUF", "buf", rgb(0x003087), "buffalo sabres", "sabres"),
        nhl("CGY", "cgy", rgb(0xD2001C), "calgary flames", "flames"),
        nhl("CAR", "car", rgb(0xCC0000), "carolina hurricanes", "hurricanes", "canes"),
        nhl("CHI", "chi", rgb(0xCF0A2C), "chicago blackhawks", "blackhawks"),
        nhl("COL", "col", rgb(0x6F263D), "colorado avalanche", "avalanche", "avs"),
        nhl("CBJ", "cbj", rgb(0x002654), "columbus blue jackets", "blue jackets"),
        nhl("DAL", "dal", rgb(0x006847), "dallas stars", "stars"),
        nhl("DET", "det", rgb(0xCE1126), "detroit red wings", "red wings"),
        nhl("EDM", "edm", rgb(0xFF4C00), "edmonton oilers", "oilers"),
        nhl("FLA", "fla", rgb(0x041E42), "florida panthers", "panthers"),
        nhl("LAK", "la", rgb(0x111111), "los angeles kings", "la kings", "kings", fallback = "lak"),
        nhl("MIN", "min", rgb(0x154734), "minnesota wild", "wild"),
        nhl("MTL", "mtl", rgb(0xAF1E2D), "montreal canadiens", "canadiens", "habs"),
        nhl("NSH", "nsh", rgb(0xFFB81C), "nashville predators", "predators", "preds"),
        nhl("NJD", "nj", rgb(0xCE1126), "new jersey devils", "devils", fallback = "njd"),
        nhl("NYI", "nyi", rgb(0x00539B), "new york islanders", "ny islanders", "islanders", "isles"),
        nhl("NYR", "nyr", rgb(0x0038A8), "new york rangers", "ny rangers", "rangers"),
        nhl("OTT", "ott", rgb(0xC52032), "ottawa senators", "senators", "sens"),
        nhl("PHI", "phi", rgb(0xF74902), "philadelphia flyers", "flyers"),
        nhl("PIT", "pit", rgb(0xFCB514), "pittsburgh penguins", "penguins", "pens"),
        nhl("SJS", "sj", rgb(0x006D75), "san jose sharks", "sharks", fallback = "sjs"),
        nhl("SEA", "sea", rgb(0x001628), "seattle kraken", "kraken"),
        nhl("STL", "stl", rgb(0x002F87), "st louis blues", "st. louis blues", "blues"),
        nhl("TBL", "tb", rgb(0x002868), "tampa bay lightning", "lightning", "bolts", fallback = "tbl"),
        nhl("TOR", "tor", rgb(0x00205B), "toronto maple leafs", "maple leafs", "leafs"),
        nhl("UTA", "utah", rgb(0x69B3E7), "utah mammoth", "mammoth", "utah hockey club", "utah hc", "utah", fallback = "uta"),
        nhl("VAN", "van", rgb(0x00205B), "vancouver canucks", "canucks"),
        nhl("VGK", "vgk", rgb(0xB4975A), "vegas golden knights", "golden knights", "knights"),
        nhl("WSH", "wsh", rgb(0xC8102E), "washington capitals", "capitals", "caps", "was", fallback = "was"),
        nhl("WPG", "wpg", rgb(0x041E42), "winnipeg jets", "jets"),

        // WNBA (15)
        wnba("ATL", "atl", rgb(0xE31837), "atlanta dream", "dream"),
        wnba("CHI", "chi", rgb(0x418FDE), "chicago sky", "sky"),
        wnba("CON", "conn", rgb(0xDC4405), "connecticut sun", "sun", "conn", fallback = "con"),
        wnba("DAL", "dal", rgb(0x0C2340), "dallas wings", "wings"),
        wnba("GSV", "gs", rgb(0xAD96DC), "golden state valkyries", "valkyries", fallback = "gsv"),
        wnba("IND", "ind", rgb(0x002D62), "indiana fever", "fever"),
        wnba("LAS", "la", rgb(0x702F8A), "los angeles sparks", "la sparks", "sparks", fallback = "las"),
        wnba("LV", "lv", rgb(0x111111), "las vegas aces", "aces", "lva"),
        wnba("MIN", "min", rgb(0x236192), "minnesota lynx", "lynx"),
        wnba("NYL", "ny", rgb(0x6ECEB2), "new york liberty", "ny liberty", "liberty", fallback = "nyl"),
        wnba("PHX", "phx", rgb(0xCB6015), "phoenix mercury", "mercury", "pho"),
        wnba("POR", "por", rgb(0xC8102E), "portland fire", "fire"),
        wnba("SEA", "sea", rgb(0x2C5234), "seattle storm", "storm"),
        wnba("TOR", "tor", rgb(0x6F2DA8), "toronto tempo", "tempo"),
        wnba("WAS", "wsh", rgb(0x0C2340), "washington mystics", "mystics", "wsh", fallback = "was")
    )

    private fun normalizeAlias(raw: String): String {
        return raw.lowercase(Locale.US)
            .replace(".", "")
            .replace("'", "")
            .replace("’", "")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    private fun normalizeLeagueKey(leagueHint: String): String {
        val up = leagueHint.trim().uppercase(Locale.US)
        return when (up) {
            "NFL", "NBA", "MLB", "NHL", "WNBA", "MLS", "NWSL" -> up
            "PREMIER LEAGUE", "EPL", "ENGLISH PREMIER LEAGUE" -> "PREMIER LEAGUE"
            "LA LIGA", "LALIGA" -> "LA LIGA"
            "SERIE A" -> "SERIE A"
            "BUNDESLIGA" -> "BUNDESLIGA"
            "LIGUE 1" -> "LIGUE 1"
            "CHAMPIONS LEAGUE", "UCL", "UEFA CHAMPIONS LEAGUE" -> "CHAMPIONS LEAGUE"
            "EUROPA LEAGUE", "UEL", "UEFA EUROPA LEAGUE" -> "EUROPA LEAGUE"
            "NCAAF", "CFB" -> "NCAAF"
            "NCAA" -> "NCAA"
            "NCAAB", "CBB" -> "NCAAB"
            else -> up
        }
    }

    private val entriesByLeagueAndAlias: Map<String, TeamEntry>
    private val entriesByAlias: Map<String, List<TeamEntry>>

    init {
        val byLeague = HashMap<String, TeamEntry>(allTeams.size * 4)
        val byAlias = HashMap<String, MutableList<TeamEntry>>(allTeams.size * 3)
        for (entry in allTeams) {
            for (rawAlias in entry.aliases) {
                val norm = normalizeAlias(rawAlias)
                if (norm.isBlank()) continue
                byLeague.putIfAbsent("${entry.league}|$norm", entry)
                val list = byAlias.getOrPut(norm) { ArrayList(2) }
                if (list.none { it === entry }) {
                    list.add(entry)
                }
            }
        }
        entriesByLeagueAndAlias = byLeague
        entriesByAlias = byAlias
    }

    private fun findEntries(rawName: String, leagueHint: String = ""): List<TeamEntry> {
        val norm = normalizeAlias(rawName)
        if (norm.isBlank()) return emptyList()
        val normLeague = normalizeLeagueKey(leagueHint)
        if (normLeague.isNotBlank()) {
            entriesByLeagueAndAlias["$normLeague|$norm"]?.let { return listOf(it) }
        }
        return entriesByAlias[norm].orEmpty()
    }

    private fun findBestEntry(rawName: String, rawAbbrev: String = "", leagueHint: String = ""): TeamEntry? {
        val normLeague = normalizeLeagueKey(leagueHint)
        if (normLeague.isNotBlank()) {
            if (rawName.isNotBlank()) {
                entriesByLeagueAndAlias["$normLeague|${normalizeAlias(rawName)}"]?.let { return it }
            }
            if (rawAbbrev.isNotBlank()) {
                entriesByLeagueAndAlias["$normLeague|${normalizeAlias(rawAbbrev)}"]?.let { return it }
            }
        }
        val byName = findEntries(rawName, leagueHint)
        if (byName.size == 1) return byName[0]
        val byAbbr = findEntries(rawAbbrev, leagueHint)
        if (byAbbr.size == 1) return byAbbr[0]
        if (byName.isNotEmpty()) {
            // Prefer major-league default order (NFL/NBA/MLB/NHL over WNBA for bare city codes).
            return byName.firstOrNull { it.league != "WNBA" } ?: byName[0]
        }
        return byAbbr.firstOrNull { it.league != "WNBA" } ?: byAbbr.firstOrNull()
    }

    /**
     * Resolves a canonical 2–3 letter display abbreviation when the team matches the static directory.
     */
    fun resolveTeamAbbrev(rawName: String, leagueHint: String = ""): String? {
        val normLeague = normalizeLeagueKey(leagueHint)
        if (normLeague.isNotBlank()) {
            entriesByLeagueAndAlias["$normLeague|${normalizeAlias(rawName)}"]?.let {
                return it.displayAbbrev
            }
        }
        val matches = findEntries(rawName, leagueHint)
        if (matches.isEmpty()) return null
        if (matches.size == 1) return matches[0].displayAbbrev
        val nonWnba = matches.filter { it.league != "WNBA" }
        val distinct = (if (nonWnba.isNotEmpty()) nonWnba else matches).map { it.displayAbbrev }.distinct()
        return if (distinct.size == 1) distinct[0] else null
    }

    /**
     * Infers the league from a pair of teams so shared nicknames (`Giants`, `Cardinals`, `Kings`,
     * `Panthers`, `Jets`, `Rangers`) resolve accurately even when a league header is absent.
     */
    fun inferLeagueFromPair(
        team1Raw: String,
        team1Abbrev: String,
        team2Raw: String,
        team2Abbrev: String
    ): String {
        val c1 = (findEntries(team1Raw) + findEntries(team1Abbrev)).distinct()
        val c2 = (findEntries(team2Raw) + findEntries(team2Abbrev)).distinct()
        if (c1.isNotEmpty() && c2.isNotEmpty()) {
            val l1 = c1.map { it.league }.toSet()
            val l2 = c2.map { it.league }.toSet()
            val common = l1.intersect(l2)
            if (common.size == 1) return common.first()
            val proOrder = listOf("NFL", "NBA", "MLB", "NHL", "WNBA")
            for (lg in proOrder) {
                if (lg in common) return lg
            }
        }
        if (c1.size == 1 && c1[0].league != "WNBA") return c1[0].league
        if (c2.size == 1 && c2[0].league != "WNBA") return c2[0].league
        if (c1.isNotEmpty()) {
            val leagues1 = c1.map { it.league }.distinct()
            if (leagues1.size == 1) return leagues1[0]
        }
        if (c2.isNotEmpty()) {
            val leagues2 = c2.map { it.league }.distinct()
            if (leagues2.size == 1) return leagues2[0]
        }
        return ""
    }

    /**
     * Returns the official franchise primary color for instant monogram fallback.
     */
    fun resolveTeamBrandColor(teamName: String, teamAbbrev: String, leagueHint: String = ""): Int? {
        return findBestEntry(teamName, teamAbbrev, leagueHint)?.brandColor
    }

    fun clearMemoryCache() {
        synchronized(memoryCache) {
            memoryCache.evictAll()
        }
    }

    /**
     * Main-thread safe lookup. Returns a cached Bitmap immediately if available, or kicks off an
     * asynchronous disk/HTTPS fetch and invokes [onLogoReady] on the main thread when cached.
     */
    fun resolveLogoOrFetchAsync(
        context: Context,
        teamName: String,
        teamAbbrev: String,
        leagueHint: String,
        onLogoReady: () -> Unit
    ): Bitmap? {
        if (isPlaceholder(teamName) && isPlaceholder(teamAbbrev)) return null
        val entry = findBestEntry(teamName, teamAbbrev, leagueHint)
        val normLeague = normalizeLeagueKey(leagueHint.ifBlank { entry?.league.orEmpty() })
        val dynamicSpec = dynamicLeagueSpecs[normLeague]
        if (entry == null && dynamicSpec == null) return null

        val cacheKey = entry?.cacheKey ?: run {
            val nameSlug = normalizeAlias(teamName.ifBlank { teamAbbrev })
                .replace(Regex("[^a-z0-9]+"), "_")
                .trim('_')
            if (nameSlug.length < 2) return null
            "${dynamicSpec!!.espnLeague}:$nameSlug"
        }

        synchronized(memoryCache) {
            val cached = memoryCache.get(cacheKey)
            if (cached != null && !cached.isRecycled) {
                return cached
            }
        }

        val now = SystemClock.elapsedRealtime()
        val retryAfter = failedUntilMs[cacheKey]
        if (retryAfter != null && now < retryAfter) {
            return null
        }

        val shouldStart = synchronized(pendingCallbacks) {
            val cachedAgain = synchronized(memoryCache) { memoryCache.get(cacheKey) }
            if (cachedAgain != null && !cachedAgain.isRecycled) {
                return cachedAgain
            }
            val list = pendingCallbacks.getOrPut(cacheKey) { ArrayList(2) }
            if (list.size < 6) {
                list.add(onLogoReady)
            }
            inFlightKeys.add(cacheKey)
        }
        if (!shouldStart) {
            return null
        }

        val appCtx = context.applicationContext
        val queryName = teamName.trim()
        val queryAbbrev = teamAbbrev.trim()
        fetchExecutor.execute {
            var resolved: Bitmap? = null
            try {
                resolved = loadOrFetchOnWorker(
                    appCtx = appCtx,
                    cacheKey = cacheKey,
                    entry = entry,
                    dynamicSpec = dynamicSpec,
                    teamName = queryName,
                    teamAbbrev = queryAbbrev
                )
            } catch (_: Throwable) {
                resolved = null
            } finally {
                val callbacks = synchronized(pendingCallbacks) {
                    if (resolved != null && !resolved.isRecycled) {
                        synchronized(memoryCache) {
                            memoryCache.put(cacheKey, resolved)
                        }
                        failedUntilMs.remove(cacheKey)
                    } else {
                        failedUntilMs[cacheKey] = SystemClock.elapsedRealtime() + NEGATIVE_BACKOFF_MS
                    }
                    inFlightKeys.remove(cacheKey)
                    pendingCallbacks.remove(cacheKey).orEmpty()
                }
                if (resolved != null && !resolved.isRecycled && callbacks.isNotEmpty()) {
                    mainHandler.post {
                        for (cb in callbacks) {
                            runCatching { cb() }
                        }
                    }
                }
            }
        }
        return null
    }

    private fun isPlaceholder(raw: String): Boolean {
        val t = raw.trim()
        return t.isBlank() ||
            t.equals("AWAY", ignoreCase = true) ||
            t.equals("HOME", ignoreCase = true) ||
            t.equals("T1", ignoreCase = true) ||
            t.equals("T2", ignoreCase = true)
    }

    private fun loadOrFetchOnWorker(
        appCtx: Context,
        cacheKey: String,
        entry: TeamEntry?,
        dynamicSpec: DynamicLeagueSpec?,
        teamName: String,
        teamAbbrev: String
    ): Bitmap? {
        val dir = File(appCtx.cacheDir, DISK_CACHE_DIR)
        if (!dir.exists()) {
            dir.mkdirs()
        }
        val safeName = cacheKey.replace(Regex("[^a-z0-9_.-]+"), "_")
        val diskFile = File(dir, "$safeName.png")

        // 1) Disk cache check
        if (diskFile.exists() && diskFile.isFile) {
            val ageMs = System.currentTimeMillis() - diskFile.lastModified()
            if (ageMs in 0L..DISK_PNG_TTL_MS) {
                runCatching { diskFile.readBytes() }.getOrNull()?.let { bytes ->
                    decodeScaledBitmap(bytes)?.let { return it }
                }
            }
        }

        // 2) Static ESPN CDN lookup for NFL / NBA / MLB / NHL / WNBA
        if (entry != null) {
            val codes = buildList {
                add(entry.espnCode)
                entry.fallbackEspnCode?.takeIf { it.isNotBlank() && it != entry.espnCode }?.let { add(it) }
            }
            for (code in codes) {
                val encodedPath = URLEncoder.encode("/i/teamlogos/${entry.espnLeague}/500/$code.png", "UTF-8")
                val combinerUrl = "https://a.espncdn.com/combiner/i?img=$encodedPath&h=128&w=128"
                downloadAndPersist(dir, diskFile, combinerUrl)?.let { return it }
                val directUrl = "https://a.espncdn.com/i/teamlogos/${entry.espnLeague}/500/$code.png"
                downloadAndPersist(dir, diskFile, directUrl)?.let { return it }
            }
        }

        // 3) Dynamic ESPN teams directory fallback (MLS, NWSL, EPL, La Liga, UCL, NCAA, or relocated pro teams)
        val spec = dynamicSpec ?: entry?.let { DynamicLeagueSpec(it.league, it.espnSport, it.espnLeague) }
        if (spec != null) {
            val logoUrl = lookupLogoUrlFromDirectory(dir, spec, teamName, teamAbbrev)
            if (!logoUrl.isNullOrBlank() && logoUrl.startsWith("https://")) {
                downloadAndPersist(dir, diskFile, logoUrl)?.let { return it }
            }
        }
        return null
    }

    private fun downloadAndPersist(dir: File, diskFile: File, urlString: String): Bitmap? {
        val bytes = downloadBytes(urlString, MAX_IMAGE_BYTES) ?: return null
        val bmp = decodeScaledBitmap(bytes) ?: return null
        writeBytesAtomic(dir, diskFile, bytes)
        pruneOldPngsIfNeeded(dir)
        return bmp
    }

    private fun lookupLogoUrlFromDirectory(
        dir: File,
        spec: DynamicLeagueSpec,
        teamName: String,
        teamAbbrev: String
    ): String? {
        val jsonFile = File(dir, "dir_${spec.espnSport}_${spec.espnLeague}.json")
        var jsonText: String? = null
        if (jsonFile.exists() && jsonFile.isFile) {
            val ageMs = System.currentTimeMillis() - jsonFile.lastModified()
            if (ageMs in 0L..DISK_DIR_JSON_TTL_MS) {
                jsonText = runCatching { jsonFile.readText(Charsets.UTF_8) }.getOrNull()
            }
        }
        if (jsonText.isNullOrBlank()) {
            val url = "https://site.api.espn.com/apis/site/v2/sports/${spec.espnSport}/${spec.espnLeague}/teams?limit=500"
            val rawBytes = downloadBytes(url, MAX_DIRECTORY_JSON_BYTES) ?: return null
            jsonText = rawBytes.toString(Charsets.UTF_8)
            writeBytesAtomic(dir, jsonFile, rawBytes)
        }

        val targetName = normalizeAlias(teamName)
        val targetAbbr = normalizeAlias(teamAbbrev)
        if (targetName.isBlank() && targetAbbr.isBlank()) return null

        return try {
            val root = JSONObject(jsonText)
            val sportsArr = root.optJSONArray("sports") ?: return null
            var partialMatchUrl: String? = null
            for (s in 0 until sportsArr.length()) {
                val leaguesArr = sportsArr.optJSONObject(s)?.optJSONArray("leagues") ?: continue
                for (l in 0 until leaguesArr.length()) {
                    val teamsArr = leaguesArr.optJSONObject(l)?.optJSONArray("teams") ?: continue
                    for (t in 0 until teamsArr.length()) {
                        val teamObj = teamsArr.optJSONObject(t)?.optJSONObject("team") ?: continue
                        val logos = teamObj.optJSONArray("logos") ?: continue
                        val href = logos.optJSONObject(0)?.optString("href").orEmpty()
                        if (!href.startsWith("https://")) continue

                        val abbr = normalizeAlias(teamObj.optString("abbreviation"))
                        val displayName = normalizeAlias(teamObj.optString("displayName"))
                        val shortName = normalizeAlias(teamObj.optString("shortDisplayName"))
                        val nickname = normalizeAlias(teamObj.optString("name"))
                        val location = normalizeAlias(teamObj.optString("location"))

                        val exactNameMatch = targetName.isNotBlank() && (
                            targetName == displayName ||
                                targetName == shortName ||
                                targetName == nickname ||
                                targetName == location
                            )
                        val exactAbbrMatch = targetAbbr.length >= 2 && targetAbbr == abbr
                        if (exactNameMatch || exactAbbrMatch) {
                            return href
                        }
                        if (partialMatchUrl == null && targetName.length >= 4) {
                            if ((displayName.isNotBlank() && displayName.contains(targetName)) ||
                                (nickname.length >= 4 && targetName.contains(nickname))
                            ) {
                                partialMatchUrl = href
                            }
                        }
                    }
                }
            }
            partialMatchUrl
        } catch (_: Throwable) {
            null
        }
    }

    private fun downloadBytes(urlString: String, maxBytes: Int): ByteArray? {
        if (!urlString.startsWith("https://")) return null
        var conn: HttpURLConnection? = null
        return try {
            val url = URL(urlString)
            conn = (url.openConnection() as? HttpURLConnection) ?: return null
            conn.instanceFollowRedirects = true
            conn.connectTimeout = CONNECT_TIMEOUT_MS
            conn.readTimeout = READ_TIMEOUT_MS
            conn.setRequestProperty("User-Agent", USER_AGENT)
            val code = conn.responseCode
            if (code !in 200..299) return null
            val contentLen = conn.contentLength
            if (contentLen > maxBytes) return null
            conn.inputStream.use { input ->
                val out = ByteArrayOutputStream(if (contentLen > 0) contentLen else 8192)
                val buf = ByteArray(8192)
                var total = 0
                while (true) {
                    val read = input.read(buf)
                    if (read <= 0) break
                    total += read
                    if (total > maxBytes) return null
                    out.write(buf, 0, read)
                }
                out.toByteArray()
            }
        } catch (_: Throwable) {
            null
        } finally {
            try {
                conn?.disconnect()
            } catch (_: Throwable) {
            }
        }
    }

    private fun decodeScaledBitmap(bytes: ByteArray): Bitmap? {
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            val rawW = bounds.outWidth
            val rawH = bounds.outHeight
            if (rawW < 12 || rawH < 12) return null
            var sample = 1
            while ((rawW / sample) > LOGO_MAX_PX * 2 || (rawH / sample) > LOGO_MAX_PX * 2) {
                sample *= 2
            }
            val opts = BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts) ?: return null
            val maxDim = maxOf(decoded.width, decoded.height)
            if (maxDim <= LOGO_MAX_PX) {
                decoded
            } else {
                val scale = LOGO_MAX_PX.toFloat() / maxDim.toFloat()
                val dstW = (decoded.width * scale).toInt().coerceAtLeast(1)
                val dstH = (decoded.height * scale).toInt().coerceAtLeast(1)
                val scaled = Bitmap.createScaledBitmap(decoded, dstW, dstH, true)
                if (scaled !== decoded && !decoded.isRecycled) {
                    decoded.recycle()
                }
                scaled
            }
        } catch (_: Throwable) {
            null
        }
    }

    private fun writeBytesAtomic(dir: File, target: File, bytes: ByteArray) {
        val tmp = File(dir, "${target.name}.tmp")
        try {
            tmp.writeBytes(bytes)
            if (!tmp.renameTo(target)) {
                target.writeBytes(bytes)
                runCatching { tmp.delete() }
            }
        } catch (_: Throwable) {
            runCatching { tmp.delete() }
        }
    }

    private fun pruneOldPngsIfNeeded(dir: File) {
        synchronized(diskPruneLock) {
            try {
                val pngs = dir.listFiles { f -> f.isFile && f.name.endsWith(".png") } ?: return
                if (pngs.size <= MAX_DISK_PNG_FILES) return
                val sorted = pngs.sortedBy { it.lastModified() }
                val excess = sorted.size - MAX_DISK_PNG_FILES
                for (i in 0 until excess) {
                    runCatching { sorted[i].delete() }
                }
            } catch (_: Throwable) {
            }
        }
    }

    @Suppress("unused")
    fun trimExpiredBackoffs() {
        val now = SystemClock.elapsedRealtime()
        failedUntilMs.entries.removeIf { it.value <= now || (it.value - now) > TimeUnit.HOURS.toMillis(2) }
    }
}
