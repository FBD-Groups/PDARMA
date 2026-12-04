package com.pda.app.data

import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeFormatterBuilder
import java.time.temporal.ChronoField

/** 后端 LocalDateTimeJsonConverter 输出 "yyyy-MM-dd HH:mm:ss"；同时兼容 ISO 的 'T'、小数秒、末尾 Z。按服务器本地时间理解（设计 §6.5 / §7：本期按同时区处理）。 */
object ServerTime {
    private val FORMAT: DateTimeFormatter = DateTimeFormatterBuilder()
        .appendPattern("yyyy-MM-dd")
        .optionalStart().appendLiteral(' ').optionalEnd()
        .optionalStart().appendLiteral('T').optionalEnd()
        .appendPattern("HH:mm:ss")
        .optionalStart().appendFraction(ChronoField.NANO_OF_SECOND, 0, 9, true).optionalEnd()
        .toFormatter()

    fun parse(raw: String?): LocalDateTime? {
        val s = raw?.trim()?.removeSuffix("Z")?.takeIf { it.isNotEmpty() } ?: return null
        return runCatching { LocalDateTime.parse(s, FORMAT) }.getOrNull()
    }
}
