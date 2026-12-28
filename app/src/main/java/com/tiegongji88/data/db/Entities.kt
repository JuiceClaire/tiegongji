package com.tiegongji88.data.db

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import com.tiegongji88.data.model.TxnKind
import com.tiegongji88.data.model.TxnSource

/** 一笔已确认的账。金额单位：分。 */
@Entity(
    tableName = "txn",
    indices = [Index("occurredAt"), Index("categoryId"), Index("fingerprint")],
)
data class TxnEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val kind: TxnKind,
    val amountCents: Long,
    val categoryId: Long,
    /** 发生时间（毫秒）。统计按这个归月，不是按录入时间。 */
    val occurredAt: Long,
    val note: String = "",
    val merchant: String = "",
    val source: TxnSource = TxnSource.MANUAL,
    val createdAt: Long,
    /** 自动抓取的防重复指纹；手填为 null。同一指纹只允许入账一次。 */
    val fingerprint: String? = null,
    /** 官方「收款方全称/商户全称」；页面没写就为空。 */
    val merchantLegal: String = "",
)

/** 自动抓到、还没确认的草稿。你点确认才会变成 txn。 */
@Entity(
    tableName = "draft",
    indices = [Index(value = ["fingerprint"], unique = true), Index("createdAt")],
)
data class DraftEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val kind: TxnKind,
    val amountCents: Long,
    val suggestedCategoryId: Long?,
    val merchant: String = "",
    val note: String = "",
    val source: TxnSource,
    val payApp: String = "",
    val occurredAt: Long,
    val createdAt: Long,
    /** 同一支付页/通知反复触发时靠它去重（学 Momi 的指纹思路）。 */
    val fingerprint: String,
    /** 抓到的原始文字，方便你核对，也方便我排查规则。 */
    val rawText: String = "",
    /** 本地 AI 没把握/证据校验未通过时为 true，界面提示人工核对；字段名为兼容旧数据库保留。 */
    val needsCloudHelp: Boolean = false,
    /** 官方商户全称，和展示店名分开保存。 */
    val merchantLegal: String = "",
)

@Entity(tableName = "category")
data class CategoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val kind: TxnKind,
    val iconName: String,
    val sortOrder: Int,
    val builtIn: Boolean = false,
)

/**
 * 预算。categoryId 为 null 表示"这个月总共"，否则是分类预算。
 * 一个月同一种预算只有一条（靠唯一索引保证）。
 */
@Entity(
    tableName = "budget",
    indices = [Index(value = ["monthKey", "categoryId"], unique = true)],
)
data class BudgetEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    /** "2026-12" 这样的月份键。 */
    val monthKey: String,
    val categoryId: Long? = null,
    val limitCents: Long,
    /** 已经提醒过 80% / 100%，避免反复响。 */
    val warned80: Boolean = false,
    val warned100: Boolean = false,
)