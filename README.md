<p align="center">
  <img src="banner.svg" alt="AppsMatrix" width="100%"/>
</p>

<p align="center">
  <a href="../../releases/latest"><img src="https://img.shields.io/github/v/release/Bwijn/apps-matrix?style=flat-square" alt="Release"/></a>
  <img src="https://img.shields.io/badge/Android-8.0%2B-brightgreen?style=flat-square&logo=android" alt="Android 8.0+"/>
  <img src="https://img.shields.io/badge/LSPosed-compatible-orange?style=flat-square" alt="LSPosed"/>
  <a href="LICENSE"><img src="https://img.shields.io/github/license/Bwijn/apps-matrix?style=flat-square" alt="License"/></a>
</p>

<p align="center"><b>中文 | <a href="README.en.md">English</a></b></p>

一个 LSPosed 模块，给每个 App **单独造一套环境** —— 运营商、语言、时区，各管各的。TikTok 以为你在纽约连着 T-Mobile，京东该看中国移动还是中国移动。每个 App 活在自己的 Matrix 里，谁也不知道隔壁是什么。

## 为什么要用

`resetprop` 一把梭全局改运营商，京东淘宝一看你是 T-Mobile + en_US，风控直接拉闸 —— 弹验证、踢登录、封号预警。不改吧，TikTok Claude ChatGPT 又用不了。两头堵。

AppsMatrix **按进程 Hook**，每个 App 只看到你喂给它的身份，其他 App 该怎样还怎样。干净，不串味。

## 装模块

1. 去 [**Releases**](../../releases/latest) 下 APK
2. 装上：`adb install -r apps-matrix.apk`
3. **LSPosed 管理器** → 启用 **AppsMatrix** → 勾上**系统框架**和要伪装的 App
4. 重启

完事。打开 App 就已经活在 Matrix 里了。

## 配置

改 `app/src/main/assets/matrix.json`，一个包名一套人设：

```json
{
  "com.zhiliaoapp.musically": {
    "label": "TikTok",
    "sim_operator": "310260",
    "sim_operator_name": "T-Mobile",
    "sim_country": "us",
    "network_operator": "310260",
    "network_operator_name": "T-Mobile",
    "network_country": "us",
    "locale_language": "en",
    "locale_country": "US",
    "timezone": "America/New_York"
  }
}
```

所有字段必须**自洽** —— 运营商填美国、语言填中文、时区填上海，这种穿帮人设一秒被风控抓。懂的都懂。

<details>
<summary><b>常用运营商代码</b></summary>

| 国家 | 运营商 | 代码 |
|------|--------|------|
| 美国 | T-Mobile | `310260` |
| 美国 | AT&T | `310410` |
| 美国 | Verizon | `311480` |
| 中国 | 中国移动 | `46000` |
| 中国 | 中国联通 | `46001` |
| 中国 | 中国电信 | `46003` |
| 日本 | NTT Docomo | `44010` |
| 英国 | EE | `23430` |

</details>

## 分支说明：配置通道

| 分支 | 配置主通道 | 说明 |
| --- | --- | --- |
| `main` | Remote File | UI 把整份 JSON 写进 LSPosed 守护进程的远程文件，模块侧读取。已修复「写入不截断导致残留旧字符」和「assets 读取路径错误」两个 bug。 |
| `remote-preferences` | **Remote Preferences** | 本分支。改用框架原生 KV：`XposedService.getRemotePreferences()` 写、`XposedInterface.getRemotePreferences()` 只读。官方推荐用于配置更新，不受 LSPosed 2.3.0 移除 New XSharedPreferences 的影响；无需自己处理文件流、截断和 JSON 拼装。 |

两个分支的 CI 都会各自产出 `app-debug.apk`（artifact 名带分支名）。配置都在 App 界面里改，改完重启目标 App 生效，不需要重新编译。

**关于首页「模块状态」**：早期版本会显示「最近一次加载」，但它依赖目标 App 进程通过 ContentProvider 反向回报，而 Android 11+ 包可见性会挡住这条通道（TikTok 上已证实），于是永远显示「暂无记录」——即使模块已加载、伪装已生效。libxposed API 101 没有可用的反向通道（模块侧远程配置只读），所以这个功能已被移除。现在首页只显示 UI 能自证的结论，每項都带明确的成功/失败判定：配置下发结果（含时间、应用数）、框架通道与 remote 能力、LSPosed 作用域是否勾选完整。至于「模块是否真的加载进目标 App」，请看 LSPosed 模块日志：成功是 `LOAD OK` / `HOOKS OK`，失败是 `LOAD FAIL`（都带包名、配置来源和 diag），也可以直接看目标 App 的表现。

LSPosed 2.2.0 起会对使用 New XSharedPreferences（`xposedsharedprefs` + `MODE_WORLD_READABLE`）的模块告警，并计划 2.3.0 移除。这两个分支都**不使用**该机制。

## 语言是怎么生效的

两条独立路径，别混为一谈：

| 文案来源 | 由什么决定 | 模块做法 |
| --- | --- | --- |
| 服务端下发的动态文案 | App 进程里的 Java locale | Hook `Locale.getDefault()`（含 `Category` 重载）、`LocaleList.getDefault/getAdjustedDefault`、locale 类系统属性 |
| App 里写死的界面文案 | system_server 下发的**应用语言**（per-app locale） | system_server 侧按配置返回应用语言；目标进程启动早期再兜底校正系统记录 |

写死的文案（如 FBT / Bloks 字符串表）不读进程内的 Java 对象，只认 system_server 记录的应用语言——实测在 App 进程里改 Configuration、刷 AssetManager、Hook 配置下发入口都无效。所以模块把配置作为唯一标准：勾选系统框架后，system_server 在目标进程绑定前就按配置给出应用语言，App 启动时拿到的 Configuration 已经是配置语言；目标进程内再在最早入口校正一次系统记录作为兜底。已配置的 App 在系统设置里手动改语言会被配置覆盖，删掉配置后才恢复手动控制。

日志锚点：`SYSTEM APP LOCALE SET <包名> -> en_US` / `APP LOCALE SET <旧> -> en_US` / `APP LOCALE KEEP (already set)` / `APP LOCALE FAIL`。

**固定 debug 签名**：`app/debug.keystore` 已入库，两个分支每次 CI 编译签名一致，可以直接 `adb install -r` 覆盖升级、不会因签名不符被拒或丢配置。仅供 debug 使用，勿用于 release。

## 已知局限

- 配置在 App 界面里改，改完需要重启目标 App 才生效（模块在进程加载时读取一次）
- 应用语言以模块配置为准；卸载模块不会自动清掉已写入的系统记录，需要的话在「系统设置 → 应用 → 语言」里改回
- 只 Hook Java 层，走 NDK `__system_property_get` 的管不到
- 只管 SIM / 网络 / 语言 / 时区，不碰 IMEI 和设备指纹

## 交流群

<a href="https://t.me/AppsMatrixChat"><img src="tg_group_qrcode.png" alt="Telegram Group" width="200"/></a>

[**加入 Telegram 群**](https://t.me/AppsMatrixChat) — 反馈、交流、更新通知。

## License

GPL-3.0
