package com.audun.solar.ui

import android.content.res.Resources
import com.audun.solar.R
import java.util.Locale

object Format {
    /** "176 W" below a kilowatt, "1.49 kW" above ("1,49 kW" in French). */
    fun power(w: Int): String {
        val a = Math.abs(w)
        return if (a < 1000) "$a W" else String.format(Locale.getDefault(), "%.2f kW", a / 1000.0)
    }

    /** "420 Wh" below a kilowatt-hour, "1.42 kWh" above. */
    fun energy(wh: Double): String =
        if (wh < 1000) "${Math.round(wh)} Wh" else String.format(Locale.getDefault(), "%.2f kWh", wh / 1000)

    fun duration(min: Int): String = if (min < 60) "$min min" else "${min / 60} h ${min % 60} min"

    fun age(res: Resources, ms: Long): String {
        val s = (ms / 1000).toInt()
        return when {
            s < 60 -> res.getString(R.string.age_s, s)
            s < 3600 -> res.getString(R.string.age_min, s / 60)
            else -> res.getString(R.string.age_h, s / 3600)
        }
    }
}
