#!/system/bin/sh
# 红果综合模块 · Zygisk 版安装脚本

SKIPUNZIP=0

ui_print "- 红果综合模块 (Zygisk)"
ui_print "- 目标：com.phoenix.read / com.phoenix.read.oversea.gp"

for f in module.dex bridge.dex libdexkit.so libpine.so zygisk/arm64-v8a.so; do
  if [ ! -f "$MODPATH/$f" ]; then
    abort "! 缺少文件: $f（安装包不完整）"
  fi
done

set_perm_recursive "$MODPATH" 0 0 0755 0644
set_perm "$MODPATH/zygisk/arm64-v8a.so" 0 0 0755

ui_print "- 安装完成，重启生效"
ui_print "- 日志：logcat -s HongguoZygisk"
