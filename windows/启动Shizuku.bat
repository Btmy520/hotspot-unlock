@echo off
chcp 65001 >nul
title 启动手机端 Shizuku 服务
echo ===================================================
echo           OPPO / 一加 Shizuku 服务激活工具
echo ===================================================
echo 正在等待手机 ADB 连接，请确保手机已开启「开发者选项」和「USB 调试」...
adb wait-for-device
echo [OK] 设备已连接，正在唤醒 Shizuku 服务...
adb shell sh /storage/emulated/0/Android/data/moe.shizuku.privileged.api/start.sh
echo.
echo ===================================================
echo [完成] Shizuku 激活成功！
echo 此时手机上的「hotspot unlock」App 已具备全部系统权限，可直接在手机上操作。
echo ===================================================
pause
