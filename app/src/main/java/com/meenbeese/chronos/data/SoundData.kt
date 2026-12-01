package com.meenbeese.chronos.data

import android.os.Parcelable

import kotlinx.parcelize.Parcelize

@Parcelize
data class SoundData(
    val name: String,
    val type: String,
    val url: String
) : Parcelable {
    fun encode(): String = listOf(name, type, url).joinToString(SEPARATOR)
    companion object {
        private const val SEPARATOR = ":ChronosSoundData:"
        fun decode(value: String): SoundData? {
            val fields = value.split(SEPARATOR, limit = 3)
            return if (fields.size == 3) SoundData(fields[0], fields[1], fields[2]) else null
        }
    }
}
