package com.tiegongji.domain.parse

import com.tiegongji.domain.model.Source

/** 采集层投递的原始事件（通知 / 手动 / 导入前的单行） */
data class RawEvent(
    val source: Source,
    val pkg: String?,
    val title: String?,
    val text: String,
    val postedAt: Long,
)
