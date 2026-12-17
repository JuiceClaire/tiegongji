#!/bin/bash
# 真机验收备稿（合并构建完成后执行）。设备11bbeb83。
ADB="C:/Users/86183/AppData/Local/Android/Sdk/platform-tools/adb.exe"
export MSYS_NO_PATHCONV=1
PKG=com.tiegongji88.debug   # debug包后缀，读build.gradle确认
# 1 安装
"$ADB" install -r "D:/SaveHub_Zcode/test2/app/build/outputs/apk/debug/app-arm64-v8a-debug.apk"
# 2 授通知权限（运行时申请也应弹，这里兜底）
"$ADB" shell pm grant $PKG android.permission.POST_NOTIFICATIONS
# 3 启用本App无障碍（保留已有小米钱包服务，追加而非覆盖）
CUR=$("$ADB" shell settings get secure enabled_accessibility_services)
NEW="$CUR:$PKG/com.tiegongji88.auto.PaymentAccessibilityService"
"$ADB" shell settings put secure enabled_accessibility_services "$NEW"
"$ADB" shell settings put secure accessibility_enabled 1
# 4 启动App
"$ADB" shell am start -n $PKG/com.tiegongji88.MainActivity
# 5 推一张真截图进相册并触发分享（MediaStore插入后content://分享）
"$ADB" push "D:/SaveHub_Zcode/test2/research/fixtures_real/01_wechat_paymsg_feed_multi.png" //sdcard/Pictures/tg_test_01.png
"$ADB" shell am broadcast -a android.intent.action.MEDIA_SCANNER_SCAN_FILE -d file:///sdcard/Pictures/tg_test_01.png
echo "验收备稿执行完毕；截图分享需在App内点导入或系统分享选择本App"
