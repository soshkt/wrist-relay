# WristRelay 首次实机测试

这份清单用于 Pixel Watch 3 + Android 手机 + iPhone 的首次 ANCS 链路验证。一次只执行一个阶段；任一阶段失败时停止，保存双端日志，不反复扫描或随机点击设备。

## 参与设备

- Pixel Watch 3：安装 WristRelay `0.10.3`（versionCode 19）；
- Android 手机：继续保持与 Pixel Watch 的正常 Wear OS 系统连接；
- iPhone：iOS 17 或更新版本，安装 WristRelay Setup；
- Mac：运行 Xcode 和 ADB，负责安装与保存日志。

## 阶段 0：清理旧测试状态

只清理过去 WristRelay 实验留下的 iPhone/手表配对记录，不要解除 Pixel Watch 与 Android 手机的系统配对。

1. iPhone 打开“设置 → 蓝牙”。若存在旧的 Pixel Watch、WristRelay 或此前实验产生的手表记录，点信息按钮并“忽略此设备”。
2. Pixel Watch 打开“设置 → 连接 → 蓝牙”。若存在旧 iPhone 记录，解除该记录。
3. iPhone 和手表蓝牙保持开启。
4. iPhone 不需要停留在系统蓝牙设备列表。

通过标准：双端都没有本次实验的旧 Bond，Android 手机与 Pixel Watch 的原连接仍正常。

## 阶段 1：启动手表配对窗口

1. 在 Pixel Watch 打开 WristRelay。
2. 首次运行时允许“附近设备”和“通知”。App 不请求位置权限。
3. 点“开始 iPhone 配对（5 分钟）”。只点一次。
4. 手表应显示：
   - 状态：`等待 iPhone App 连接`；
   - 配对服务：`是`；
   - GATT：`SERVER_LISTENING`。

通过标准：上述三个状态同时出现。若广播启动失败，停止并导出日志。

## 阶段 2：iOS App 精确连接

1. iPhone 打开 WristRelay Setup，并允许蓝牙权限。
2. 点“查找并连接 WristRelay”。只点一次。
3. iOS App 会按私有 Service UUID 精确扫描，不会显示周围设备列表。
4. 正常状态顺序：
   - 正在查找 WristRelay；
   - 正在连接手表；
   - 正在验证手表；
   - 设备身份：已验证；
   - 配对握手：已接受。

通过标准：身份和配对握手都显示成功。若 90 秒超时，停止并保留 iOS App 的“本次日志”。

## 阶段 3：系统 LE 配对与 ANCS 授权

1. 收到系统配对提示后，在 iPhone 和 Pixel Watch 上确认。
2. 若出现六位数字，确认双端数字一致后再接受。
3. 不要在 iPhone 的系统蓝牙列表中手工点击其他设备。
4. iOS App 应最终显示：
   - 设备身份：已验证；
   - 配对握手：已接受；
   - ANCS 授权：已授权；
   - 设置完成。
5. Pixel Watch 应最终显示：
   - Bond：`BOND_BONDED`；
   - Service Changed：是（若 iPhone 未公开该特征，日志会明确说明并继续）；
   - ANCS：是；
   - Notification Source：是。
   - Data Source：是。

通过标准：iOS 的 ANCS 已授权，并且手表的 Notification Source 已订阅。在手表确认订阅前保持 iOS App 在前台。

## 阶段 4：真实通知事件

1. 锁定 iPhone 屏幕。
2. 从另一台设备向 iPhone 发送一条短信、微信或其他会产生系统通知的消息。
3. 不要使用 WristRelay 内部模拟数据；项目没有模拟成功路径。
4. WristRelay 可以留在后台；Pixel Watch 应弹出带标题、正文和 `iPhone · 来源 App` 标记的通知。
5. 打开 WristRelay 后，“最近事件”应显示 Notification UID、标题和 8 字节 Raw 值，详情队列最终回到 0。
6. 日志成功标志：

```text
ANCS Notification Source subscribed successfully
ANCS Data Source subscribed successfully
ANCS subscription health check passed without redundant CCCD writes
ANCS Notification Source raw[.. .. .. .. .. .. .. ..] length=8
Requesting ANCS attributes uid=...
ANCS details complete uid=... watchNotificationPosted=true
```

通过标准：至少一个真实 iPhone 通知完成“原始事件 → 属性响应 → Wear 本地通知”，且 App 在后台时仍能收到。

### 0.10.3 回归测试

- 让同一条仍在 iPhone 通知中心的通知更新。若它保持同一 ANCS UID，手表应更新内容且不再次响铃或振动；在手表侧清掉通知后再更新也应保持静默。
- 让 iPhone 发送一条新通知（即使标题和正文一样）。不同 UID 仍应正常提醒；清除 iPhone 通知后，手表上的对应通知仍应消失。
- 分别用英文、简体中文打开双端 App，检查配对按钮、诊断、权限说明、通知频道名称和桌面图标。

### 已完成的基线实测

Pixel Watch 3 / Wear OS API 37 上已观测到以下真实成功序列：新通知 UID 的 Control Point 写入返回 `GATT_SUCCESS`，Data Source 响应分成 4 个 BLE notification 到达，组装后识别来源 App、标题和正文，最终记录 `watchNotificationPosted=true`。同时系统确认 `AncsConnectionService` 保持 `connectedDevice` 前台服务状态。

通知删除也已实测：iPhone 从通知中心移除通知后发出 `EventID=2`，WristRelay 按相同 NotificationUID 取消对应手表通知。

自动重连基线已实测：先将 WristRelay 退到后台，再关闭并重新开启 iPhone 蓝牙。手表记录到 `REMOTE_USER_TERMINATED_CONNECTION` 后立即启动自动重连，在未打开 App、未点击手动连接的情况下恢复 16-byte 加密，并约 16 秒内重新完成 Notification Source 与 Data Source 订阅。

仍需继续覆盖的路径：ANCS 稳定 10 分钟后才重置重连退避；直连失败后的低功耗/3 分钟硬件限时广播；唤醒时 10 分钟 CCCD 只读校验和深度休眠时 30 分钟非精确看门狗；常驻连接通知去重；手表重启和 App 更新后的前台服务恢复。

## 失败时收集什么

不要立即重试。记录双端最后状态，并收集：

- 手表“复制完整诊断日志”；
- iOS App 展开的“本次日志”；
- 漏通知的大致发生时间（不必立刻打开任一 App）；
- 是否出现过系统配对提示；
- 双端是否确认了相同数字；
- iOS 的 `ANCS 授权` 值；
- 手表的 Bond、GATT、ANCS、Notification Source 值。

ADB 持久日志：

```bash
adb -s WATCH_SERIAL exec-out run-as io.github.ancsprobe \
  cat files/wristrelay-diagnostics-v2.log > wristrelay-diagnostics-v2.log
```

判定时以日志中的原始 callback/status 为准，不以截图中的设备名称或 RSSI 推测原因。
