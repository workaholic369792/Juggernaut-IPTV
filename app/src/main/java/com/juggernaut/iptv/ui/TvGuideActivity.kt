package com.juggernaut.iptv.data

import com.juggernaut.iptv.model.ContentType
import com.juggernaut.iptv.model.EpgProgram
import com.juggernaut.iptv.model.MediaItemModel
import com.juggernaut.iptv.model.PortalConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

object IptvRepository {
    class EpgList : ArrayList<EpgProgram>()
    data class GuideProgram(val channelId: String, val title: String, val startMs: Long, val endMs: Long)
    data class ChannelMatch(val item: MediaItemModel, val score: Int, val reason: String)

    private val BACKUP_EPG_URLS = listOf(
        "https://epgshare01.online/epgshare01/epg_ripper_US2.xml.gz",
        "https://epgshare01.online/epgshare01/epg_ripper_US_LOCALS1.xml.gz",
        "https://epgshare01.online/epgshare01/epg_ripper_US_SPORTS1.xml.gz",
        "https://www.open-epg.com/files/unitedstates.xml.gz",
        "https://www.open-epg.com/files/unitedkingdom.xml.gz",
        "https://www.open-epg.com/files/canada.xml.gz"
    )

    private val backupScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    var rawLive: List<MediaItemModel> = emptyList()
    var rawVod: List<MediaItemModel> = emptyList()
    var rawSeries: List<MediaItemModel> = emptyList()
    var liveItems: List<MediaItemModel> = emptyList()
    var vodItems: List<MediaItemModel> = emptyList()
    var seriesItems: List<MediaItemModel> = emptyList()

    var epgMap: Map<String, EpgList> = emptyMap()
    var backupEpgMaps: List<Map<String, EpgList>> = emptyList()
    var detectedEpgUrl: String = ""
    var epgStatusText: String = "Built-in guide active"

    @Volatile
    var epgVersion: Int = 0

    private var activeConfig: PortalConfig? = null

    @Volatile
    private var epgLoading = false

    fun clearAll() {
        rawLive = emptyList()
        rawVod = emptyList()
        rawSeries = emptyList()
        liveItems = emptyList()
        vodItems = emptyList()
        seriesItems = emptyList()
        epgMap = emptyMap()
        backupEpgMaps = emptyList()
        detectedEpgUrl = ""
        epgStatusText = "Built-in guide active"
        activeConfig = null
        epgLoading = false
    }

    fun isEpgLoading(): Boolean = epgLoading

    suspend fun loadAllContent(config: PortalConfig): Result<Boolean> = withContext(Dispatchers.IO) {
        try {
            detectedEpgUrl = ""
            epgMap = emptyMap()
            backupEpgMaps = emptyList()
            epgStatusText = "Built-in guide active"
            activeConfig = config

            if (config.mode == "XTREAM") {
                val server = PlaylistFetcher.normalizeUrl(config.serverUrl)
                if (server.isBlank() || config.username.isBlank() || config.password.isBlank())
                    return@withContext Result.failure(Exception("Enter Server URL, Username, and Password"))
                val c = config.copy(serverUrl = server)
                val base = "$server/player_api.php?username=${config.username}&password=${config.password}"
                rawLive = runCatching { PlaylistFetcher.fetchXtreamLive(c, "$base&action=get_live_streams") }.getOrElse { emptyList() }
                rawVod = runCatching { PlaylistFetcher.fetchXtreamVod(c, "$base&action=get_vod_streams") }.getOrElse { emptyList() }
                rawSeries = emptyList()
                if (rawLive.isEmpty() && rawVod.isEmpty())
                    return@withContext Result.failure(Exception("No channels found. Check Xtream login."))
            } else {
                val m3u = PlaylistFetcher.normalizeUrl(config.m3uUrl)
                if (m3u.isBlank() || (!m3u.startsWith("http://", true) && !m3u.startsWith("https://", true)))
                    return@withContext Result.failure(Exception("Enter full M3U URL starting with http://"))
                val parsed = runCatching { PlaylistFetcher.fetchM3uStream(m3u) }.getOrElse { emptyList() }
                if (parsed.isEmpty()) return@withContext Result.failure(Exception("No channels loaded. Check M3U URL."))
                rawLive = parsed.filter { it.type == ContentType.LIVE }
                rawVod = parsed.filter { it.type == ContentType.VOD }
                rawSeries = parsed.filter { it.type == ContentType.SERIES }
                if (rawLive.isEmpty()) rawLive = parsed
            }

            applyGroupFilter(emptySet())

            startEpgLoadInBackground(config)

            Result.success(true)
        } catch (t: Throwable) {
            Result.failure(Exception(t.message ?: "Failed to load playlist"))
        }
    }

