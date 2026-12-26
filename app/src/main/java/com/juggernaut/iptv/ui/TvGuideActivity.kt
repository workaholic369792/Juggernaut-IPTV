package com.juggernaut.iptv.ui

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.juggernaut.iptv.data.PrefsManager

object TvGuidePanels {

    fun buildMenuRail(
        act: Context,
        collapsed: Boolean,
        selectedMenu: String,
        onSelect: (String) -> Unit,
        onFocusIn: () -> Unit
    ): View {
        val col = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#111418"))
            setPadding(if (collapsed) 8 else 16, 16, if (collapsed) 8 else 16, 16)
            layoutParams = LinearLayout.LayoutParams(
                if (collapsed) dp(act, 72) else dp(act, 220),
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }

        // Juggernaut Media Center header (replaces tivimate logo)
        val brand = TextView(act).apply {
            text = if (collapsed) "JMC" else "Juggernaut\nMedia Center"
            textSize = if (collapsed) 13f else 18f
            setTextColor(Color.parseColor("#22D3EE"))
            setTypeface(Typeface.create("sans-serif-black", Typeface.BOLD))
            letterSpacing = 0.04f
            setPadding(8, 8, 8, if (collapsed) 28 else 40)
            maxLines = 2
        }
        col.addView(brand)

        val items = listOf(
            "SEARCH" to "🔍  Search",
            "TV" to "📺  TV",
            "SPORTS" to "🏆  Sports",
            "MOVIES" to "🎬  Movies",
            "SHOWS" to "📼  Shows",
            "RECORDINGS" to "⏺  Recordings",
            "MY_LIST" to "🔖  My list"
        )

        items.forEach { (key, label) ->
            val isSelected = key == selectedMenu
            val tv = TextView(act).apply {
                text = if (collapsed) label.substringBefore(" ") else label
                textSize = 16f
                gravity = Gravity.CENTER_VERTICAL
                setTextColor(if (isSelected) Color.BLACK else Color.WHITE)
                setTypeface(null, if (isSelected) Typeface.BOLD else Typeface.NORMAL)
                setPadding(16, 20, 16, 20)
                isFocusable = true
                isFocusableInTouchMode = true
                background = GradientDrawable().apply {
                    cornerRadius = dp(act, 10).toFloat()
                    setColor(if (isSelected) Color.parseColor("#E5E7EB") else Color.TRANSPARENT)
                }
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(act, 4) }
            }
            tv.setOnClickListener { onSelect(key) }
            tv.setOnFocusChangeListener { _, hasFocus ->
                if (hasFocus) {
                    onFocusIn()
                    tv.setBackgroundColor(
                        if (isSelected) Color.parseColor("#E5E7EB") else Color.parseColor("#2A313A")
                    )
                } else {
                    tv.setBackgroundColor(
                        if (isSelected) Color.parseColor("#E5E7EB") else Color.TRANSPARENT
                    )
                }
            }
            col.addView(tv)
        }

        // Spacer to push Settings to bottom
        col.addView(View(act).apply {
            layoutParams = LinearLayout.LayoutParams(1, 0, 1f)
        })

        // Settings at bottom
        val isSettings = selectedMenu == "SETTINGS"
        val settings = TextView(act).apply {
            text = if (collapsed) "⚙" else "⚙  Settings"
            textSize = 16f
            gravity = Gravity.CENTER_VERTICAL
            setTextColor(if (isSettings) Color.BLACK else Color.parseColor("#CBD5E1"))
            setPadding(16, 20, 16, 20)
            isFocusable = true
            isFocusableInTouchMode = true
            background = GradientDrawable().apply {
                cornerRadius = dp(act, 10).toFloat()
                setColor(if (isSettings) Color.parseColor("#E5E7EB") else Color.TRANSPARENT)
            }
        }
        settings.setOnClickListener { onSelect("SETTINGS") }
        settings.setOnFocusChangeListener { _, hasFocus ->
            if (hasFocus) {
                onFocusIn()
                settings.setBackgroundColor(Color.parseColor("#2A313A"))
            } else {
                settings.setBackgroundColor(if (isSettings) Color.parseColor("#E5E7EB") else Color.TRANSPARENT)
            }
        }
        col.addView(settings)

