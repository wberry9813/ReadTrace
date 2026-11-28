# Leaf5 每日定时排查与验证

本文保留 KOReader 先行修复阶段的记录；后续 Neo、微信读书与混合来源的每日调度修复见[全来源每日调度验证](all-sources-daily-alarm-validation.md)。

2026年11月28日，`codex/leaf5-daily-alarm` 解除 Leaf5 上阅迹壁纸自身 UID 层残留的后台运行限制，并将 KOReader 每日调度独立出来。最终真机在 App 后台进程已结束、设备休眠的条件下，14:29:00.185收到系统定时，14:29:01.657自动保存统计壁纸，并安排次日任务。

本轮保留 KOReader 每日功能。它仅使用系统已允许的定时能力，条件不足时明确显示“未安排”，不会退回宽延迟窗口。Neo、微信读书和混合来源保留原重复定时与刷新流程；共同界面去掉“推荐”和“适合稳定更新”，明确系统可能延后。真机结论限本轮 Leaf5 短期测试，不等同于整夜、所有固件或被冻结后的保证。

## 根因与对照

设备 Leaf5、Android13，固件 `2026-09-28_15-24_4.2.3-rel_0928_656b72278`，USB 保持连接。测试前来源为微信读书、最近30天圆角月历、SCREEN_OFF、1分钟间隔、每日22:30，保留原设置作恢复依据。

| 检查阶段 | 应用层后台操作 | UID 层后台操作 | 结果 |
| --- | --- | --- | --- |
| 原始状态 | 未单独允许 | RUN_ANY_IN_BACKGROUND: ignore | 电池页“受限”，系统拒绝注册 |
| 系统电池页选“无限制” | RUN_ANY_IN_BACKGROUND: allow | 仍为 ignore | 14:05:07仍拒绝注册 |
| 清理本应用 UID 残留限制 | allow | 不再禁止 | 原 Scheduler 注册成功，出现 RTC_WAKEUP 任务 |

文石自启动原本已允许，阅迹壁纸未被冻结，优化页后台持续运行原为5分钟；这些文石设置均未改动。Android 电池页改成无限制后，`dumpsys alarm` 已显示应用豁免，但 UID 禁止仍优先生效。不能仅凭设置页显示“无限制”判断后台正常。

本机修复只针对阅迹壁纸执行：

```sh
adb -s 6db35e65 shell cmd appops get com.dmer.neoreaderrecords RUN_ANY_IN_BACKGROUND
adb -s 6db35e65 shell cmd appops set --uid com.dmer.neoreaderrecords RUN_ANY_IN_BACKGROUND allow
```

