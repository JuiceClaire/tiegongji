package com.tiegongji88.data.importer

import com.tiegongji88.core.Dates
import com.tiegongji88.data.db.CategoryEntity
import com.tiegongji88.data.db.TxnEntity
import com.tiegongji88.data.model.TxnKind
import com.tiegongji88.data.model.TxnSource
import java.security.MessageDigest
import java.time.ZoneId

/**
 * 导入合并策略（跟 BackupMerger 一个原则：绝不覆盖你已有的账）。
 *
 * - 去重键：优先「交易单号」（微信/支付宝官方单号天然唯一）；没有单号的
 *   退指纹 = 精确到秒的时间 + 方向 + 金额 + 对方（不用 BillParser 的
 *   5 分钟桶——账单文件里时间是准的，桶反而会把相邻两笔误合并）
 * - 已入账里出现过的键跳过；文件内部重复也跳过
 * - 分类：先按分类列原文找同名分类，再按「交易类型+商家+商品」关键词猜，
 *   猜不中落「其他」；不新建分类，避免导入把分类列表搞乱
 */
object BillImportMerger {

    /** 预览/确认用的一行。 */
    data class PreviewRow(
        val occurredAtMillis: Long,
        val kind: TxnKind,
        val amountCents: Long,
        val merchant: String,
        val categoryName: String,
        val note: String,
    )

    data class Plan(
        /** 已映射好本机 categoryId、可直接入库的账。 */
        val newTxns: List<TxnEntity>,
        val skippedDuplicates: Int,
        val skippedNeutral: Int,
        val failures: List<BillTableParser.RowOutcome.Failed>,
        /** 对账提示（抬头声明 vs 实际解析），不一致不阻断。 */
        val reconciliationNotes: List<String>,
        /** 格式警告（金额四舍五入之类）。 */
        val warnings: List<String>,
        /** 按时间倒序的前 10 笔，确认弹窗预览用。 */
        val preview: List<PreviewRow>,
        val parsedTotal: Int,
    ) {
        val summary: String
            get() = buildString {
                append("新增 ${newTxns.size} 笔")
                if (skippedDuplicates > 0) append("，跳过重复 $skippedDuplicates 笔")
                if (skippedNeutral > 0) append("，跳过中性交易 $skippedNeutral 笔")
                if (failures.isNotEmpty()) append("，失败 ${failures.size} 笔")
            }
    }

    fun plan(
        parsed: BillTableParser.Result,
        existingCategories: List<CategoryEntity>,
        existingTxns: List<TxnEntity>,
        now: Long = System.currentTimeMillis(),
        zone: ZoneId = Dates.zone(),
    ): Plan {
        // 已入账的去重键集合（只收非空指纹）
        val existingKeys = existingTxns.mapNotNull { it.fingerprint }.filter { it.isNotEmpty() }.toHashSet()
        val categoryByName = existingCategories.associateBy { it.name to it.kind }
        val otherByKind = existingCategories.filter { it.name == "其他" }.associateBy { it.kind }

        val newTxns = mutableListOf<TxnEntity>()
        var skippedDuplicates = 0
        val failures = parsed.failures.toMutableList()

        for (outcome in parsed.outcomes) {
            if (outcome !is BillTableParser.RowOutcome.Ok) continue
            val txn = outcome.txn
            val key = dedupKey(txn, zone)
            if (key in existingKeys) {
                skippedDuplicates++
                continue
            }
            val category = resolveCategory(txn, categoryByName, otherByKind)
            if (category == null) {
                failures.add(
                    BillTableParser.RowOutcome.Failed(txn.rowIndex, "本机没有可用分类（连「其他」都没有），请先在记账页添加分类")
                )
                continue
            }
            existingKeys.add(key)
            val occurredAtMillis = txn.occurredAt.atZone(zone).toInstant().toEpochMilli()
            newTxns.add(
                TxnEntity(
                    kind = txn.kind,
                    amountCents = txn.amountCents,
                    categoryId = category.id,
                    occurredAt = occurredAtMillis,
                    note = buildNote(txn),
                    merchant = txn.merchant,
                    source = TxnSource.IMPORT,
                    createdAt = now,
                    fingerprint = key,
                )
            )
        }

        val preview = newTxns.sortedByDescending { it.occurredAt }.take(10).map { txn ->
            PreviewRow(
                occurredAtMillis = txn.occurredAt,
                kind = txn.kind,
                amountCents = txn.amountCents,
                merchant = txn.merchant,
                categoryName = existingCategories.firstOrNull { it.id == txn.categoryId }?.name ?: "其他",
                note = txn.note,
            )
        }

        return Plan(
            newTxns = newTxns,
            skippedDuplicates = skippedDuplicates,
            skippedNeutral = parsed.neutralCount,
            failures = failures,
            reconciliationNotes = BillTableParser.reconciliationNotes(parsed),
            warnings = parsed.warnings,
            preview = preview,
            parsedTotal = parsed.outcomes.size,
        )
    }