    fun startEpgLoadInBackground(config: PortalConfig? = activeConfig) {
        val cfg = config ?: return
        if (epgLoading) return
        epgLoading = true
        epgStatusText = "Loading playlist EPG..."
        backupScope.launch {
            try {
                val epgUrl = PlaylistFetcher.resolveEpgUrl(cfg, detectedEpgUrl)
                if (epgUrl.isNotBlank()) {
                    val result: Pair<Map<String, EpgList>?, String>? = runCatching {
                        PlaylistFetcher.loadEpg(epgUrl)
                    }.getOrNull()
                    val res = result?.first
                    if (res != null) {
                        epgMap = res
                        epgStatusText = result.second
                        epgVersion++
                    }
                }
            } catch (_: Throwable) { }

            backupScope.launch {
                try {
                    val backups = loadBackupEpgsParallel()
                    backupEpgMaps = backups
                    if (backups.isNotEmpty()) {
                        epgStatusText = "Backup EPG active (${backups.size}/${BACKUP_EPG_URLS.size})"
                    }
                } catch (_: Throwable) { }
                epgVersion++
                epgLoading = false
            }
        }
    }

    fun forceRefreshEpg() {
        val config = activeConfig
        if (config == null) {
            epgStatusText = "No active playlist"
            return
        }
        epgMap = emptyMap()
        backupEpgMaps = emptyList()
        epgVersion++
        epgLoading = false
        startEpgLoadInBackground(config)
    }

    private suspend fun loadBackupEpgsParallel(): List<Map<String, EpgList>> = coroutineScope {
        BACKUP_EPG_URLS.map { url ->
            async(Dispatchers.IO) {
                val result: Pair<Map<String, EpgList>?, String>? = runCatching {
                    PlaylistFetcher.loadEpg(url)
                }.getOrNull()
                result?.first
            }
        }.awaitAll().filterNotNull().filter { it.isNotEmpty() }
    }

    fun hasEpg(): Boolean = epgMap.isNotEmpty() || backupEpgMaps.isNotEmpty()

    suspend fun reloadEpgOnly(config: PortalConfig): Pair<Boolean, String> = withContext(Dispatchers.IO) {
        forceRefreshEpg()
        true to epgStatusText
    }

    fun getAllLiveGroups(): List<String> =
        rawLive.map { it.category.ifBlank { "General" } }.distinct().sorted()

    fun applyGroupFilter(selectedLiveGroups: Set<String>) {
        liveItems = if (selectedLiveGroups.isEmpty()) rawLive
        else rawLive.filter { selectedLiveGroups.contains(it.category.ifBlank { "General" }) }
        vodItems = rawVod
        seriesItems = rawSeries
    }

    private fun normalizeSportsText(raw: String): String = raw.lowercase()
        .replace("+", " plus ")
        .replace(Regex("[^a-z0-9 ]"), " ")
        .replace(Regex("\\s+"), " ")
        .trim()

