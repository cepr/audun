package com.audun.solar.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Build
import android.view.MotionEvent
import android.view.View
import com.audun.solar.R
import com.audun.solar.history.DayHistory
import com.audun.solar.history.HistoryDb
import com.audun.solar.model.PlantState
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * The whole dashboard, drawn on one Canvas so it scales to any screen
 * (1280x800 tablet in landscape, phone in portrait) and stays cheap on old hardware.
 */
class DashboardView(context: Context) : View(context) {

    var state: PlantState = PlantState()
        set(value) {
            field = value
            invalidate()
        }

    /** Latitude and longitude of the installation in degrees, for the sunrise time; null when not set. */
    var location: Pair<Double, Double>? = null
        set(value) {
            field = value
            invalidate()
        }

    /** True while the moon stands in for the solar inputs (see [Sun.asleep]). */
    private var asleep = false

    /** True while the History page is shown instead of the live dashboard. */
    var showHistory = false
        private set

    /** Local midnight of the day the History page shows. */
    var historyDayMs = HistoryDb.dayStartMs(System.currentTimeMillis())
        private set

    /** Data for [historyDayMs]; the activity loads it when [onHistoryRequest] fires. */
    var history: DayHistory? = null
        set(value) {
            field = value
            invalidate()
        }
    var onHistoryRequest: ((dayStartMs: Long) -> Unit)? = null

