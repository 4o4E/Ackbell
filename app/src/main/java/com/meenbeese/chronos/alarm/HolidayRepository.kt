package com.meenbeese.chronos.alarm

import android.content.Context
import com.meenbeese.chronos.db.AlarmDao
import com.meenbeese.chronos.db.HolidayDayEntity
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.net.HttpURLConnection
import java.net.URL
import java.time.LocalDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal class HolidayRepository(private val context: Context, private val dao: AlarmDao) {
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun load(): HolidayCalendar {
        val stored = dao.holidayDaysForScheduling()
        if (stored.isNotEmpty()) return toCalendar(stored)
        val calendar = parseBundled(context.assets.open("chinese-days.json").bufferedReader().use { it.readText() })
        dao.putHolidayDays(calendar.days)
        return toCalendar(calendar.days)
    }

    suspend fun fetch(): List<HolidayDayEntity> = withContext(Dispatchers.IO) {
        val connection = URL("https://raw.githubusercontent.com/Homalos/chinese-days/main/data/chinese-days.json")
            .openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 8_000
            connection.readTimeout = 8_000
            connection.requestMethod = "GET"
            connection.connect()
            check(connection.responseCode == HttpURLConnection.HTTP_OK) {
                "节假日数据源返回 HTTP ${connection.responseCode}"
            }
            val bytes = connection.inputStream.use { it.readBytes() }
            val remote = bytes.toString(Charsets.UTF_8)
            val digest = java.security.MessageDigest.getInstance("SHA-256").digest(bytes)
                .joinToString("") { "%02x".format(it) }
            val fresh = parsePublished(remote, "sha256:$digest")
            require(fresh.days.isNotEmpty()) { "节假日数据源没有有效年份" }
            return@withContext fresh.days
        } finally {
            connection.disconnect()
        }
    }

    private fun parseBundled(text: String): ParsedDays {
        val root = json.parseToJsonElement(text).jsonObject
        val holidayDates = root.getValue("holidays").jsonArray.map { LocalDate.parse(it.jsonPrimitive.content) }
        val workdayDates = root.getValue("workdays").jsonArray.map { LocalDate.parse(it.jsonPrimitive.content) }
        val years = root.getValue("coverageYears").jsonArray.map { it.jsonPrimitive.content.toInt() }.toSet()
        val days = (holidayDates.map { it to "HOLIDAY" } + workdayDates.map { it to "WORKDAY" })
            .map { (date, type) -> HolidayDayEntity(date.toString(), date.year, type, root.getValue("sourceVersion").jsonPrimitive.content) }
        require(years.all { year -> days.any { it.year == year } }) { "内置节假日数据年度缺少日期" }
        return ParsedDays(days)
    }

    private fun parsePublished(text: String, version: String): ParsedDays {
        val root = json.parseToJsonElement(text).jsonObject
        val holidays = root.getValue("holidays").jsonObject.keys.map(LocalDate::parse)
        val workdays = root.getValue("workdays").jsonObject.keys.map(LocalDate::parse)
        val parsed = holidays.map { it to "HOLIDAY" } + workdays.map { it to "WORKDAY" }
        return ParsedDays(parsed.map { (date, type) -> HolidayDayEntity(date.toString(), date.year, type, version) })
    }

    private fun toCalendar(days: List<HolidayDayEntity>): HolidayCalendar = HolidayCalendar(
        years = days.map { it.year }.toSet(),
        workdays = days.filter { it.type == "WORKDAY" }.map { LocalDate.parse(it.date) }.toSet(),
        holidays = days.filter { it.type == "HOLIDAY" }.map { LocalDate.parse(it.date) }.toSet()
    )

    private data class ParsedDays(val days: List<HolidayDayEntity>)
}
