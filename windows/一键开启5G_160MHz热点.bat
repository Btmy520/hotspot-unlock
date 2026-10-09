@echo off
chcp 65001 >nul
title 开启 5GHz 160MHz 满血极速热点 (2882 Mbps)
echo ===================================================
echo     OPPO / 一加 5GHz 160MHz 满血热点激活工具
echo ===================================================
echo 正在等待手机连接...
adb wait-for-device
echo [OK] 手机已连接！

echo [1/3] 设置区域规则为 US (解锁 160MHz DFS 限制)...
adb shell "cmd wifi set-country-code US" >nul 2>&1
adb shell "settings put global wifi_country_code US" >nul 2>&1

echo [2/3] 注入 160MHz 频宽与信道 36 / 44 射频配置...
adb shell "sh /data/local/tmp/wifi7.sh 160m"

echo.
echo [3/3] 正在查询当前热点实际生效状态...
timeout /t 2 >nul
adb shell "dumpsys wifi | grep -i 'mCurrentSoftApInfoMap'"
echo.
echo ===================================================
echo [完成] 160MHz 热点已启动！
echo 现在可在 Windows 右下角 Wi-Fi 列表中连接手机热点。
echo 连接后 Windows 网络属性中将显示 2882/2882 Mbps 握手速率。
echo ===================================================
pause
