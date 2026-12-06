package com.tiegongji.domain.parse

/** 商户名归一化：去掉分店括号、空格、尾部标点，作为词典 key */
object MerchantKey {
    private val bracket = Regex("[（(][^）)]*[）)]")
    private val spaces = Regex("\\s+")

    fun normalize(merchant: String): String =
        merchant
            .replace(bracket, "")
            .replace(spaces, "")
            .trim()
            .trim('，', ',', '。', '.', ':', '：')
}
