@echo off
chcp 65001 >nul
title 查看手机热点当前射频状态
echo ===================================================
echo             手机热点射频与连接状态监测
echo ===================================================
adb wait-for-device
adb shell "sh /data/local/tmp/wifi7.sh status"
echo.
echo ---------------------------------------------------
echo 核心射频参数详情：
adb shell "dumpsys wifi | grep -i 'mCurrentSoftApInfoMap'"
echo ---------------------------------------------------
echo.
pause
