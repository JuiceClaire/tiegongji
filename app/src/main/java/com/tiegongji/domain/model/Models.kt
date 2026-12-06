package com.tiegongji.domain.model

/** 收支方向 */
enum class Direction(val cn: String) {
    EXPENSE("支出"),
    INCOME("收入"),
}

/** 数据来源 */
enum class Source(val cn: String) {
    NOTIFICATION("通知"),
    MANUAL("手动"),
    IMPORT("导入"),
    ;

    companion object {
        fun of(value: String?): Source = entries.firstOrNull { it.name == value } ?: MANUAL
    }
}

/** 账单状态：入账 / 待确认 / 已删除（软删除） */
enum class TxnStatus {
    POSTED,
    DRAFT,
    DELETED,
    ;

    companion object {
        fun of(value: String?): TxnStatus = entries.firstOrNull { it.name == value } ?: POSTED
    }
}

/** 场景：对应规则文件里的 scenes[].id（Momi 报告 5.1 的 7 类，另加手动/导入/未知） */
enum class Scene(val id: String, val cn: String) {
    WX_PAY("WX_PAY", "微信支付"),
    WX_RECEIVE("WX_RECEIVE", "微信收款"),
    WX_RP_SEND("WX_RP_SEND", "微信红包"),
    WX_RP_RECEIVE("WX_RP_RECEIVE", "微信红包"),
    ALI_PAY("ALI_PAY", "支付宝支付"),
    ALI_RECEIVE("ALI_RECEIVE", "支付宝收款"),
    ALI_RP_SEND("ALI_RP_SEND", "支付宝红包"),
    ALI_RP_RECEIVE("ALI_RP_RECEIVE", "支付宝红包"),
    BANK_EXPENSE("BANK_EXPENSE", "银行消费"),
    BANK_INCOME("BANK_INCOME", "银行入账"),
    IMPORT("IMPORT", "账单导入"),
    MANUAL("MANUAL", "手动"),
    UNKNOWN("UNKNOWN", "未知"),
    ;

    companion object {
        fun ofId(id: String?): Scene = entries.firstOrNull { it.id == id } ?: UNKNOWN
    }
}

/** 解析缺失字段 */
enum class MissingField(val cn: String) {
    AMOUNT("金额"),
    DIRECTION("收支方向"),
    MERCHANT("商户"),
    CATEGORY("分类"),
}

/**
 * 一笔账单（已入库）。
 *
 * [amountCents] 有符号：支出为负、收入为正；[direction] 冗余但显式，UI/筛选直接使用。
 */
data class Txn(
    val id: Long,
    val occurredAt: Long,
    val amountCents: Long,
    val direction: Direction,
    val category: String?,
    val account: String?,
    val merchant: String?,
    val note: String?,
    val scene: Scene,
    val source: Source,
    val status: TxnStatus,
    val confidence: Double,
    val fingerprint: String?,
    val dedupeKey: String?,
    val rawEventId: Long?,
    val createdAt: Long,
    val updatedAt: Long,
)

/** 解析产物：尚未入库的草稿 */
data class TxnDraft(
    val occurredAt: Long,
    val amountCents: Long,
    val direction: Direction,
    val category: String?,
    val account: String?,
    val merchant: String?,
    val note: String?,
    val scene: Scene,
    val confidence: Double,
    val fingerprint: String,
    val missing: Set<MissingField>,
)

/** 分类 */
data class Category(
    val name: String,
    val kind: Direction,
    val sort: Int,
    val archived: Boolean = false,
)
