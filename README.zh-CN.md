# WristRelay

**把 iPhone 的通知转发到 Pixel Watch，同时保留手表与 Android 手机的原配对。** 比如你平时用 Android 手机配合 Pixel Watch，同时带一台 iPhone，WristRelay 可以让手表也显示 iPhone 的通知。

[English](README.md) · 简体中文

通知通过蓝牙直接送到手表，无需 WristRelay 账号或云服务。手表运行 WristRelay，iPhone 上的 WristRelay Setup 只用于首次配对或换机授权，完成后可以退出。它不替代手表的 Android 系统配对，也不能从手表回复 iPhone 通知。

当前版本为 `0.10.3`。界面随系统语言显示英文或简体中文；iPhone Setup App 为 `0.1.1`。Pixel Watch 3 + iPhone 实机已经验证首次配对、ANCS 授权、Notification Source 原始事件、Control Point 属性请求、Data Source 多分片解析、Wear OS 本地通知、通知删除同步、后台自动重连，以及 `connectedDevice` 前台服务。`0.10.3` 让同一 ANCS 会话内已显示的同一条通知静默更新；iPhone 真正发布的新通知仍会正常提醒。

**开始使用：** [按文档手动安装](#构建-wear-os-app)，或在 Codex 等能运行本地命令的编码助手中打开克隆后的仓库，输入：

> 请读取 `skills/wristrelay-install/SKILL.md`，帮我安装 WristRelay，把 Pixel Watch 连到 iPhone，并用一条真实通知验收。

[安装技能](skills/wristrelay-install/SKILL.md)会指导助手检查工具、构建、安装，并在需要你确认手机或手表上的系统提示时说明具体步骤。也可以直接把它当作安装清单。

## 为什么包含一个 iOS App

iPhone 的“设置 → 蓝牙”只能执行系统提供的通用配对，无法替第三方配件发起带 ANCS 要求的 CoreBluetooth 连接。WristRelay Setup 使用 Apple 提供的 `CBConnectPeripheralOptionRequiresANCS` 建立首次连接，并通过 `ancsAuthorized` 和授权更新回调判断系统是否真的授权了 ANCS。

它不读取或转发通知，也不连接网络。首次设置时请保持它在前台，直到手表已经显示 ANCS Notification Source 和 Data Source 都订阅成功；设置完成后无需让 iOS App 常驻。

## 连接架构

```text
Pixel Watch / WristRelay                    iPhone / WristRelay Setup
────────────────────────                    ──────────────────────────
启动 GATT Server
广播 ANCS Service Solicitation
广播 WristRelay Onboarding UUID  ────────>  按精确 UUID 扫描（不猜设备）
                                  <────────  RequiresANCS=true 连接
取得实际入站 BluetoothDevice        <─────  读取 WristRelay/1 并写入 PAIR/1
验证配对命令后 createBond()          <─────>  iOS 系统配对与通知授权
等待 BOND_BONDED
在同一 peer 上打开 GATT Client      ──────>  iPhone GATT / ANCS
订阅 GATT Service Changed
发现并订阅 ANCS NS / DS          <────  真实 8 字节通知事件
Control Point 串行请求通知属性    ──────>  iPhone ANCS
组装 Data Source 分片             <────  标题、正文、来源 App
发布 Wear OS 本地通知
```

重要约束：手表不扫描附近设备、不按名称或 RSSI 排序、不把 Classic Bluetooth 地址映射到 BLE 地址。目标 iPhone 只来自 WristRelay GATT Server 的真实入站连接。

## 已实现

Wear OS App：

- 可连接 BLE 广播，主广播包含 ANCS Service Solicitation，Scan Response 包含 WristRelay 私有服务 UUID；
- 广告与 Scan Response 分别为 21/18 字节，均在 legacy 31 字节限制内；
- 5 分钟首次配对窗口和 60 秒 Bond 超时；
- 私有 Onboarding GATT Service、只读身份值 `WristRelay/1` 和配对命令 `PAIR/1`；
- 只有通过身份校验的 iOS App 写入 `PAIR/1` 后才触发 Bond，普通 BLE 浏览器仅连接不会弹出配对；
- 只对实际连入的 iPhone 调用 `createBond()`，拒绝第二台入站设备；
- Bond 完成后串行执行 GATT 服务发现、Service Changed、ANCS Notification Source 和 Data Source 订阅；只有 NS/DS 都成功才显示“已订阅”；
- GATT 操作只由真实 callback 判定成功，具备超时、失败和 stale callback 防护；
- 解析并显示 ANCS Notification Source 的 8 字节事件、unsigned little-endian UID；
- 对新通知和更新事件串行写入 Control Point，请求 App Identifier、标题、副标题、正文、正文长度、日期和动作标签；
- Data Source 按字节流组装，处理任意 BLE 分片、不完整包、长度上限、严格 UTF-8、UID 和属性顺序校验；
- 把 NotificationUID 严格限制在当前 ANCS 会话内使用，不跨会话持久化；新会话仅在已知断线不超过 15 分钟、且通知日期确实落在断线窗口内时补发 `PreExisting`，否则跳过历史通知，避免 iPhone 重置 UID 后突然弹出旧通知；
- 通知详情读取失败时自动重试一次；仍失败时先发布不含正文的降级提醒，再重建 ANCS 链路；
- 将新通知/更新映射为稳定的 Wear OS notification ID，删除事件撤销对应通知，并明确标记来源为 iPhone；
- 通过 `connectedDevice` 前台服务持有 BLE Manager，使界面退出后进程不再因 cached/frozen 而漏掉 GATT callback；
- 提供“重新连接已保存的 iPhone”，只使用已验证且仍处于 Bonded 状态的精确地址，不扫描或猜测设备；
- 断线后按立即、5 秒、15 秒、30 秒、1 分钟、2 分钟、5 分钟封顶自动重连；只有 ANCS 连续稳定 10 分钟才重置退避，短暂连接不会把重试频率重新拉高；
- 直连失败时以低功耗/低发射功率恢复 ANCS solicitation 广播，至少等待 30 秒让 iPhone 入站，并用 3 分钟控制器硬件时限避免休眠时无限广播；首次人工配对仍使用前台低延迟模式；
- 手表唤醒时每 10 分钟只读取 Notification Source / Data Source CCCD 验证订阅，不再对健康描述符重复写入；另用 30 分钟低功耗、Doze-aware 的非精确看门狗补足深度休眠期间 `Handler` 延迟。失效、拒绝或超时会触发完整重连，界面也可立即手动校验；
- 保存用户的自动连接意图，在手表启动完成和 App 升级后恢复前台服务；服务异常销毁时请求立即自恢复，手动“断开”则不会被自动拉起；
- iPhone 在当前 ANCS 会话内发出 Removed 事件时，按会话 UID 映射撤销对应的 Wear 通知；新会话开始时清除上一会话无法再安全映射的转发通知；
- 常驻连接通知只在可见连接文案变化时更新，不因每个 BLE 诊断字段或通知详情变化而反复调用系统 NotificationManager；
- Logcat、手表界面和两代 1 MB 轮换持久日志分别记录最近原始 ANCS 事件、最近成功发布、会话起点、订阅就绪、健康检查来源、服务生命周期与错误码。

iOS Setup App：

- 只扫描 WristRelay Onboarding UUID，不显示或选择周围设备列表；
- 连接时明确传入 `CBConnectPeripheralOptionRequiresANCS: true`；
- 读取并验证 `WristRelay/1`，避免把无关 BLE 设备当成手表；
- 监听 `didUpdateANCSAuthorizationFor`，只有“身份正确 + ANCS 已授权”才显示完成；
- 90 秒端到端超时、取消、断开和可复制诊断日志；
- 无第三方依赖、账号、Analytics、后台蓝牙或网络权限。

Apple 的 ANCS 规范说明 ANCS 可能动态发布/撤销，因此客户端应订阅 GATT Service Changed；同时 Notification Source 是必需特征，而 Control Point/Data Source 可以是可选能力。[Apple ANCS Specification](https://developer.apple.com/library/archive/documentation/CoreBluetooth/Reference/AppleNotificationCenterServiceSpecification/Specification/Specification.html)

## 工程结构

```text
app/                                      # Wear OS App
└── src/main/java/io/github/ancsprobe/
    ├── MainActivity.kt                   # 权限和系统入口
    ├── MainViewModel.kt                  # UI/BLE 状态编排
    ├── WristRelayApplication.kt          # 进程级 BLE/日志依赖
    ├── AncsConnectionService.kt          # connectedDevice 前台服务
    ├── ReconnectReceiver.kt              # 开机/升级恢复
    ├── AncsHealthCheckReceiver.kt        # 休眠期间订阅看门狗
    ├── AncsHealthCheckScheduler.kt       # Doze-aware 非精确闹钟
    ├── ancs/                             # ANCS UUID、请求编码与流式解析
    ├── ble/
    │   ├── WristRelayBleManager.kt       # 广播、入站连接、Bond、ANCS
    │   ├── WristRelayUuids.kt            # 双端私有协议常量
    │   ├── GattOperationQueue.kt         # callback 驱动串行队列
    │   └── BleConnectionState.kt         # 可观察状态与诊断快照
    ├── data/PeerPreferences.kt           # 精确 peer、自动连接意图与一次性断线边界
    ├── logging/AppLogger.kt               # 内存 + 持久日志
    ├── notification/WatchNotificationPublisher.kt
    └── ui/MainScreen.kt                  # Wear Compose 单屏 UI

ios/WristRelaySetup/                      # iOS 首次设置 App
├── WristRelaySetup.xcodeproj/
├── WristRelaySetup/
│   ├── WristRelaySetupApp.swift
│   ├── ContentView.swift
│   ├── BluetoothOnboardingManager.swift
│   ├── WristRelayProtocol.swift
│   └── Info.plist
└── WristRelaySetupTests/
```

## 构建 Wear OS App

要求：JDK 17、Android SDK Platform 36。

```bash
./gradlew testDebugUnitTest assembleDebug lintDebug
```

APK：

```text
app/build/outputs/apk/debug/app-debug.apk
```

如果 ADB 报 `more than one device/emulator`，先列出设备，再明确指定手表序列号：

```bash
adb devices -l
adb -s WATCH_SERIAL install -r app/build/outputs/apk/debug/app-debug.apk
```

无线调试端口会变化，请以 Pixel Watch“开发者选项 → 无线调试”当前显示的地址为准。

## 构建并安装 iOS Setup App

要求：iOS 17 或更新版本，以及支持该机型和 iOS 版本的 Xcode。若旧版 Xcode 无法准备新机型，先查看 [Apple 的兼容性表](https://developer.apple.com/xcode/system-requirements)。

1. 用 Xcode 打开 `ios/WristRelaySetup/WristRelaySetup.xcodeproj`；
2. 选择 `WristRelaySetup` target → Signing & Capabilities；
3. 在 Team 中选择自己的 Apple Account / Personal Team；设置自己唯一的 Bundle Identifier；从已安装的版本升级时，使用原来的 Team 和 Bundle Identifier；
4. 连接并选择自己的 iPhone，点击 Run；
5. iPhone 若提示 Developer Mode 或信任开发者，按系统引导完成。受组织管理的 iPhone 可能不允许信任个人开发签名，请向管理员确认。

仅在自己的 iPhone 上测试不要求付费开发者会员。Apple 官方说明普通 Apple Account 可以通过 Xcode 做真机测试；Personal Team 的 provisioning profile 有效期为 7 天，过期后需要重新构建安装。发布到 App Store 或分发给其他用户才需要 Apple Developer Program。[Apple: Choosing a Membership](https://developer.apple.com/support/compare-memberships/)

## 首次真机验证

完整的分阶段通过标准和失败日志要求见 [首次实机测试清单](docs/REAL_DEVICE_TEST.md)。

开始前：Pixel Watch 保持与 Android 手机正常连接，iPhone 蓝牙开启。无需打开 iPhone 的“设置 → 蓝牙”设备列表。

1. 手表打开 WristRelay，授予“附近设备”和“通知”权限；
2. 手表点“开始 iPhone 配对（5 分钟）”；
3. iPhone 打开 WristRelay Setup，点“查找并连接 WristRelay”；
4. 双端若出现系统配对/数字确认提示，核对后确认；
5. iOS App 只有在“设备身份：已验证”和“ANCS 授权：已授权”后才显示“设置完成”；
6. 手表应依次显示 `BOND_BONDED`、ANCS 已发现、Notification Source 和 Data Source 已订阅；
7. 让 WristRelay 退到后台并锁定 iPhone，再制造一条真实通知；手表应出现带标题、正文和 `iPhone · 来源 App` 标记的本地通知；
8. 删除该 iPhone 通知时，对应的手表通知应被撤销。

若此前测试留下失效 Bond，请先在 iPhone 和 Pixel Watch 的系统蓝牙设置中分别忽略/解除对应记录，再进行一次干净测试。App 内“清除连接记录”只清除诊断引用，不会绕过系统删除 Bond。

## 诊断

手表端界面可直接“复制完整诊断日志”。ADB 也可以读取：

```bash
adb -s WATCH_SERIAL logcat -v time -s 'ANCS/BLE'

adb -s WATCH_SERIAL exec-out run-as io.github.ancsprobe \
  cat files/wristrelay-diagnostics-v2.log > wristrelay-diagnostics-v2.log
```

需要关注的成功序列：

```text
WristRelay advertising started
GATT server inbound link ... CONNECTED
LE bond state ... -> BOND_BONDED
ANCS GATT onServicesDiscovered status=0
iPhone GATT Service Changed subscribed
ANCS Notification Source subscribed successfully
ANCS Data Source subscribed successfully
ANCS subscription health check passed without redundant CCCD writes
ANCS Notification Source raw[.. .. .. .. .. .. .. ..] length=8
Requesting ANCS attributes uid=...
ANCS details complete uid=... watchNotificationPosted=true
ANCS connected-device foreground service started
```

iOS App 内的“本次日志”会记录精确扫描、连接、身份读取和 ANCS 授权变化，可长按选择复制。

## 验证范围

首次配对、后台通知转发、通知删除同步和自动重连已在早期版本的 Pixel Watch 3 + iPhone 上实测。新版图标、语言资源和重复提醒行为的验证步骤见 [实机测试清单](docs/REAL_DEVICE_TEST.md)。

## 常驻连接提示

后台持续监听 BLE notification 使用 Android 的 `connectedDevice` 前台服务，因此系统必须保留一条 ongoing notification。它使用独立的低重要性“iPhone 连接状态”Channel，不发声、不振动、不显示角标；真实 iPhone 通知使用另一个高重要性 Channel。手表 App 内的“连接常驻提示设置”可打开该 Channel 的系统设置，按系统允许的范围将它最小化或关闭，而不影响“iPhone 通知”Channel。

## 当前未实现 / 未完成实机验证

- 多次离开蓝牙范围、iPhone 重启后的自动退避重连长期实测；
- Pixel Watch 重启后的新增开机恢复路径实测；
- 关闭无线调试后的多日功耗、低功耗重连和 CCCD 只读健康校验实测；
- App Store / TestFlight 分发。

## 隐私

两端 App 不向服务器传输数据，也不含分析 SDK。iOS Setup App 不读取通知内容。Wear OS App 通过加密 BLE 接收通知标题和正文，由手表系统显示。0.10.3 起，新的持久日志不记录通知标题、正文或原始 Data Source 内容；旧版日志保留在本机，不进入新版的日志导出。导出的诊断仍可能包含设备名称、BLE 地址、通知 UID、应用标识和时间，请先检查再分享。

手表的配对记录和诊断文件均排除在 Android 备份和设备迁移之外。手动复制诊断时，系统会按敏感内容处理剪贴板预览。

## License

Apache License 2.0，见 [LICENSE](LICENSE)。
