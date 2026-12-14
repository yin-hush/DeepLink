package com.yinhush.fasts.data

/**
 * 从 GitHub 预设文件解析出的一个分组及其 App 链接
 */
data class PresetGroup(
    val name: String,
    val color: String?,
    val urls: List<SearchUrl>
)
