@echo off
chcp 65001 >nul
title 关闭手机热点
echo 正在关闭手机热点...
adb wait-for-device
adb shell "sh /data/local/tmp/wifi7.sh off"
echo [OK] 热点已关闭。
pause
