package com.appkembar.cloner.util

import android.content.Context
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object Formats {

    private val idLocale: Locale = Locale("id", "ID")

    fun date(millis: Long): String {
        if (millis <= 0L) return "-"
        return SimpleDateFormat("d MMM yyyy", idLocale).format(Date(millis))
    }

    /** Number of grid columns that fit comfortably on the current screen. */
    fun gridSpanCount(context: Context, minItemWidthDp: Int): Int {
        val widthDp = context.resources.configuration.screenWidthDp
        return (widthDp / minItemWidthDp).coerceIn(1, 4)
    }
}
