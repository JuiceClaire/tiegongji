# 铁公鸡：无反射、无序列化框架，默认规则几乎够用。
# 保留 Room 时代遗留的注解不必处理；这里只做最小说明。

# 不保留任何调试信息，减小体积
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# Compose 运行时不依赖反射，无需额外规则。
# 注意：不要在发布包里保留测试库（对照 Momi 报告第 3 条改进）。
