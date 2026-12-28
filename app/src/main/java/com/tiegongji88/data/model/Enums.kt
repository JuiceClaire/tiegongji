package com.tiegongji88.data.model

/** 收还是支。转账放二期，这里先两种。 */
enum class TxnKind { EXPENSE, INCOME }

/** 这条账是怎么来的——统计里要能分清自动抓的和手填的。 */
enum class TxnSource { MANUAL, ACCESSIBILITY, NOTIFICATION, OCR, IMPORT }

/** 草稿生命周期（数据库存字符串）：只有 PENDING 会出现在待确认列表里。 */
object DraftStatus {
    const val PENDING = "PENDING"
    const val CONFIRMED = "CONFIRMED"
    const val DISMISSED = "DISMISSED"
    const val EXPIRED = "EXPIRED"
}

/** 自动抓到的草稿从哪个 App 来。 */
enum class PayApp(val packageName: String, val label: String) {
    WECHAT("com.tencent.mm", "微信"),
    ALIPAY("com.eg.android.AlipayGphone", "支付宝"),
    MEITUAN("com.sankuai.meituan", "美团"),
    MEITUAN_TAKEOUT("com.sankuai.meituan.takeoutnew", "美团外卖"),
    DOUYIN("com.ss.android.ugc.aweme", "抖音"),
    DOUYIN_LITE("com.ss.android.ugc.aweme.lite", "抖音极速版"),
    UNKNOWN("", "未知");

    companion object {
        /** 抖音系按前缀认，其它精确匹配。 */
        fun fromPackage(pkg: String?): PayApp {
            if (pkg.isNullOrBlank()) return UNKNOWN
            entries.firstOrNull { it != UNKNOWN && it.packageName == pkg }?.let { return it }
            return if (pkg.startsWith("com.ss.android.ugc")) DOUYIN else UNKNOWN
        }

        /** 无障碍服务只盯这几个包，别的一概不看（学 Momi 的克制）。 */
        val watchedPackages: Set<String> = setOf(
            WECHAT.packageName,
            ALIPAY.packageName,
            MEITUAN.packageName,
            MEITUAN_TAKEOUT.packageName,
            DOUYIN.packageName,
            DOUYIN_LITE.packageName,
        )
    }
}