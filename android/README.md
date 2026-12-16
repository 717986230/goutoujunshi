# 狗头军师 Android 客户端

基于本仓库的 [SKILL.md](../SKILL.md) 与 [references](../references) 知识库构建的安卓端悬浮军师 App，支持**微信、QQ、TIM、Soul、探探、陌陌、小红书、抖音、企业微信、钉钉、飞书、Telegram、WhatsApp** 等主流聊天软件。

## 核心特点

- **无侵入自动看当前聊天窗口**：基于 Android 官方 `AccessibilityService`，无需 Root、无需 Hook、不读取或解密聊天软件数据库；仅在你点击悬浮球时读取当前窗口的聊天气泡，并按屏幕左右坐标自动区分「对方」和「我」。
- **三版本回复 + 一键填入输入框**：快速生成「稳健」「会撩/策略」「强势/边界」3 条可直接发送的自然回复，附带情绪落地、事实拆分、发送时机与积极/含糊/不回应后续分支；点击「填入输入框」直接填进聊天输入框，**绝不自动点击发送**。
- **本地长期记忆（同意门禁）**：默认关闭，开启后按聊天窗口昵称自动匹配对应对象档案（MBTI、评分、阶段、近期记录），支持随时暂停、撤销或一键彻底清空。
- **纯端侧直连模型**：内置 DeepSeek、OpenAI、Gemini、通义千问及任意 OpenAI 兼容接口配置，API Key 仅保存在本机。

## 本地编译 APK

```bash
# 1. 从 SKILL.md 和 references 生成移动端知识包
python3 android/scripts/build_knowledge_pack.py

# 2. 编译 Debug APK（需安装 JDK 17+ 与 Android SDK 35）
cd android
gradle assembleDebug
```

编译产物路径：`android/app/build/outputs/apk/debug/app-debug.apk`。

也可以直接在 GitHub 仓库的 **Actions → Build Android APK** 中下载自动构建好的 APK 安装到手机。

## 手机端使用步骤

1. 安装 APK 并打开「狗头军师」。
2. 在 **设置** 页填入你的大模型 API Key（如 DeepSeek），点击「测试连接」确认可用。
3. 在 **首页** 依次开启：
   - **无障碍服务**（狗头军师 · 聊天窗口助手）
   - **悬浮窗权限**（显示在其他应用上层）
   - 点击 **启动狗头军师悬浮球**
4. 打开微信、QQ 或其他聊天软件进入任意好友聊天界面，点击侧边「军师」悬浮球即可一键出招并填入输入框。
