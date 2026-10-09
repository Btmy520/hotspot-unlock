@echo off
chcp 65001 >nul
title 开启 6GHz 满血 Wi-Fi 7 热点
echo ===================================================
echo     OPPO / 一加 6GHz 满血 Wi-Fi 7 热点激活工具
echo ===================================================
echo 正在等待手机连接...
adb wait-for-device
echo [OK] 手机已连接！

echo [1/2] 正在强制启用 6GHz (320MHz) 与 WPA3-SAE 协议...
adb shell "sh /data/local/tmp/wifi7.sh 6g"

echo.
echo [2/2] 正在查询当前热点实际生效状态...
timeout /t 2 >nul
adb shell "dumpsys wifi | grep -i 'mCurrentSoftApInfoMap'"
echo.
echo ===================================================
echo [完成] 6GHz Wi-Fi 7 热点已启动！
echo 注意：客户端网卡须支持 Wi-Fi 6E / 7 (6GHz 频段)。
echo ===================================================
pause