    fun findSportsMatches(
        league: String,
        title: String,
        broadcasts: List<String>,
        limit: Int = 30
    ): List<ChannelMatch> {
        val pool = (rawLive.ifEmpty { liveItems })
            .distinctBy { "${it.name.lowercase()}|${it.category.lowercase()}|${it.streamUrl}" }

        val leagueTokens = when (league.uppercase()) {
            "NFL" -> listOf("nfl", "sunday ticket", "redzone", "football", "cbs", "fox", "nbc", "espn", "prime", "ppv", "event", "sport")
            "NBA" -> listOf("nba", "basketball", "espn", "tnt", "abc", "ppv", "event", "sport")
            "WNBA" -> listOf("wnba", "nba", "basketball", "espn", "prime", "ion", "ppv", "event", "sport")
            "NASCAR" -> listOf("nascar", "motorsport", "racing", "f1", "formula 1", "dirtvision", "flosports", "fox", "nbc", "ppv", "event", "sport")
            "UFC" -> listOf("ufc", "mma", "boxing", "fight", "ppv", "event", "espn", "dazn", "sport")
            "PFL" -> listOf("pfl", "mma", "fight", "ppv", "event", "espn", "dazn", "sport")
            "SOCCER" -> listOf("soccer", "football", "mls", "premier", "liga", "serie", "bundesliga", "uefa", "champions", "fanatiz", "bein", "peacock", "dazn", "event", "sport")
            "GOLF" -> listOf("golf", "pga", "lpga", "cbs", "nbc", "espn", "sport")
            "TENNIS" -> listOf("tennis", "atp", "wta", "espn", "sky", "ppv", "event", "sport")
            "BOWLING" -> listOf("bowl", "pba", "fox", "fs1", "espn", "sport")
            else -> listOf("sport", "espn", "ppv", "event")
        }

        val networkTokens = mapOf(
            "espn" to listOf("espn", "espn plus"),
            "abc" to listOf("abc", "local abc", "abc locals"),
            "cbs" to listOf("cbs", "local cbs", "cbs locals"),
            "fox" to listOf("fox", "local fox", "fox locals", "fs1", "fs2"),
            "nbc" to listOf("nbc", "local nbc", "nbc locals", "peacock"),
            "peacock" to listOf("peacock"),
            "prime" to listOf("prime", "amazon"),
            "amazon" to listOf("amazon", "prime"),
            "dazn" to listOf("dazn"),
            "sky" to listOf("sky", "sky sports"),
            "tnt" to listOf("tnt", "sports"),
            "ppv" to listOf("ppv", "live events", "events")
        )

        val stopWords = setOf(
            "vs", "at", "the", "and", "live", "cup", "series", "night",
            "main", "event", "round", "final", "championship", "game"
        )
        val titleKeys = normalizeSportsText(title)
            .split(" ")
            .filter { it.length >= 3 && it !in stopWords }
            .distinct()

        val normBroadcasts = broadcasts.map(::normalizeSportsText).filter { it.isNotEmpty() }
        val expandedBroadcastTokens = normBroadcasts.flatMap { b ->
            val mapped = networkTokens.entries
                .filter { (k, _) -> b.contains(k) }
                .flatMap { it.value }
            listOf(b) + mapped
        }.distinct()

        return pool.mapNotNull { ch ->
            val name = normalizeSportsText(ch.name)
            val cat = normalizeSportsText(ch.category)
            var score = 0
            var reason: String? = null

            if (titleKeys.any { name.contains(it) }) {
                score += 150
                reason = "Event match"
            }
            if (hasEpg()) {
                val (nowTitle, _) = getNowAndNext(ch.id, ch.category, ch.name)
                val nowNorm = normalizeSportsText(nowTitle)
                if (titleKeys.any { nowNorm.contains(it) }) {
                    score += 125
                    reason = reason ?: "EPG live"
                }
            }
            expandedBroadcastTokens.forEachIndexed { idx, tok ->
                when {
                    name.contains(tok) -> {
                        score += (110 - idx * 4).coerceAtLeast(45)
                        if (reason == null) reason = ch.category.ifBlank { tok.uppercase() }
                    }
                    cat.contains(tok) -> {
                        score += (90 - idx * 4).coerceAtLeast(35)
                        if (reason == null) reason = ch.category.ifBlank { tok.uppercase() }
                    }
                }
            }
            leagueTokens.forEachIndexed { idx, tok ->
                val inCat = cat.contains(tok)
                val inName = name.contains(tok)
                if (inCat || inName) {
                    val base = if (idx == 0 && inCat) 85 else if (inCat) 60 else 45
                    score += (base - idx * 3).coerceAtLeast(15)
                    if (reason == null) reason = ch.category.ifBlank { tok.uppercase() }
                }
            }
            if (cat.contains("24 7") || cat.contains("replay") || cat.contains("radio") || cat.contains("movie")) {
                score -= 35
            }
            if (score > 0) ChannelMatch(ch, score, reason ?: ch.category.ifBlank { "Sports" }) else null
        }.sortedByDescending { it.score }.take(limit)
    }

    fun getDayBounds(dayOffset: Int): Pair<Long, Long> = GuideData.getDayBounds(dayOffset)

    fun getProgramsForChannel(item: MediaItemModel, start: Long, end: Long): List<GuideProgram> {
        val main = GuideData.getPrograms(item, start, end, epgMap)
        if (main.isNotEmpty()) return main
        for (map in backupEpgMaps) {
            val progs = GuideData.getPrograms(item, start, end, map)
            if (progs.isNotEmpty()) return progs
        }
        return emptyList()
    }

