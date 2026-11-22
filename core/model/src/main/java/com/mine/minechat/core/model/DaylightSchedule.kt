package com.mine.minechat.core.model

// 昼夜日出日落时间（日分钟数 0..1440）；未定位或极区无日出日落时落默认 06:00 / 18:00。
data class DaylightSchedule(
    val sunriseMinute: Float = DEFAULT_SUNRISE_MINUTE,
    val sunsetMinute: Float = DEFAULT_SUNSET_MINUTE,
    val localized: Boolean = false,
) {
    companion object {
        const val DEFAULT_SUNRISE_MINUTE: Float = 6 * 60f
        const val DEFAULT_SUNSET_MINUTE: Float = 18 * 60f
        val Default = DaylightSchedule()
    }
}
