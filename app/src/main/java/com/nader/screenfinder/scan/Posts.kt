package com.nader.screenfinder.scan

import android.graphics.Bitmap
import com.nader.screenfinder.data.UserRule
import kotlin.math.abs

object Posts {
    data class Read(val text: String, val blocks: List<Ocr.Block>, val height: Int, val cuts: List<Int>)
    data class Region(val start: Int, val end: Int, val text: String)
    data class Match(val category: String, val source: String?, val other: String?)
    private val story = Regex("create\\s+story|your story|recipe\\s+in\\s+caption|yummy food recipes|comment.{0,20}for the recipe|יצירת סטורי", RegexOption.IGNORE_CASE)
    private val tray = Regex("""(?i)create\s+(?:a\s+)?story|your\s+story|יצירת סטורי|הסטורי שלך|إنشاء قصة|قصتك|(?:reels|ريلز|רילס)\s+(?:and short videos|see all|הצג הכל)""")
    private val composer = Regex("""(?i)what.?s on your mind|על מה את. חושב|بم تفكر""")
    private val sponsor = Regex("""(?i)\bsponsored\b|ממומן|إعلان ممول""")
    private val header = Regex("(?i)(?:\\d+\\s*(?:h|m|d|hr|שעות|דקות)\\b|·\\s*follow\\b|עקוב|פורסם לפני)")
    private val footer = Regex("(?i)like\\s+comment|comments?\\s+\\d+|share\\b|שיתוף|תגובות")
    private val recommendation = Regex("(?i)discover more groups|members\\s*[·•-]?\\s*\\d+\\+? posts|suggested for you")
    private val feed = Regex("(?i)facebook|instagram|פייסבוק|create story|suggested for you")

    // A feed needs its original block positions to separate adjacent posts.
    fun skipImage(norm:String?,secondary:String?):Boolean =
        secondary==null && norm!=null && norm.length>=250 && norm.count { it in 'a'..'z' || it in 'A'..'Z' }>=180

    fun reusable(app: String?, text: String, secondary: String?): Boolean =
        secondary == null && (text.isEmpty() || (text.length >= 250 &&
            !feed.containsMatchIn(app.orEmpty() + "\n" + text) &&
            !story.containsMatchIn(text) && !header.containsMatchIn(text) && !footer.containsMatchIn(text)))

    // Sample thin neutral dividers across the feed, never modifying the source.
    fun cuts(bmp: Bitmap, app: String?, text: String): List<Int> {
        if (!feed.containsMatchIn(app.orEmpty() + "\n" + text) && !story.containsMatchIn(text)) return emptyList()
        val h = bmp.height
        val strip = Bitmap.createScaledBitmap(bmp, 13, h, false)
        val pixels = IntArray(h*13)
        try { strip.getPixels(pixels,0,13,0,0,13,h) }
        finally { if (strip !== bmp) strip.recycle() }
        val rows = ArrayList<Int>()
        var run = -1
        for (y in 0 until h) {
            var level = -1
            var good = true
            for (i in 1..13) {
                val rgb = pixels[y*13+i-1]
                val r = rgb shr 16 and 255
                val g = rgb shr 8 and 255
                val b = rgb and 255
                if (abs(r-g)>12 || abs(g-b)>12 || r !in 105..231 || (level >= 0 && abs(r-level)>10)) {
                    good = false
                    break
                }
                level = r
            }
            if (good && run < 0) run = y
            if (!good && run >= 0) {
                if (y-run <= h/40 && y in h/10..(h*94/100)) rows.add((run+y)/2)
                run = -1
            }
        }
        return rows.fold(mutableListOf<Int>()) { acc, y ->
            if (acc.isEmpty() || y-acc.last() >= h/12) acc.add(y)
            acc
        }.take(7)
    }

