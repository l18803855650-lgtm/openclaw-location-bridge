# OpenClaw Location Bridge Android App

让一台 **云端运行的 OpenClaw** 可以主动向你的 Android 手机请求定位，并拿到较新的真实坐标，再由服务端反解为中文地址。

## 特点
- 独立于 OpenClaw Android 客户端，不需要改现有 OpenClaw App
- 支持后台待命 + 按需精确定位
- 支持启动后自动恢复前台服务
- 默认 **不预填** 任何服务器地址或令牌，公开版 APK 已脱敏

## 安装后配置
1. 打开 `OpenClaw 定位桥`
2. 点 **申请权限**
3. 到系统权限页把定位改成 **始终允许**
4. 关闭电池优化 / 允许后台活动 / 允许自启动
5. 填写你的服务器地址、令牌、设备 ID
6. 点 **保存并启动**
7. 需要立刻上报时，点 **立即精确定位**

## 后台定位的现实边界
- 这类 App 想在 Android 后台稳定工作，通常都需要常驻通知 + 前台服务
- 室外 / 窗边精度通常明显更好；深室内、商场、地库会差很多
- 如果系统只给“仅在使用中允许”，后台成功率会显著下降

## 构建
```bash
./gradlew assembleDebug
```
产物：
```text
app/build/outputs/apk/debug/app-debug.apk
```
