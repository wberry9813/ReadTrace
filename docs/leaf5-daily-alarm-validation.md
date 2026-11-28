# Leaf5 每日定时排查与验证

2026年11月28日，`codex/leaf5-daily-alarm` 定位到每日定时注册被拒的根因是阅迹壁纸自身 UID 层残留的后台运行限制。解除限制后，原 Scheduler 能成功注册，真实系统广播进入 KOReader 并保存月历。休眠时仍存在系统延后，不能视为准点唤醒功能。

本轮保留每日模式为可选功能，去掉“推荐”和“适合稳定更新”，明确“系统调度，可能延后”。若产品要求熄屏准点生成，当前每日模式不满足该要求，应另行评估独立调度方案或下线；本轮没有为准点性改动 Neo 或微信读书流程。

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

原实现仍为 `AlarmManager.setInexactRepeating(RTC_WAKEUP, first, INTERVAL_DAY, pendingIntent)`。解除 UID 限制后，22:30任务正常出现；临时改为14:12并选择 KOReader，在14:10:35前退到桌面后休眠，没有手动发送应用广播或强制执行 Worker。

`dumpsys alarm` 显示任务已注册，14:12为最早时间，窗口为18小时。14:12:44时任务仍待执行，系统下一次内核唤醒安排在18:10，而不是14:12。这个窗口是该固件的实测，不能概括为所有 Android 设备都延后18小时。

14:13:04通过电源键唤醒后，原任务真实投递：

| 时间 | 事件 |
| --- | --- |
| 14:13:06.918 | AutoRefreshAlarmReceiver 收到 AUTO_DAILY_REFRESH |
| 14:13:06.962 | Worker 启动，reason=daily_alarm |
| 14:13:06.971 | KOReader 接受 DAILY 任务 |
| 14:13:08.350 | 月历保存成功，fallback=false |

真实原库在10月30日至11月28日没有记录，因此本次为0本、0条、0秒空月历。图片已取回核对。这个结果证明注册与执行恢复，不能证明无人工唤醒时准点执行；休眠期间没有执行本身也是本轮结论。[Android 定时文档](https://developer.android.com/develop/background-work/services/alarms)明确区分非精确调度与精确定时，省电限制下投递可延后。

## 只读权限检查入口

自动刷新区域新增“检查后台与定时权限”，读取 App 自身的 `ActivityManager.isBackgroundRestricted`、电池优化豁免和精确定时能力，并将结果记入原自动日志。提供“重新检查”和“打开应用设置”，不改权限、自动配置或任务。

Leaf5 首次检查正确显示后台未受限、电池优化已豁免。随后只对本应用短暂设置 UID 禁止，诊断变为“后台运行：受限”；通过 finally 恢复 allow，再次检查恢复正常。报告明确提示“系统已选无限制但仍受限”可能有残留限制，避免把检查结果等同于定时已注册。

## 代码与验证边界

基线快照为 `6836e3e`，只读诊断提交为 `ebc9663`。本轮只增加独立诊断文件、设置页按钮与说明文字；没有改动 Scheduler、Runtime、Worker、Receiver、ScreenOffMonitorService、KOReader 自动引擎、壁纸保存代码或 Manifest，也没有增加权限。

`testReleaseUnitTest` 共68项，0失败、0错误、0跳过；新增诊断用真实设备验证，不为只读界面编写镜像测试。Release 构建、R8、lintVital 通过，保留1.0.6（109）测试版本，未合入主分支或发布。

原始日志、界面 XML、图片和系统状态留在本机 `/private/tmp/readtrace-koreader-auto-RyHjoh/`，含个人数据，不入 Git。重点文件为 `daily-alarm-before-wake.txt`、`daily-appops-fixed.txt`、`daily-after-wake.png`、`background-restricted.xml` 与 `background-restored.xml`。

## 用户验证重点

1. 在自动刷新处检查后台权限，若受限先解除限制，返回重新检查。
2. 每日模式提前设定几分钟，退到桌面观察；分别在亮屏与休眠场景验证，休眠时不要把未准点执行当作已验证成功。
3. 切回熄屏模式，分别确认 KOReader、Neo 与微信原来的熄屏和唤醒刷新继续生效。