    fun regions(read: Read): List<Region> {
        val h = read.height.coerceAtLeast(1)
        val blocks = read.blocks.sortedBy { it.top }
        val cuts = read.cuts.toMutableList()
        for (b in blocks) {
            val y = b.top
            if (y in h/3..(h*87/100) && header.containsMatchIn(b.text) &&
                cuts.none { abs(it-y) < h/9 } &&
                (blocks.any { it.bottom in (y-h/7)..y && footer.containsMatchIn(it.text) } ||
                    blocks.any { it.bottom < y-h/6 && header.containsMatchIn(it.text) })) {
                cuts.add(y-h/40)
            }
        }
        // Cards side by side between two dividers are not independent posts.
        // Locate the bottom of the tray, including when OCR split its caption.
        val upper = blocks.filter { it.top < h*0.53 }
        val trayMark = upper.firstOrNull { tray.containsMatchIn(it.text) }
            ?: upper.zipWithNext().firstOrNull { (x,y) ->
                y.top - x.bottom < h/18 && tray.containsMatchIn(x.text+" "+y.text)
            }?.second
        val prompt = upper.firstOrNull { it.top < h/4 && composer.containsMatchIn(it.text) }
        val trayEnd = when {
            trayMark != null -> cuts.filter { it >= trayMark.bottom-h/100 && it < h*0.63 &&
                it-trayMark.bottom < h*0.22 }.minOrNull()
                ?: (trayMark.bottom + h/45).coerceAtMost(h*59/100)
            prompt != null -> cuts.filter { it > prompt.bottom && it < h*0.6 }.sorted()
                .zipWithNext().firstOrNull { (x,y) -> x-prompt.bottom < h*0.1 && y-x in h/7..h/3 }?.second
            else -> null
        }
        if (trayEnd!=null) {
            cuts.add(trayEnd)
            blocks.firstOrNull { it.top>h*0.72 && sponsor.containsMatchIn(it.text) }?.let { ad ->
                if (cuts.none { it in (h*0.62).toInt()..ad.top }) {
                    val last = blocks.lastOrNull { it.bottom < ad.top && footer.containsMatchIn(it.text) }
                    cuts.add(last?.bottom ?: (ad.top-h/20))
                }
            }
        }
        val bounds = (listOf(0,h) + cuts).distinct().sorted()
        val items = bounds.zipWithNext().mapNotNull { (a,b) ->
            if (trayEnd!=null && b<=trayEnd) return@mapNotNull null
            val subset = blocks.filter { (it.top+it.bottom)/2 in a until b }
            val content = subset.joinToString("\n") { it.text }
            val center = h/2 in a until b
            if (!center && b==h && sponsor.containsMatchIn(content) && !footer.containsMatchIn(content))
                return@mapNotNull null
            val big = b-a >= h*0.42
            val complete = (a>0 && b<h && b-a >= h*0.105) ||
                (header.containsMatchIn(content) && footer.containsMatchIn(content))
            if (!(center || big || complete)) return@mapNotNull null
            if (a==0 && b<=h/2 && story.containsMatchIn(content)) return@mapNotNull null
            if (recommendation.containsMatchIn(content) && content.contains("join",true) &&
                content.contains("remove",true)) return@mapNotNull null
            val keep = subset.filter {
                val mid = (it.top+it.bottom)/2
                complete || (mid in h*7/100..h*92/100 && !(a==0 && b==h && feed.containsMatchIn(read.text) && (mid < h*20/100 || mid > h*82/100)) &&
                    !(a==0 && mid < h*31/100 && story.containsMatchIn(read.text.take(420))))
            }
            val central = if (a==0 && b==h && feed.containsMatchIn(read.text))
                Focus.analyze(1,h,keep).focusText else ""
            Region(a,b,if (central.length>25) central else keep.joinToString("\n") { it.text })
        }
        return items.sortedByDescending { (it.end-it.start) +
            (if (h/2 in it.start until it.end) h/3 else 0) }.take(2)
    }

    fun focused(read: Read, parts: List<Region>, app: String?): Boolean =
        read.cuts.isNotEmpty() || feed.containsMatchIn(app.orEmpty()+"\n"+read.text) ||
            parts.any { it.start>0 || it.end<read.height } || tray.containsMatchIn(read.text)

    fun searchable(read: Read, parts: List<Region>, app: String?): String =
        if (focused(read,parts,app)) parts.joinToString("\n") { it.text }.trim() else read.text

    fun classify(app: String?, regions: List<Region>, rules: List<UserRule>): Match {
        val all = regions.map { Categorizer.categorize(app,it.text,emptyList(),rules) }
        val hits = all.filter { it.first != "לא מסווג" }.distinctBy { it.first }
        val first = hits.firstOrNull()
        return Match(first?.first ?: "לא מסווג", first?.second ?: all.firstOrNull()?.second, hits.getOrNull(1)?.first)
    }
}