    /**
     * 去重键。有交易单号直接用单号（加 imp:ord: 前缀跟其它来源的指纹区分开）；
     * 没有就按「秒级时间|方向|金额|对方」算哈希。
     */
    fun dedupKey(txn: BillTableParser.ImportedTxn, zone: ZoneId = Dates.zone()): String {
        if (txn.orderNo.isNotEmpty()) return "imp:ord:${txn.orderNo}"
        val seconds = txn.occurredAt.atZone(zone).toEpochSecond()
        val raw = "imp|${txn.kind.name}|${txn.amountCents}|${txn.merchant.trim()}|$seconds"
        return "imp:fp:" + sha256(raw).take(32)
    }

    /**
     * 分类映射。顺序：
     * 1. 分类列原文同名（本 App CSV 导出的「分类」）
     * 2. 交易类型直映（红包/退款/转账这类一眼能定的）
     * 3. 关键词猜（类型+对方+商品合起来找，词表跟 BillParser 对齐并补充）
     * 4. 都不中 →「其他」
     */
    internal fun resolveCategory(
        txn: BillTableParser.ImportedTxn,
        byName: Map<Pair<String, TxnKind>, CategoryEntity>,
        otherByKind: Map<TxnKind, CategoryEntity>,
    ): CategoryEntity? {
        fun find(name: String): CategoryEntity? = byName[name to txn.kind]

        if (txn.categoryName.isNotEmpty()) {
            find(txn.categoryName)?.let { return it }
        }

        val type = txn.typeText
        if (txn.kind == TxnKind.INCOME) {
            when {
                type.contains("退款") -> find("退款")?.let { return it }
                type.contains("红包") -> find("红包")?.let { return it }
            }
        } else {
            // 红包/转账基本是人情往来；扫码付款先让关键词判（可能是店铺），判不出再归人情
            when {
                type.contains("红包") -> find("人情")?.let { return it }
                type.contains("转账") -> find("人情")?.let { return it }
            }
        }

        val text = listOf(type, txn.merchant, txn.goods, txn.note).joinToString(" ")
        guessByKeywords(text, txn.kind)?.let { name -> find(name)?.let { return it } }

        if (txn.kind == TxnKind.EXPENSE &&
            (type.contains("扫二维码付款") || type.contains("收款方"))
        ) {
            find("人情")?.let { return it }
        }

        return otherByKind[txn.kind] ?: byName.values.firstOrNull { it.kind == txn.kind }
    }

    /** 关键词 → 预置分类名。词表参考 BillParser.guessCategory，按账单场景补充。 */
    private fun guessByKeywords(text: String, kind: TxnKind): String? {
        if (kind == TxnKind.INCOME) {
            return when {
                text.containsAny("退款") -> "退款"
                text.containsAny("红包") -> "红包"
                text.containsAny("工资", "薪") -> "工资"
                text.containsAny("收益", "理财", "利息") -> "理财"
                text.containsAny("奖金") -> "奖金"
                else -> null
            }
        }
        return when {
            text.containsAny("美团", "外卖", "饿了么", "餐", "饭", "美食", "咖啡", "奶茶", "小吃", "火锅", "烧腊", "生鲜") -> "餐饮"
            text.containsAny("滴滴", "打车", "出行", "地铁", "公交", "加油", "停车", "高铁", "火车", "机票", "单车", "车队", "车站", "汽油", "石化", "石油") -> "交通"
            // 娱乐放在购物前：抖音/快手的钻石充值是娱乐消费，别让"抖音"抢去购物
            text.containsAny("抖音", "快手", "电影", "游戏", "会员", "视频", "音乐", "娱乐", "KTV", "钻石") -> "娱乐"
            text.containsAny("淘宝", "京东", "拼多多", "天猫", "商城", "购物", "超市", "便利店", "百货") -> "购物"
            text.containsAny("话费", "流量", "联通", "电信", "宽带", "充值") -> "通讯"
            text.containsAny("房租", "物业", "水费", "电费", "燃气", "租金") -> "住房"
            text.containsAny("医院", "药", "诊所", "体检", "挂号") -> "医疗"
            text.containsAny("学费", "书", "课程", "培训", "教育") -> "学习"
            text.containsAny("红包", "转账", "礼金", "随礼") -> "人情"
            else -> null
        }
    }

    private fun String.containsAny(vararg words: String): Boolean = words.any { contains(it) }

    /** 备注拼装：用户备注 + 商品 + 交易类型，帮用户回忆这笔是啥。空段跳过。 */
    internal fun buildNote(txn: BillTableParser.ImportedTxn): String {
        val parts = mutableListOf<String>()
        if (txn.note.isNotEmpty()) parts.add(txn.note)
        if (txn.goods.isNotEmpty() && txn.goods != txn.note) parts.add(txn.goods)
        if (txn.typeText.isNotEmpty() && txn.typeText !in setOf("支出", "收入")) parts.add(txn.typeText)
        return parts.joinToString("；")
    }

    private fun sha256(input: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }
}