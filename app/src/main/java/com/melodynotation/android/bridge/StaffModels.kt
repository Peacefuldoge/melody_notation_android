package com.melodynotation.android.bridge

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** Keep the canonical score text opaque. Kotlin never serializes a reduced document over the original. */
@Serializable
data class StaffDocument(
    @SerialName("staff_json") val staffJson: String,
    @SerialName("file_path") val filePath: String? = null,
    val title: String = "",
    val key: String = "C",
    val bpm: Int = 120,
    val numerator: Int = 4,
    val denominator: Int = 4,
    @SerialName("measure_count") val measureCount: Int = 1,
    @SerialName("staff_count") val staffCount: Int = 2,
    @SerialName("note_count") val noteCount: Int = 0,
)

@Serializable
data class StaffHit(
    val staff: Int,
    val measure: Int,
    val event: Int,
    val beat: Double,
    val beats: Double,
    val pitches: List<Int> = emptyList(),
    val x0: Double,
    val y0: Double,
    val x1: Double,
    val y1: Double,
)

@Serializable
data class StaffRenderResult(
    @SerialName("png_path") val pngPath: String,
    val width: Int,
    val height: Int,
    val hits: List<StaffHit> = emptyList(),
)