    private val liveTab = RectF()
    private val historyTab = RectF()
    private val prevDay = RectF()
    private val nextDay = RectF()
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeJoin = Paint.Join.ROUND }
    private val path = Path()
    private val dayFormat = SimpleDateFormat("EEEE d MMMM", Locale.getDefault())
    var lastTouchMs = 0L
        private set
    private var lastHistoryLoadMs = 0L

    private fun str(id: Int, vararg args: Any): String = resources.getString(id, *args)

    /** Called when the water heater card is tapped. */
    var onHeaterTap: (() -> Unit)? = null
    private val heaterRect = RectF()

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val text = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()
    private val clock = SimpleDateFormat("HH:mm", Locale.US)
    private val light = Typeface.create("sans-serif-light", Typeface.NORMAL)
    private val regular = Typeface.create("sans-serif", Typeface.NORMAL)
    private val medium = Typeface.create("sans-serif-medium", Typeface.NORMAL)

    /** Repaint once a second so ages and the clock stay current between polls. */
    private val tick = object : Runnable {
        override fun run() {
            val now = System.currentTimeMillis()
            if (showHistory) {
                // A wall display should drift back to the live view when left alone.
                if (now - lastTouchMs > HISTORY_IDLE_MS) openLive()
                else if (now - lastHistoryLoadMs > 60_000) requestHistory()
            }
            invalidate()
            postDelayed(this, 1000)
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        post(tick)
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(tick)
        super.onDetachedFromWindow()
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (e.action != MotionEvent.ACTION_UP) return true
        lastTouchMs = System.currentTimeMillis()
        val today = HistoryDb.dayStartMs(lastTouchMs)
        when {
            historyTab.contains(e.x, e.y) -> if (!showHistory) {
                showHistory = true
                showDay(today)
            }
            liveTab.contains(e.x, e.y) -> openLive()
            showHistory && prevDay.contains(e.x, e.y) -> showDay(HistoryDb.shiftDay(historyDayMs, -1))
            showHistory && nextDay.contains(e.x, e.y) -> if (historyDayMs < today) showDay(HistoryDb.shiftDay(historyDayMs, 1))
            !showHistory && heaterRect.contains(e.x, e.y) -> onHeaterTap?.invoke()
        }
        invalidate()
        return true
    }

    private fun openLive() {
        showHistory = false
        invalidate()
    }

    private fun showDay(dayStartMs: Long) {
        historyDayMs = dayStartMs
        history = null
        requestHistory()
    }

    private fun requestHistory() {
        lastHistoryLoadMs = System.currentTimeMillis()
        onHistoryRequest?.invoke(historyDayMs)
    }

    override fun onDraw(c: Canvas) {
        c.drawColor(BG)
        val now = System.currentTimeMillis()
        val margin = Math.min(width, height) * 0.03f
        // Burn-in protection: nudge everything inside the outer margin.
        val (shiftX, shiftY) = WallDisplay.shift(now, margin * 0.3f)
        c.save()
        c.translate(shiftX, shiftY)
        drawContent(c, now, margin)
        c.restore()
        // Night: darken the picture on top of the lowered backlight.
        if (WallDisplay.isDimmed(now, lastTouchMs)) c.drawColor(NIGHT_VEIL)
    }

    private fun drawContent(c: Canvas, now: Long, margin: Float) {
        // System bars are hidden, so only a camera cutout (phones) needs avoiding.
        var cutL = 0; var cutT = 0; var cutR = 0; var cutB = 0
        if (Build.VERSION.SDK_INT >= 28) {
            rootWindowInsets?.displayCutout?.let {
                cutL = it.safeInsetLeft; cutT = it.safeInsetTop; cutR = it.safeInsetRight; cutB = it.safeInsetBottom
            }
        }
        val left = cutL + margin
        val top = cutT + margin
        val right = width - cutR - margin
        val bottom = height - cutB - margin
        val w = right - left
        val h = bottom - top
        if (w <= 0 || h <= 0) return
        val landscape = w > h
        val gap = margin * 0.7f

        val headerH = h * (if (landscape) 0.08f else 0.05f)
        val footerH = h * (if (landscape) 0.06f else 0.035f)
        drawHeader(c, left, top, right, headerH, now)
        drawFooter(c, left, bottom - footerH, right, bottom, now)

        val bodyTop = top + headerH + gap
        val bodyBottom = bottom - footerH - gap
        val bodyH = bodyBottom - bodyTop

        if (showHistory) {
            drawHistory(c, left, bodyTop, right, bodyBottom, gap, landscape, now)
            return
        }

        val battery = state.freshBattery(now)
        val meter = state.freshMeter(now)
        val inverter = state.freshInverter(now)
        val heater = state.freshHeater(now)
        val house = state.houseW(now)

        // --- four headline tiles ---
        val cols = if (landscape) 4 else 2
        val rows = 4 / cols
        val tilesH = bodyH * (if (landscape) 0.5f else 0.52f)
        val tileW = (w - gap * (cols - 1)) / cols
        val tileH = (tilesH - gap * (rows - 1)) / rows
        fun tileRect(i: Int): RectF {
            val x = left + (i % cols) * (tileW + gap)
            val y = bodyTop + (i / cols) * (tileH + gap)
            return RectF(x, y, x + tileW, y + tileH)
        }

        val solarSub = when {
            battery == null -> null
            !state.inverterConfigured -> str(R.string.solar_battery_only)
            inverter == null -> str(R.string.solar_inverter_off, Format.power(battery.solarW))
            else -> str(R.string.solar_split, Format.power(battery.solarW), Format.power(Math.round(inverter.dcW).toInt()))
        }
        drawTile(c, tileRect(0), str(R.string.solar), state.solarW(now)?.let { Format.power(it) }, SOLAR, solarSub)

        val batSub = when {
            battery == null -> null
            battery.chargeW > 0 -> str(R.string.charging, Format.power(battery.chargeW))
            battery.dischargeW > 0 -> str(R.string.discharging, Format.power(battery.dischargeW)) +
                (battery.remainMin?.let { str(R.string.time_left, Format.duration(it)) } ?: "")
            else -> str(R.string.idle)
        }
        val batRect = tileRect(1)
        drawTile(c, batRect, str(R.string.battery), battery?.let { "${it.socPct} %" }, BATTERY, batSub)
        if (battery != null) drawSocBar(c, batRect, battery.socPct, battery.minSocPct)

        val houseSub = if (house != null && meter != null && house > 0) {
            val own = ((house - Math.max(meter.gridW, 0)) * 100f / house).toInt().coerceIn(0, 100)
            str(R.string.self_supplied_pct, own)
        } else null
        drawTile(c, tileRect(2), str(R.string.house), house?.let { Format.power(it) }, HOUSE, houseSub)

        val exporting = meter != null && meter.gridW < 0
        drawTile(c, tileRect(3), str(R.string.grid), meter?.let { Format.power(it.gridW) }, if (exporting) EXPORT else IMPORT,
            meter?.let { str(if (it.gridW < 0) R.string.exporting else if (it.gridW > 0) R.string.importing else R.string.balanced) })

        // --- detail panels: solar inputs, battery unit, water heater ---
        val panelsTop = bodyTop + tilesH + gap
        val panels = Array(3) { RectF() }
        if (landscape) {
            val weights = floatArrayOf(1.25f, 1.25f, 0.8f)
            val unit = (w - gap * 2) / weights.sum()
            var x = left
            for (i in 0..2) {
                panels[i].set(x, panelsTop, x + unit * weights[i], bodyBottom)
                x += unit * weights[i] + gap
            }
        } else {
            val weights = floatArrayOf(1.3f, 1.3f, 0.8f)
            val unit = (bodyBottom - panelsTop - gap * 2) / weights.sum()
            var y = panelsTop
            for (i in 0..2) {
                panels[i].set(left, y, right, y + unit * weights[i])
                y += unit * weights[i] + gap
            }
        }
        fun panelRect(i: Int) = panels[i]
        // Every panel keeps its row, so the layout does not jump when a device stops answering
        // (the micro inverter powers down without sun). A missing reading shows as "—".
        val inputs = ArrayList<Pair<String, Int?>>()
        for (i in 0 until Math.max(BATTERY_INPUTS, battery?.pvW?.size ?: 0)) {
            inputs += "PV ${i + 1}" to battery?.pvW?.getOrNull(i)
        }
        for (i in 0 until Math.max(INVERTER_INPUTS, inverter?.inputs?.size ?: 0)) {
            inputs += "MI ${i + 1}" to inverter?.inputs?.getOrNull(i)?.let { Math.round(it.watts).toInt() }
        }
        val today = location?.let { Sun.today(now, it.first, it.second) }
        asleep = Sun.asleep(asleep, battery?.let { inputs.sumOf { input -> input.second ?: 0 } }, now, today)
        if (asleep) drawNight(c, panelRect(0), location?.let { Sun.nextSunrise(now, it.first, it.second) })
        else drawSolarInputs(c, panelRect(0), inputs)
        val rows2 = ArrayList<Pair<String, String>>()
        if (battery != null) {
            rows2 += str(R.string.to_house) to Format.power(battery.toHomeW)
            rows2 += str(R.string.from_grid) to Format.power(battery.fromGridW)
            rows2 += str(R.string.reserve) to String.format(Locale.getDefault(), "%.0f %%", battery.minSocPct)
            battery.packs.firstOrNull()?.let {
                rows2 += str(R.string.pack_voltage) to String.format(Locale.getDefault(), "%.1f V", it.voltage)
                rows2 += str(R.string.pack_temperature) to String.format(Locale.getDefault(), "%.0f °C", it.tempC)
            }
            rows2 += str(R.string.unit_temperature) to String.format(Locale.getDefault(), "%.0f °C", battery.unitTempC)
            if (battery.fault) rows2 += str(R.string.fault) to str(R.string.fault_reported)
        }
        drawRows(c, panelRect(1), str(R.string.battery_unit), rows2, battery?.fault == true)

        heaterRect.set(panelRect(2))
        val target = state.heaterTarget
        drawTile(
            c, heaterRect, str(R.string.water_heater),
            heater?.let { str(if (it.on) R.string.on else R.string.off) },
            if (heater?.on == true) IMPORT else MUTED,
            when {
                !state.heaterConfigured -> str(R.string.not_set_up)
                heater == null -> str(R.string.no_answer)
                target != null -> str(if (target) R.string.switching_on else R.string.switching_off)
                else -> str(if (heater.on) R.string.tap_to_switch_off else R.string.tap_to_switch_on)
            },
        )
    }

    private fun drawHeader(c: Canvas, l: Float, t: Float, r: Float, h: Float, now: Long) {
        text.typeface = medium
        text.textSize = h * 0.62f
        text.color = FG
        text.textAlign = Paint.Align.LEFT
        c.drawText("Audun", l, t + h * 0.75f, text)
        var x = l + text.measureText("Audun") + h * 0.9f
        text.textSize = h * 0.44f
        fun tab(name: String, active: Boolean, hit: RectF) {
            text.typeface = if (active) medium else regular
            text.color = if (active) FG else MUTED
            val tw = text.measureText(name)
            c.drawText(name, x, t + h * 0.72f, text)
            if (active) {
                fill.color = SOLAR
                c.drawRect(x, t + h * 0.9f, x + tw, t + h * 0.96f, fill)
            }
            // generous touch target around the word
            hit.set(x - h * 0.4f, t - h * 0.5f, x + tw + h * 0.4f, t + h * 1.4f)
            x += tw + h * 0.8f
        }
        tab(str(R.string.tab_live), !showHistory, liveTab)
        tab(str(R.string.tab_history), showHistory, historyTab)
        // Nothing answering at all usually means the tablet lost the WiFi.
        if (!state.searching && state.freshBattery(now) == null && state.freshMeter(now) == null &&
            (state.batteryIp != null || state.meterIp != null)
        ) {
            text.typeface = medium
            text.color = IMPORT
            val notice = str(R.string.notice_offline)
            if (x + text.measureText(notice) < r - h * 3.5f) c.drawText(notice, x + h * 0.3f, t + h * 0.72f, text)
        }
        text.textSize = h * 0.62f
        text.color = FG
        text.typeface = light
        text.textAlign = Paint.Align.RIGHT
        c.drawText(clock.format(Date(now)), r, t + h * 0.75f, text)
    }

    private fun drawFooter(c: Canvas, l: Float, t: Float, r: Float, b: Float, now: Long) {
        val h = b - t
        text.typeface = regular
        text.textSize = h * 0.5f
        text.textAlign = Paint.Align.LEFT
        val base = t + h * 0.68f
        var x = l
        /** [known] = the app knows where the device is; [sleeps] = going quiet is normal for it. */
        fun item(name: String, atMs: Long?, known: Boolean, sleeps: Boolean = false) {
            val fresh = atMs != null && now - atMs < PlantState.STALE_MS
            fill.color = if (fresh) BATTERY else if (known && !sleeps) IMPORT else DIM
            val dot = h * 0.16f
            c.drawCircle(x + dot, t + h * 0.5f, dot, fill)
            x += dot * 3.2f
            val label = name + " · " + when {
                fresh -> Format.age(resources, now - atMs!!)
                sleeps && known -> str(R.string.device_off)
                atMs != null -> Format.age(resources, now - atMs)
                state.searching -> str(R.string.searching)
                known -> str(R.string.no_answer)
                else -> str(R.string.not_set_up)
            }
            text.color = if (fresh || !known || sleeps) MUTED else FG
            c.drawText(label, x, base, text)
            x += text.measureText(label) + h * 0.9f
        }
        item(str(R.string.dev_battery), state.battery?.atMs, state.batteryIp != null || state.searching)
        item(str(R.string.dev_meter), state.meter?.atMs, state.meterIp != null || state.searching)
        item(str(R.string.dev_inverter), state.inverter?.atMs, state.inverterConfigured, sleeps = true)
        item(str(R.string.dev_heater), state.heater?.atMs, state.heaterConfigured)
    }

    private fun drawCard(c: Canvas, r: RectF) {
        fill.color = CARD
        val radius = Math.min(r.width(), r.height()) * 0.08f
        c.drawRoundRect(r, radius, radius, fill)
    }

    private fun drawLabel(c: Canvas, r: RectF, label: String, color: Int): Float {
        val pad = Math.min(r.width(), r.height()) * 0.11f
        text.typeface = medium
        text.textSize = Math.min(r.height() * 0.11f, r.width() * 0.075f)
        text.color = color
        text.textAlign = Paint.Align.LEFT
        c.drawText(label, r.left + pad, r.top + pad + text.textSize * 0.8f, text)
        return pad
    }

    private fun drawTile(c: Canvas, r: RectF, label: String, value: String?, color: Int, sub: String?) {
        drawCard(c, r)
        val pad = drawLabel(c, r, label, if (value != null) color else DIM)
        // headline value, shrunk if needed to fit the tile
        text.typeface = light
        text.color = if (value != null) FG else DIM
        text.textSize = Math.min(r.height() * 0.36f, r.width() * 0.24f)
        val v = value ?: "—"
        val maxW = r.width() - 2 * pad
        val vw = text.measureText(v)
        if (vw > maxW) text.textSize *= maxW / vw
        c.drawText(v, r.left + pad, r.top + r.height() * 0.62f, text)
        if (sub != null) {
            text.typeface = regular
            text.color = MUTED
            text.textSize = Math.min(r.height() * 0.1f, r.width() * 0.068f)
            val sw = text.measureText(sub)
            if (sw > maxW) text.textSize *= maxW / sw
            c.drawText(sub, r.left + pad, r.top + r.height() * 0.8f, text)
        }
    }

    /** Thin charge bar along the bottom of the battery tile, with a tick at the reserve level. */
    private fun drawSocBar(c: Canvas, r: RectF, socPct: Int, minSocPct: Double) {
        val pad = Math.min(r.width(), r.height()) * 0.11f
        val barH = r.height() * 0.035f
        val l = r.left + pad
        val w = r.width() - 2 * pad
        val t = r.bottom - pad * 0.75f - barH
        fill.color = TRACK
        rect.set(l, t, l + w, t + barH)
        c.drawRoundRect(rect, barH / 2, barH / 2, fill)
        fill.color = if (socPct <= minSocPct) IMPORT else BATTERY
        rect.set(l, t, l + w * socPct.coerceIn(0, 100) / 100f, t + barH)
        c.drawRoundRect(rect, barH / 2, barH / 2, fill)
        fill.color = FG
        val x = l + w * (minSocPct.toFloat() / 100f)
        c.drawRect(x - 1f, t - barH * 0.6f, x + 1f, t + barH * 1.6f, fill)
    }

    /** One row per panel input; a null power means no fresh reading for it. */
    private fun drawSolarInputs(c: Canvas, r: RectF, pv: List<Pair<String, Int?>>) {
        drawCard(c, r)
        val anyReading = pv.any { it.second != null }
        val pad = drawLabel(c, r, str(R.string.solar_inputs), if (anyReading) SOLAR else DIM)
        if (pv.isEmpty()) return
        val top = r.top + pad + r.height() * 0.2f
        val bottom = r.bottom - pad
        val rowH = (bottom - top) / pv.size
        // Common scale so all the inputs compare; at least 100 W so noise at dawn stays small.
        val scale = Math.max(100, pv.maxOf { it.second ?: 0 }).toFloat()
        text.typeface = regular
        text.textSize = Math.min(rowH * 0.5f, r.width() * 0.05f)
        val nameW = text.measureText("PV 0  ")
        val valueW = text.measureText("0000 W ")
        val barL = r.left + pad + nameW
        val barR = r.right - pad - valueW
        for ((i, input) in pv.withIndex()) {
            val wv = input.second
            val cy = top + rowH * (i + 0.5f)
            val base = cy + text.textSize * 0.35f
            text.color = MUTED
            text.textAlign = Paint.Align.LEFT
            c.drawText(input.first, r.left + pad, base, text)
            text.color = if (wv != null) FG else DIM
            text.textAlign = Paint.Align.RIGHT
            c.drawText(if (wv != null) "$wv W" else "—", r.right - pad, base, text)
            val bh = rowH * 0.28f
            fill.color = TRACK
            rect.set(barL, cy - bh / 2, barR, cy + bh / 2)
            c.drawRoundRect(rect, bh / 2, bh / 2, fill)
            if (wv != null && wv > 0) {
                fill.color = SOLAR
                rect.set(barL, cy - bh / 2, barL + Math.max(bh, (barR - barL) * wv / scale), cy + bh / 2)
                c.drawRoundRect(rect, bh / 2, bh / 2, fill)
            }
        }
    }

    /** Shown instead of the solar inputs once the panels stop for the day: a moon and the next sunrise. */
    private fun drawNight(c: Canvas, r: RectF, sunriseMs: Long?) {
        drawCard(c, r)
        val pad = drawLabel(c, r, str(R.string.solar_inputs), DIM)
        val top = r.top + pad + r.height() * 0.14f
        val cy = (top + r.bottom - pad) / 2
        val radius = Math.min((r.bottom - pad - top) * 0.36f, r.width() * 0.15f)
        // Alone, the moon sits in the middle; with a sunrise time it moves left to make room.
        val cx = if (sunriseMs != null) r.left + r.width() * 0.27f else r.centerX()
        fill.color = MOON
        c.drawCircle(cx, cy, radius, fill)
        // A second disc in the card colour bites the crescent out.
        fill.color = CARD
        c.drawCircle(cx + radius * 0.42f, cy - radius * 0.22f, radius * 0.86f, fill)
        fill.color = MUTED
        for ((dx, dy, size) in STARS) c.drawCircle(cx + dx * radius, cy + dy * radius, size * radius, fill)
        if (sunriseMs == null) return
        val x = r.left + r.width() * 0.5f
        val maxW = r.right - pad - x
        text.textAlign = Paint.Align.LEFT
        text.typeface = regular
        text.color = MUTED
        text.textSize = Math.min(r.height() * 0.1f, r.width() * 0.068f)
        val caption = str(R.string.sunrise)
        val cw = text.measureText(caption)
        if (cw > maxW) text.textSize *= maxW / cw
        c.drawText(caption, x, cy - radius * 0.55f, text)
        text.typeface = light
        text.color = FG
        text.textSize = Math.min(r.height() * 0.3f, r.width() * 0.17f)
        val time = clock.format(Date(sunriseMs))
        val tw = text.measureText(time)
        if (tw > maxW) text.textSize *= maxW / tw
        c.drawText(time, x, cy + radius * 0.75f, text)
    }

    private fun drawRows(c: Canvas, r: RectF, label: String, rows: List<Pair<String, String>>, alert: Boolean) {
        drawCard(c, r)
        val pad = drawLabel(c, r, label, if (rows.isEmpty()) DIM else if (alert) IMPORT else BATTERY)
        if (rows.isEmpty()) return
        val top = r.top + pad + r.height() * 0.2f
        val rowH = (r.bottom - pad - top) / rows.size
        text.typeface = regular
        text.textSize = Math.min(rowH * 0.62f, r.width() * 0.05f)
        for ((i, row) in rows.withIndex()) {
            val base = top + rowH * (i + 0.5f) + text.textSize * 0.35f
            text.color = MUTED
            text.textAlign = Paint.Align.LEFT
            c.drawText(row.first, r.left + pad, base, text)
            text.color = FG
            text.textAlign = Paint.Align.RIGHT
            c.drawText(row.second, r.right - pad, base, text)
        }
    }

    // ---------------------------------------------------------------- history page

    private fun drawHistory(c: Canvas, left: Float, top: Float, right: Float, bottom: Float, gap: Float, landscape: Boolean, now: Long) {
        val h = bottom - top
        val w = right - left
        val data = history?.takeIf { it.dayStartMs == historyDayMs }

        // day selector:  ‹  Sunday 20 December  ›
        val navH = h * (if (landscape) 0.09f else 0.05f)
        val isToday = historyDayMs >= HistoryDb.dayStartMs(now)
        text.typeface = regular
        text.textSize = navH * 0.62f
        text.textAlign = Paint.Align.LEFT
        val base = top + navH * 0.72f
        val arrowW = navH * 1.3f
        text.color = FG
        c.drawText("‹", left + arrowW * 0.3f, base, text)
        prevDay.set(left - gap, top - gap, left + arrowW, top + navH + gap)
        val label = (if (isToday) str(R.string.today_prefix) else "") + dayFormat.format(Date(historyDayMs)).replaceFirstChar { it.uppercase() }
        c.drawText(label, left + arrowW, base, text)
        val nextX = left + arrowW + text.measureText(label) + arrowW * 0.3f
        text.color = if (isToday) DIM else FG
        c.drawText("›", nextX, base, text)
        nextDay.set(nextX - arrowW * 0.3f, top - gap, nextX + arrowW, top + navH + gap)

        // totals
        val tilesTop = top + navH + gap
        val cols = if (landscape) 5 else 3
        val rows = if (landscape) 1 else 2
        val tilesH = h * (if (landscape) 0.24f else 0.26f)
        val tileW = (w - gap * (cols - 1)) / cols
        val tileH = (tilesH - gap * (rows - 1)) / rows
        fun tileRect(i: Int): RectF {
            val x = left + (i % cols) * (tileW + gap)
            val y = tilesTop + (i / cols) * (tileH + gap)
            return RectF(x, y, x + tileW, y + tileH)
        }
        val has = data != null && data.t.isNotEmpty()
        drawTile(c, tileRect(0), str(R.string.solar), if (has) Format.energy(data!!.solarWh) else null, SOLAR, null)
        drawTile(c, tileRect(1), str(R.string.house), if (has) Format.energy(data!!.houseWh) else null, HOUSE, null)
        drawTile(c, tileRect(2), str(R.string.imported), if (has) Format.energy(data!!.importWh) else null, IMPORT, null)
        drawTile(c, tileRect(3), str(R.string.exported), if (has) Format.energy(data!!.exportWh) else null, EXPORT, null)
        val self = if (has && data!!.houseWh > 0) ((1 - data.importWh / data.houseWh) * 100).toInt().coerceIn(0, 100) else null
        drawTile(c, tileRect(4), str(R.string.self_supplied), self?.let { "$it %" }, BATTERY, null)

        // charts
        val chartsTop = tilesTop + tilesH + gap
        val powerH = (bottom - chartsTop - gap) * 0.66f
        val power = RectF(left, chartsTop, right, chartsTop + powerH)
        val soc = RectF(left, power.bottom + gap, right, bottom)
        if (!has) {
            drawCard(c, power)
            drawCard(c, soc)
            text.typeface = regular
            text.color = MUTED
            text.textSize = navH * 0.5f
            text.textAlign = Paint.Align.CENTER
            c.drawText(str(if (data == null) R.string.loading else R.string.no_data), power.centerX(), power.centerY(), text)
            return
        }
        val d = data!!
        var lo = 0f
        var hi = 500f
        for (i in d.t.indices) {
            hi = Math.max(hi, Math.max(d.solar[i], Math.max(d.house[i], d.grid[i])))
            lo = Math.min(lo, d.grid[i])
        }
        val step = niceStep(hi - lo)
        hi = Math.ceil((hi / step).toDouble()).toFloat() * step
        lo = Math.floor((lo / step).toDouble()).toFloat() * step
        drawChart(
            c, power, str(R.string.power), lo, hi, step, { Format.power(it.toInt()).let { p -> if (it < 0) "-$p" else p } }, d.t,
            listOf(Series(str(R.string.legend_solar), d.solar, SOLAR, true), Series(str(R.string.legend_house), d.house, HOUSE, false), Series(str(R.string.legend_grid), d.grid, IMPORT, false)),
        )
        drawChart(c, soc, str(R.string.battery), 0f, 100f, 50f, { "${it.toInt()} %" }, d.t, listOf(Series(str(R.string.legend_charge), d.soc, BATTERY, true)))
    }

    private class Series(val name: String, val values: FloatArray, val color: Int, val filled: Boolean)

    /** A step that splits [range] into at most five gridlines: 100, 200, 500, 1000 … */
    private fun niceStep(range: Float): Float {
        var step = 100f
        val mult = floatArrayOf(2f, 2.5f, 2f)
        var i = 0
        while (range / step > 5) step *= mult[i++ % 3]
        return step
    }

    private fun drawChart(
        c: Canvas, r: RectF, label: String, lo: Float, hi: Float, step: Float,
        yLabel: (Float) -> String, t: IntArray, series: List<Series>,
    ) {
        drawCard(c, r)
        // Sizes follow the card's width, not its height, so stacked charts share text size and time axis.
        val labelSize = Math.min(Math.max(r.width() * 0.0145f, Math.min(r.width(), r.height()) * 0.03f), r.height() * 0.16f)
        val pad = labelSize * 1.1f
        text.typeface = medium
        text.textSize = labelSize
        text.color = series[0].color
        text.textAlign = Paint.Align.LEFT
        c.drawText(label, r.left + pad, r.top + pad + labelSize * 0.8f, text)

        // legend, right-aligned on the label row
        text.typeface = regular
        var lx = r.right - pad
        if (series.size > 1) for (s in series.reversed()) {
            text.color = MUTED
            text.textAlign = Paint.Align.RIGHT
            c.drawText(s.name, lx, r.top + pad + labelSize * 0.8f, text)
            lx -= text.measureText(s.name) + labelSize * 0.5f
            fill.color = s.color
            c.drawCircle(lx, r.top + pad + labelSize * 0.5f, labelSize * 0.28f, fill)
            lx -= labelSize * 1.2f
        }

        val axisSize = labelSize * 0.8f
        text.textSize = axisSize
        val plotL = r.left + pad + text.measureText("-0,00 kW ")
        val plotR = r.right - pad
        val plotT = r.top + pad + labelSize * 1.9f
        val plotB = r.bottom - pad - axisSize * 1.3f
        if (plotB <= plotT || plotR <= plotL) return
        fun x(sec: Int) = plotL + (plotR - plotL) * sec / 86_400f
        fun y(v: Float) = plotB - (plotB - plotT) * (v - lo) / (hi - lo)

        // gridlines and y labels
        stroke.strokeWidth = 1f
        text.color = MUTED
        text.textAlign = Paint.Align.RIGHT
        var v = lo
        var lastLabelY = Float.MAX_VALUE
        while (v <= hi + 0.01f) {
            stroke.color = if (v == 0f) DIM else TRACK
            c.drawLine(plotL, y(v), plotR, y(v), stroke)
            // on a very short chart, drop labels that would overlap the one below
            if (lastLabelY - y(v) >= axisSize * 1.1f) {
                c.drawText(yLabel(v), plotL - axisSize * 0.5f, y(v) + axisSize * 0.35f, text)
                lastLabelY = y(v)
            }
            v += step
        }
        // hours
        for (hour in 0..24 step 6) {
            text.textAlign = when (hour) { 0 -> Paint.Align.LEFT; 24 -> Paint.Align.RIGHT; else -> Paint.Align.CENTER }
            c.drawText(String.format(Locale.US, "%02d:00", hour), x(hour * 3600), r.bottom - pad, text)
            if (hour in 1..23) {
                stroke.color = TRACK
                c.drawLine(x(hour * 3600), plotT, x(hour * 3600), plotB, stroke)
            }
        }

        // series; a gap of more than three minutes breaks the line
        val zero = y(Math.max(lo, 0f))
        for (s in series) {
            if (s.filled) {
                fill.color = (s.color and 0x00FFFFFF) or 0x38000000
                var i = 0
                while (i < t.size) {
                    var j = i
                    path.rewind()
                    path.moveTo(x(t[i]), zero)
                    while (j < t.size && (j == i || t[j] - t[j - 1] <= GAP_S)) {
                        path.lineTo(x(t[j]), y(s.values[j]))
                        j++
                    }
                    path.lineTo(x(t[j - 1] + 60), y(s.values[j - 1]))
                    path.lineTo(x(t[j - 1] + 60), zero)
                    path.close()
                    c.drawPath(path, fill)
                    i = j
                }
            }
            stroke.color = s.color
            stroke.strokeWidth = Math.max(2f, labelSize * 0.14f)
            path.rewind()
            for (i in t.indices) {
                if (i == 0 || t[i] - t[i - 1] > GAP_S) path.moveTo(x(t[i]), y(s.values[i])) else path.lineTo(x(t[i]), y(s.values[i]))
                // a lone minute would otherwise draw nothing
                if (i == t.size - 1 || t[i + 1] - t[i] > GAP_S) path.lineTo(x(t[i] + 60), y(s.values[i]))
            }
            c.drawPath(path, stroke)
        }
    }

    private companion object {
        const val HISTORY_IDLE_MS = 120_000L
        /** Panel inputs of the installation: four on the SolarFlow 2400 Pro, two on the micro inverter. */
        const val BATTERY_INPUTS = 4
        const val INVERTER_INPUTS = 2
        const val NIGHT_VEIL = 0xB0000000.toInt()
        const val GAP_S = 180
        const val BG = 0xFF0E1116.toInt()
        const val CARD = 0xFF181D25.toInt()
        const val TRACK = 0xFF2A313C.toInt()
        const val FG = 0xFFF2F4F7.toInt()
        const val MUTED = 0xFF9AA4B2.toInt()
        const val DIM = 0xFF5B6573.toInt()
        const val SOLAR = 0xFFF5B301.toInt()
        const val MOON = 0xFFE9E4D0.toInt()
        /** Stars around the moon: x, y and radius, in moon radii from its centre. */
        val STARS = arrayOf(Triple(1.05f, -0.85f, 0.07f), Triple(1.3f, 0.45f, 0.045f), Triple(0.75f, 0.2f, 0.035f), Triple(-1.2f, -0.9f, 0.04f))
        const val BATTERY = 0xFF3DDC84.toInt()
        const val HOUSE = 0xFF6CB6FF.toInt()
        const val IMPORT = 0xFFFF6B4A.toInt()
        const val EXPORT = 0xFF2DD4BF.toInt()
    }
}