    fun getNowAndNext(channelId: String, category: String = "", channelName: String = ""): Pair<String, String> {
        val primary = GuideData.getNowAndNext(channelId, category, channelName, epgMap)
        if (primary.first.isNotBlank() && primary.first != "No information") return primary
        for (map in backupEpgMaps) {
            val backup = GuideData.getNowAndNext(channelId, category, channelName, map)
            if (backup.first.isNotBlank() && backup.first != "No information") return backup
        }
        return primary
    }
}
    private fun fillGuideGaps(
        channelId: String,
        progs: List<IptvRepository.GuideProgram>,
        dStart: Long,
        dEnd: Long,
        pastCutoff: Long,
        futureCutoff: Long
    ): List<IptvRepository.GuideProgram> {
        val out = mutableListOf<IptvRepository.GuideProgram>()
        val windowStart = maxOf(dStart, pastCutoff)
        val windowEnd = minOf(dEnd, futureCutoff)
        if (windowEnd <= windowStart) return progs

        var cursor = windowStart
        progs.sortedBy { it.startMs }.forEach { p ->
            val s = p.startMs.coerceIn(windowStart, windowEnd)
            val e = p.endMs.coerceIn(windowStart, windowEnd)
            if (e <= s) return@forEach

            if (s > cursor) {
                out.add(IptvRepository.GuideProgram(
                    channelId = channelId,
                    title = "No information",
                    startMs = cursor,
                    endMs = s
                ))
            }
            out.add(p.copy(
                startMs = maxOf(p.startMs, cursor),
                endMs = p.endMs
            ))
            cursor = maxOf(cursor, e)
        }

        if (cursor < windowEnd) {
            out.add(IptvRepository.GuideProgram(
                channelId = channelId,
                title = "No information",
                startMs = cursor,
                endMs = windowEnd
            ))
        }
        return out
    }

    private fun rebuild(focusFirst: Boolean) {
        llLeft.removeAllViews(); llRight.removeAllViews()
        filteredCount = channels.size
        val dStart = timelineStartMs
        val dEnd = dStart + timelineHours * 3600_000L
        val now = System.currentTimeMillis()
        val pastCutoff = now - 4 * 3600_000L
        val futureCutoff = now + (timelineHours - 4) * 3600_000L
        val totalW = dp((timelineHours * 60 * dpMin).toInt())
        var firstBlock: View? = null

        channels.take(limit).forEachIndexed { idx, item ->
            val leftRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(6), dp(2), dp(6), dp(2))
                layoutParams = LinearLayout.LayoutParams(dp(leftW), dp(rowH))
                background = GradientDrawable().apply {
                    setColor(Color.parseColor("#11161D")); setStroke(dp(1), Color.parseColor("#1F2733"))
                }
            }
            leftRow.addView(TextView(this).apply {
                text = (idx + 1).toString(); textSize = 12f; setTextColor(Color.parseColor("#60A5FA"))
                gravity = Gravity.CENTER; layoutParams = LinearLayout.LayoutParams(dp(22), -2)
            })
            val logoFrame = FrameLayout(this).apply {
                layoutParams = LinearLayout.LayoutParams(dp(42), dp(32)).apply { rightMargin = dp(8) }
                background = GradientDrawable().apply { setColor(Color.parseColor("#1B2430")); cornerRadius = dp(6).toFloat() }
            }
            val iv = ImageView(this).apply {
                layoutParams = FrameLayout.LayoutParams(-1, -1); scaleType = ImageView.ScaleType.CENTER_INSIDE
            }
            val fb = TextView(this).apply {
                text = item.name.substringAfter(":").trim().ifBlank { item.name }.take(3).uppercase()
                textSize = 10f; setTextColor(Color.WHITE); gravity = Gravity.CENTER
                layoutParams = FrameLayout.LayoutParams(-1, -1)
            }
            logoFrame.addView(iv); logoFrame.addView(fb); leftRow.addView(logoFrame)
            loadLogo(item.logoUrl, iv, fb)
            leftRow.addView(TextView(this).apply {
                text = item.name; textSize = 13f; setTextColor(Color.parseColor("#F1F5F9"))
                maxLines = 1; ellipsize = TextUtils.TruncateAt.END
                layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
            })
            llLeft.addView(leftRow)

            val row = FrameLayout(this).apply {
                layoutParams = LinearLayout.LayoutParams(totalW, dp(rowH))
                setBackgroundColor(Color.parseColor("#0D1218"))
            }
            val rawProgs = IptvRepository.getProgramsForChannel(item, dStart, dEnd)
                .sortedBy { it.startMs }
            val displayProgs = fillGuideGaps(item.id, rawProgs, dStart, dEnd, pastCutoff, futureCutoff)

            displayProgs.forEach { p ->
                val sMin = ((p.startMs - dStart) / 60_000.0).coerceIn(0.0, (timelineHours * 60).toDouble())
                val eMin = ((p.endMs - dStart) / 60_000.0).coerceIn(sMin, (timelineHours * 60).toDouble())
                val isNow = now in p.startMs..p.endMs
                val isPast = p.endMs <= now
                val v = TextView(this).apply {
                    text = p.title.ifBlank { "No information" }
                    textSize = 14f
                    setTextColor(Color.parseColor(if (isPast) "#5B6573" else "#E5E7EB"))
                    gravity = Gravity.CENTER_VERTICAL; maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END; setPadding(dp(12), 0, dp(12), 0)
                    setBackgroundColor(Color.parseColor(when {
                        isPast -> "#14181F"
                        isNow -> "#2B3038"
                        else -> "#1C2127"
                    }))
                    isFocusable = !isPast
                    isFocusableInTouchMode = false
                }
                if (!isPast) {
                    v.setOnFocusChangeListener { view, f ->
                        val tv = view as TextView
                        if (f) { setStage(2, false); tv.setBackgroundColor(Color.parseColor("#D1D5DB")); tv.setTextColor(Color.BLACK) }
                        else { tv.setBackgroundColor(Color.parseColor(if (isNow) "#2B3038" else "#1C2127")); tv.setTextColor(Color.parseColor("#E5E7EB")) }
                    }
                    v.setOnClickListener { setStage(2, false); onProgramTap(item, p) }
                    if (firstBlock == null) firstBlock = v
                }
                row.addView(v, FrameLayout.LayoutParams(
                    dp(((eMin - sMin).coerceAtLeast(15.0) * dpMin).toInt()).coerceAtLeast(dp(30)),
                    dp(rowH - 2)
                ).apply { leftMargin = dp((sMin * dpMin).toInt()); topMargin = dp(1) })
            }
            llRight.addView(row)
        }
        if (focusFirst && firstBlock != null && stage == 2) llRight.post { firstBlock?.requestFocus() }
        updateNow()
    }

    private fun loadLogo(url: String, iv: ImageView, fb: TextView) {
        if (url.isBlank()) { iv.visibility = View.GONE; fb.visibility = View.VISIBLE; return }
        iv.tag = url
        Thread {
            val bmp = try {
                val req = Request.Builder().url(url).header("User-Agent", "Mozilla/5.0").build()
                http.newCall(req).execute().use { r ->
                    if (r.isSuccessful) BitmapFactory.decodeStream(r.body?.byteStream()) else null
                }
            } catch (_: Throwable) { null }
            runOnUiThread {
                if (iv.tag == url && bmp != null) {
                    iv.setImageBitmap(bmp); iv.visibility = View.VISIBLE; fb.visibility = View.GONE
                } else { iv.visibility = View.GONE; fb.visibility = View.VISIBLE }
            }
        }.start()
    }

    private fun clearPreview() {
        player?.pause(); inlineItem = null; previewView.player = null
    }

    private fun onProgramTap(item: MediaItemModel, p: IptvRepository.GuideProgram) {
        val now = System.currentTimeMillis()
        if (p.startMs > now) {
            AlertDialog.Builder(this).setTitle("Record this show?")
                .setMessage("${p.title}\n${item.name}\n${timeFmt.format(Date(p.startMs))} – ${timeFmt.format(Date(p.endMs))}")
                .setPositiveButton("Record") { _, _ -> Toast.makeText(this, "Recording scheduled: ${p.title}", Toast.LENGTH_SHORT).show() }
                .setNeutralButton("Play Channel") { _, _ -> playInline(item) }
                .setNegativeButton("Cancel", null).show()
        } else if (now in p.startMs..p.endMs) {
            playInline(item)
        }
    }

    private fun playInline(item: MediaItemModel) {
        prefs.addRecentItem(item)
        val exo = player ?: buildExo().also { player = it }
        previewView.player = exo
        exo.setMediaItem(MediaItem.fromUri(item.streamUrl))
        exo.prepare(); exo.playWhenReady = true
        inlineItem = item
        tvInfoTitle.text = item.name
        tvSourceGroup.text = selectedGroup

        val now = System.currentTimeMillis()
        val current = IptvRepository.getProgramsForChannel(item, now - 4 * 3600_000L, now + 8 * 3600_000L)
            .firstOrNull { now in it.startMs..it.endMs }
        if (current != null) {
            tvInfoMeta.text = "${timeFmt.format(Date(current.startMs))} – ${timeFmt.format(Date(current.endMs))}"
            val total = (current.endMs - current.startMs).coerceAtLeast(1L)
            val remain = (current.endMs - now).coerceAtLeast(0L)
            val pct = ((now - current.startMs) * 100 / total).toInt().coerceIn(0, 100)
            pbProgress.progress = pct
            tvRemaining.text = "${remain / 60_000} min"
        } else {
            tvInfoMeta.text = ""
            pbProgress.progress = 0
            tvRemaining.text = ""
        }
    }

    private fun buildExo(): ExoPlayer {
        val httpFactory = DefaultHttpDataSource.Factory()
            .setUserAgent("IPTVSmarters/1.0")
            .setConnectTimeoutMs(15000).setReadTimeoutMs(15000)
            .setAllowCrossProtocolRedirects(true)
        return ExoPlayer.Builder(this)
            .setMediaSourceFactory(DefaultMediaSourceFactory(httpFactory)).build()
    }

    private fun openFull(item: MediaItemModel?) {
        if (item == null) return
        launchedFullPlayer = true
        player?.pause()
        startActivity(Intent(this, PlayerActivity::class.java).apply {
            putExtra("STREAM_URL", item.streamUrl); putExtra("TITLE", item.name)
        })
    }

    private fun updateNow() {
        rulerClock.text = rulerFmt.format(Calendar.getInstance().time)
        val now = System.currentTimeMillis()
        val minsFromStart = ((now - timelineStartMs) / 60_000.0).coerceIn(0.0, (timelineHours * 60).toDouble())
        val x = dp((minsFromStart * dpMin).toInt()).toFloat()
        nowLine.translationX = x
        nowDot.translationX = x - dp(4)
    }

    private fun scrollNow(attempt: Int = 0) {
        if (hScroll.width <= 0) {
            if (attempt < 20) hScroll.postDelayed({ scrollNow(attempt + 1) }, 100)
            return
        }
        val now = System.currentTimeMillis()
        val minsFromStart = ((now - timelineStartMs) / 60_000.0).coerceIn(0.0, (timelineHours * 60).toDouble())
        val nowX = dp((minsFromStart * dpMin).toInt()).toFloat()
        val anchorFraction = 0.38f
        val target = (nowX - hScroll.width * anchorFraction).toInt().coerceAtLeast(0)
        hScroll.scrollTo(target, 0)
    }

    private fun maybeMore(y: Int, sv: ScrollView) {
        val child = sv.getChildAt(0) ?: return
        if (!loadingMore && limit < filteredCount && y >= child.height - sv.height - dp(140)) {
            loadingMore = true; limit += 60; rebuild(false)
            sv.post { sv.scrollTo(sv.scrollX, y); loadingMore = false }
        }
    }

    override fun onResume() {
        super.onResume()
        val now = System.currentTimeMillis()
        if (now - timelineStartMs > 8 * 3600_000L) {
            timelineStartMs = now - 4 * 3600_000L
        }
        val saved = prefs.getSelectedGroups(ContentType.LIVE.name)
        if (saved.isNotEmpty()) IptvRepository.applyGroupFilter(saved)
        val updated = IptvRepository.liveItems.ifEmpty { IptvRepository.rawLive }
        if (updated.size != channels.size || updated.map { it.streamUrl } != channels.map { it.streamUrl }) {
            channels = updated; limit = 60
            if (stage < 2) setStage(stage, false)
            rebuild(false)
            scrollNow()
        } else if (stage < 2) {
            rebuildGroupsPanel()
        }
        if (launchedFullPlayer) {
            launchedFullPlayer = false
            player?.pause(); inlineItem = null; previewView.player = null
            setStage(1, false)
            rebuild(false)
            scrollNow()
        }
        hScroll.removeCallbacks(timeTicker)
        hScroll.post(timeTicker)
        lastEpgVersion = -1
        hScroll.removeCallbacks(epgWaitTicker)
        hScroll.post(epgWaitTicker)
    }

    override fun onPause() {
        super.onPause()
        hScroll.removeCallbacks(timeTicker)
        hScroll.removeCallbacks(epgWaitTicker)
    }

    override fun onStop() { super.onStop(); player?.pause() }
    override fun onDestroy() { player?.release(); player = null; super.onDestroy() }
    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()
}