        return col
    }

    fun buildGroupsPanel(
        act: Context,
        portals: List<PrefsManager.SavedPortal>,
        expandedPortalIds: Set<String>,
        activePortalId: String?,
        groupsByPortalId: Map<String, List<String>>,
        selectedGroup: String,
        onPortalClick: (PrefsManager.SavedPortal) -> Unit,
        onGroupClick: (PrefsManager.SavedPortal, String) -> Unit,
        onFocusIn: () -> Unit,
        onEditGroups: (PrefsManager.SavedPortal) -> Unit
    ): View {
        val scroll = ScrollView(act).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            isVerticalScrollBarEnabled = false
            setBackgroundColor(Color.parseColor("#161B22"))
        }

        val col = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(16, 16, 16, 16)
        }

        // In TiviMate the group list has no "All playlists" header when a single playlist is active
        portals.forEach { portal ->
            val isExpanded = expandedPortalIds.contains(portal.id)
            val isActive = portal.id == activePortalId

            if (portals.size > 1) {
                val row = LinearLayout(act).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(8, 12, 8, 12)
                    isFocusable = true
                    isFocusableInTouchMode = true
                    background = GradientDrawable().apply {
                        cornerRadius = dp(act, 10).toFloat()
                        setColor(if (isActive) Color.parseColor("#1E293B") else Color.TRANSPARENT)
                    }
                }

                val nameTv = TextView(act).apply {
                    text = portal.name
                    textSize = 15f
                    setTextColor(if (isActive) Color.parseColor("#60A5FA") else Color.WHITE)
                    setTypeface(null, Typeface.BOLD)
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                }
                val arrowTv = TextView(act).apply {
                    text = if (isExpanded) "⌃" else "⌄"
                    textSize = 18f
                    setTextColor(Color.parseColor("#94A3B8"))
                    setPadding(16, 0, 8, 0)
                }

                row.addView(nameTv)
                row.addView(arrowTv)
                row.setOnClickListener { onPortalClick(portal) }
                row.setOnFocusChangeListener { _, hasFocus ->
                    if (hasFocus) {
                        onFocusIn()
                        row.setBackgroundColor(Color.parseColor("#2A313A"))
                    } else {
                        row.setBackgroundColor(if (isActive) Color.parseColor("#1E293B") else Color.TRANSPARENT)
                    }
                }
                col.addView(row)
            }

            if (portals.size == 1 || isExpanded) {
                val groups = groupsByPortalId[portal.id].orEmpty()
                groups.forEach { group ->
                    val isSelectedGroup = group == selectedGroup && isActive
                    val gRow = TextView(act).apply {
                        text = group
                        textSize = 15f
                        gravity = Gravity.CENTER_VERTICAL
                        setTextColor(if (isSelectedGroup) Color.WHITE else Color.parseColor("#D1D5DB"))
                        setTypeface(null, if (isSelectedGroup) Typeface.BOLD else Typeface.NORMAL)
                        setPadding(16, 14, 16, 14)
                        isFocusable = true
                        isFocusableInTouchMode = true
                        background = GradientDrawable().apply {
                            cornerRadius = dp(act, 10).toFloat()
                            setColor(if (isSelectedGroup) Color.parseColor("#2B323B") else Color.TRANSPARENT)
                        }
                        layoutParams = LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT
                        ).apply { bottomMargin = dp(act, 2) }
                    }
                    gRow.setOnClickListener { onGroupClick(portal, group) }
                    gRow.setOnFocusChangeListener { _, hasFocus ->
                        if (hasFocus) {
                            onFocusIn()
                            gRow.setBackgroundColor(Color.parseColor("#3A414B"))
                            gRow.setTextColor(Color.WHITE)
                        } else {
                            gRow.setBackgroundColor(
                                if (isSelectedGroup) Color.parseColor("#2B323B") else Color.TRANSPARENT
                            )
                            gRow.setTextColor(
                                if (isSelectedGroup) Color.WHITE else Color.parseColor("#D1D5DB")
                            )
                        }
                    }
                    col.addView(gRow)
                }
            }
        }

        scroll.addView(col)
        return scroll
    }

    private fun dp(act: Context, v: Int): Int = (v * act.resources.displayMetrics.density).toInt()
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
    }

    override fun onPause() {
        super.onPause()
        hScroll.removeCallbacks(timeTicker)
    }

    override fun onStop() { super.onStop(); player?.pause() }
    override fun onDestroy() { player?.release(); player = null; super.onDestroy() }
    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()
}