未对其它应用操作、未使用 root、未修改系统全局调度配置。普通 App 无权自行清除这一系统限制，所以没有在刷新代码中加入自授权或隐藏接口。Android 对后台“受限”应用的任务限制见[官方说明](https://developer.android.com/develop/background-work/background-tasks/bg-work-restrictions)。

## 实际定时与休眠延迟

排查时原实现为 `AlarmManager.setInexactRepeating(RTC_WAKEUP, first, INTERVAL_DAY, pendingIntent)`。解除 UID 限制后，22:30任务正常出现；临时改为14:12并选择 KOReader，在14:10:35前退到桌面后休眠，没有手动发送应用广播或强制执行 Worker。

`dumpsys alarm` 显示任务已注册，14:12为最早时间，窗口为18小时。14:12:44时任务仍待执行，系统下一次内核唤醒安排在18:10，而不是14:12。这个窗口是该固件的实测，不能概括为所有 Android 设备都延后18小时。

14:13:04通过电源键唤醒，随后打开 App，原任务真实投递：

| 时间 | 事件 |
| --- | --- |
| 14:13:06.918 | AutoRefreshAlarmReceiver 收到 AUTO_DAILY_REFRESH |
| 14:13:06.962 | Worker 启动，reason=daily_alarm |
| 14:13:06.971 | KOReader 接受 DAILY 任务 |
| 14:13:08.350 | 月历保存成功，fallback=false |

真实原库在10月30日至11月28日没有记录，因此本次为0本、0条、0秒空月历。图片已取回核对。这个结果证明注册与执行恢复，不能证明无人工唤醒时准点执行。第二次把设备保持亮屏、App 退到后台，14:18任务到14:19:15仍未投递，继续显示18小时窗口。[Android 定时文档](https://developer.android.com/develop/background-work/services/alarms)明确区分非精确调度与精确定时，省电限制下投递可延后。

## KOReader 独立每日调度

新增 `koreader/KOReaderDailyScheduler.kt`，由调度器在来源为 KOREADER 时分发；其它来源继续执行原代码。KOReader 使用独立 PendingIntent、非导出接收器、独立 WorkManager 任务名和 Worker，不经 Neo 或微信的任务分支。关闭自动、改为熄屏或切换来源时取消 KOReader 闹钟，旧广播和过早广播不执行。

后台未受限，且系统允许精确定时时，使用 `setExactAndAllowWhileIdle` 安排单次任务；收到后先按本地日期安排下一天，再提交 KOReader 任务。Android12及以上优先使用 expedited work，配额不足按 WorkManager 规则降级；读取、失败保护与去重仍使用现有 KOReader 引擎。任务真正保存图片的时间还包含系统分发、读取和保存耗时。

未声明新权限，也不替用户授权。Leaf5 已有电池优化豁免，`canScheduleExactAlarms()` 返回 true，系统记录 `exactAllowReason=allow-listed`。这是[Android 官方允许的精确定时条件](https://developer.android.com/reference/android/app/AlarmManager#canScheduleExactAlarms())。若设备不允许该能力或后台仍受限，界面明确显示未安排及原因，解除限制后需重新保存每日时间。

开机沿用原调度入口，仅 KOReader 分支安排自己的任务。新增受保护的系统时间、时区和自身覆盖安装事件入口，为 KOReader 重新安排；原来源的任务不重排。过期或重复广播通过计划时间核验，不触发其它来源。已请求的下一次时间显示在 KOReader 运行状态中，不将它视为已成功执行。

## 无人工唤醒的真机结果

测试包为 `515f6e3` 对应 Release。使用真实原库，将 KOReader 由月历改成统计壁纸，仅保存参数，没有点刷新预览或生成壁纸；设定每日14:29。原月历 SHA-256 为 `4838f70dc3a4082e6c1b61033a8eb38e527178da46cc7f5a4ae32084df3710d8`。

退到文石桌面后，用 `am kill` 结束本应用后台进程，未使用会撤销闹钟的 force-stop；原 PID24804消失。随后电源键休眠，系统状态为 Dozing。只读检查确认内核下次唤醒为14:29:00.001，闹钟窗口0、repeatInterval0；全程没有再操作屏幕。

| 时间 | 真实系统结果 |
| --- | --- |
| 14:29:00.185 | KOReader接收定时，距计划185毫秒 |
| 14:29:00.202 | 安排11月29日14:29下一次独立定时 |
| 14:29:00.260 | KOReaderDailyWorker接受 daily_alarm |
| 14:29:00.530 | 构建真实原库的统计壁纸，0本、0条、0秒 |
| 14:29:01.657 | 成功保存，fallback=false |

执行后 PID 为25545，系统仍为 Dozing，说明后台进程由系统重新启动，保存前后都没有人工解锁。取回图片确认为统计壁纸，SHA-256变为 `13d2388735cdfbbe321e356942b3dd6e351e81d2fc45748115b91565b52cd840`。此时闹钟表只剩次日 KOReader 独立定时，没有旧的通用重复定时。设备全程连接 USB 并供电；没有据此宣称已验证整夜或脱离供电的深度待机。

## 只读权限检查入口

自动刷新区域新增“检查后台与定时权限”，读取 App 自身的 `ActivityManager.isBackgroundRestricted`、电池优化豁免和精确定时能力，并将结果记入原自动日志。提供“重新检查”和“打开应用设置”，不改权限、自动配置或任务。

Leaf5 首次检查正确显示后台未受限、电池优化已豁免。随后只对本应用短暂设置 UID 禁止，诊断变为“后台运行：受限”；通过 finally 恢复 allow，再次检查恢复正常。报告明确提示“系统已选无限制但仍受限”可能有残留限制，避免把检查结果等同于定时已注册。

## 代码与验证边界

基线快照为 `6836e3e`，只读诊断提交为 `ebc9663`，KOReader 独立调度为 `515f6e3`。通用 Scheduler 仅增加 KOReader 分发与取消，原来源分支逐字保留。Runtime、通用 Worker、通用 Receiver、ScreenOffMonitorService、微信客户端和通用壁纸生成器相对本轮基线无差异。KOReader 自动引擎只在运行状态文字中追加下一次定时信息，读取与保存规则不变。Manifest 仅增加 KOReader 接收器，没有增加权限。

`testReleaseUnitTest` 共77项，0失败、0错误、0跳过；新增9项调度测试，覆盖能力不足不降级、后台受限、关闭与切来源取消、旧广播和重复广播、日期和夏令时、覆盖安装和时区事件，以及原三种来源仍使用原重复定时与成功时钟。新增诊断用真实设备验证，不为只读界面编写镜像测试。Release 构建、R8、lintVital 通过，保留1.0.6（109）测试版本，未合入主分支或发布。

原始日志、界面 XML、图片和系统状态留在本机 `/private/tmp/readtrace-koreader-auto-RyHjoh/`，含个人数据，不入 Git。重点文件为 `daily-alarm-before-wake.txt`、`daily-appops-fixed.txt`、`daily-after-wake.png`、`background-restricted.xml`、`background-restored.xml`、`exact-before-trigger-system.txt`、`exact-after-trigger-system.txt` 与 `exact-stats-auto.png`。

## 熄屏回归与最终设备状态

恢复每日22:30并切回 SCREEN_OFF、1分钟间隔后，KOReader 次日闹钟取消。14:32:08.467原熄屏任务接受 KOReader，14:32:10.016因输入和输出未变跳过重复保存。新增每日入口没有替代或破坏该熄屏路径。

恢复圆角月历并切换 Neo，14:33:38.989熄屏，14:33:39.449原 DURATION 分支成功保存月历。切回微信读书，14:34:01.823熄屏仍跳过远程请求；14:34:06.048解锁预热被接受，后续亮屏事件按原5秒防抖跳过，原3500毫秒等待后接口返回200，14:34:11.681首次尝试成功保存微信月历。混合来源仅做单元分发回归，没有记作本轮真机结果。

最终恢复微信读书、最近30天、圆角卡片、Top5、原字体与绘图参数、启用阅读落库、原状态筛选、SCREEN_OFF及1分钟间隔。前后诊断的 `settings=` 行完全一致。KOReader 路径仍为原统计库，原库、索引和 history 三个 SHA-256 与测试前一致；没有新增测试阅读、书籍标记或临时源库。本轮修复的后台权限保留为允许状态，不恢复到原来的禁止状态。

最终闹钟表确认没有本应用每日任务残留，设备保留新测试包和成功自动生成的微信月历。补充证据为 `daily-final-auto-refresh.log`、`daily-final-debug.txt`、`daily-final-alarm.txt`、`daily-final-source.sha256` 与 `daily-final-weread-auto.png`。

## 用户验证重点

1. 在自动刷新处检查后台权限，若受限先解除限制，返回重新检查。
2. 每日模式提前设定几分钟，退到桌面观察；分别在亮屏与休眠场景验证，休眠时不要把未准点执行当作已验证成功。
3. 切回熄屏模式，分别确认 KOReader、Neo 与微信原来的熄屏和唤醒刷新继续生效。
