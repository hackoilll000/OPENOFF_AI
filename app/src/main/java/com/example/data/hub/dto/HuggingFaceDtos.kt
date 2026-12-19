package com.example.data.hub.dto

import com.squareup.moshi.Json
import com.squareup.moshi.JsonClass

@JsonClass(generateAdapter = true)
data class HfModelSummaryDto(
    @Json(name = "id") val id: String,
    @Json(name = "author") val author: String? = null,
    @Json(name = "downloads") val downloads: Long = 0L,
    @Json(name = "likes") val likes: Int = 0,
    @Json(name = "pipeline_tag") val pipelineTag: String? = null,
    @Json(name = "tags") val tags: List<String> = emptyList(),
    @Json(name = "lastModified") val lastModified: String? = null,
)

@JsonClass(generateAdapter = true)
data class HfLfsDto(
    @Json(name = "oid") val oid: String? = null,
    @Json(name = "size") val size: Long = 0L,
)

@JsonClass(generateAdapter = true)
data class HfTreeFileDto(
    @Json(name = "type") val type: String = "file",
    @Json(name = "path") val path: String,
    @Json(name = "size") val size: Long = 0L,
    @Json(name = "lfs") val lfs: HfLfsDto? = null,
)
