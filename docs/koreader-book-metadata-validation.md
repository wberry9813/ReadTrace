# KOReader 封面进度与读完状态验证

本文记录封面与状态接入阶段；后续自动刷新见[自动刷新与 Leaf5 验证](koreader-auto-refresh-validation.md)。

2026年11月28日，`codex/koreader-book-metadata` 在已验证的独立 KOReader 来源上接入当前进度、在读/读完/搁置标记，以及自定义图片与 EPUB 封面。Leaf5 已保留数据覆盖安装。测试版本仍为1.0.6（109），未合入 main 或 release，未发布。

## 元数据与身份规则

阅读时长仍只取 statistics.sqlite3 的原始逐页记录。本次为统计书籍保留可选的 book.md5；缺少该字段的兼容数据库仍可统计，但不会按同名书猜测进度和状态。

通过 KOReader 的 history.lua、只读副本中的 bookinfo_cache.sqlite3 路径索引及这些路径所在目录定位旁路文件，不全盘递归。支持书籍同目录的 .sdr、集中 docsettings、已知采样身份对应的 hashdocsettings。跳过 .stversions 等隐藏同步历史目录；正常 KOReader .old 备份可在主文件不可用时回退，主文件与自己的备份同时有效时优先主文件。旧版编码 history 目录及所有非标准存放方式不在本阶段支持范围内。

匹配依据是 KOReader partialMD5，不依据书名相似度。文件存在时，以 KOReader 相同位置采样当前文件，核对旁路身份，防止原路径已被替换成另一本书。多个不同路径对应同一身份时，不猜测哪份副本代表当前状态。身份无法确认、缺少旁路状态或解析失败时保留未知。采样规则依据[KOReader util.partialMD5](https://github.com/koreader/koreader/blob/master/frontend/util.lua)，不是全文件MD5。

Lua 文件只按字面量表解析，支持字符串转义、长字符串、注释、数字、布尔值、nil及嵌套表；不执行 Lua、表达式或函数。双次读取核对内容；大小、嵌套深度和节点数量设有上限。不会从批注文本中的“status”字样提取状态。

## 进度和读完状态

进度取顶层 percent_finished，仅接受0至1之间的有限数值，当前显示百分比。状态只取 summary.status：reading为在读、complete为读完、abandoned为搁置，未知值不推断。手动读完不强行改写进度，100%也不会强行改成读完。这与[KOReader 独立读取状态和百分比的规则](https://github.com/koreader/koreader/blob/master/frontend/ui/widget/booklist.lua)对应。

统计壁纸及月历显示当前旁路快照，不能视为历史当天状态。最新阅读进度需要 KOReader 落盘，因此仍建议退出当前书籍后再手动刷新。

KOReader 状态筛选独立保存在 koreader_reading_filter_mode，默认全部，微信/Neo/混合的 reading_filter_mode 不被改写。仅在读只显示明确 reading，排除搁置、读完及未知；仅已读完只显示明确 complete。筛选影响展示书目，不缩减周期总时长，也不会把缺少统计记录的其它已读完书籍加入书单。

## 封面范围

优先读取旁路目录 cover.jpg、cover.jpeg、cover.png或cover.webp；其次读取已核验身份的 EPUB。EPUB解析container.xml和OPF清单，支持EPUB3 cover-image及EPUB2 cover元数据，并兼容标准XML实体。不执行文档脚本，不加载网络资源或外部DTD，不解压到书籍目录。

书籍原文件读取前后核对大小与修改时间。XML单项上限1MiB、图片压缩内容上限8MiB、图像最多3200万像素，按768像素最大边采样解码。损坏、不可读、未支持的图片或格式回退书名占位，不伪造真实封面。可读路径缓存中的ignore_cover标记为Y时会跳过封面。

bookinfo_cache的封面是Zstd压缩后的BlitBuffer，不能直接当成JPEG。本阶段只把该库用于路径及封面忽略偏好索引，不添加原生解压依赖；MOBI、PDF等格式当前只支持自定义图片封面。相关结构见[官方封面缓存模块](https://github.com/koreader/koreader/blob/master/plugins/coverbrowser.koplugin/bookinfomanager.lua)。

月历继续支持经典堆叠和圆角卡片。真机发现圆角模板不应复用经典堆叠的倒序数组，已在 KOReader 适配段修正为取所选排序第一本；旧来源绘制与排序不改。主书卡片可显示封面、状态与百分比。

## 自动验证

53项测试通过，0失败、0跳过：原有40项，加上Lua字面量解析4项和元数据9项。覆盖：

- 显式读完优先于进度，12%手动读完和100%仍在读分别识别，搁置不算在读或读完。
- 无效进度、未知状态、缺少旁路、同名不同身份、路径文件被替换、同身份多副本冲突。
- .stversions不参与状态读取，主文件优先于自己的.old备份。
- 批注中的伪status、表达式、函数、重复键、未闭合内容及过深嵌套被拒绝。
- 源统计库与旁路内容不变，原始时长与状态筛选独立。
- EPUB清单封面、自定义图片覆盖、标准XML实体，以及不允许远程封面和ZIP路径越界。
- KOReader独立筛选不改写其它来源的原筛选设置。

Release、R8及lintVital构建通过，arm64-v8a和armeabi-v7a APK均生成；未新增第三方依赖。

## Leaf5 真实结果

设备Leaf5、Android13、KOReader v2026.03。所有读取经 App 自身完成，ADB只用于安装、界面操作与取回报告和PNG；未使用root或run-as，未修改用户阅读标记。真实数据、含个人书名的截图和日志保存在本机 `/private/tmp/readtrace-koreader-metadata-OIveVf/`，不纳入Git。

| 对照项 | 真实结果 |
| --- | --- |
| 全历史统计 | 9本、4,857条、126,029秒，保持不变 |
| 统计书籍身份核验 | 8本可匹配，其中7本有当前旁路状态和进度 |
| 当前状态和进度 | 7本明确在读；其中1本100%仍在读，其余为7%、5%、3%、3%、1%、0% |
| 无法确认状态 | 2本：一本只剩其它缓存而无当前旁路，另一本为缺少状态旁路的MOBI |
| 统计书籍真实封面 | 6本可读，解码尺寸分别为294x420、433x588、448x640、433x588、360x521、500x700 |
| 真实读完样本 | 元数据索引中另外5本complete，进度均100%；不在9本统计书单内，未自动插入壁纸 |
| 仅已读完统计书单 | 显示0本，保持126,029秒；100%在读书未误收 |
| 全部统计书单 | 显示Top5，未知书保留；100%书显示在读，50秒短记录保留 |
| 8月月历 | 2本、4,823条、124,969秒，10天有记录；一本真实封面、一本缺图占位 |

App诊断显示全历史元数据索引23本，其中22本有身份可识别的旁路文件，5本读完。统计库中缺失的身份不按标题补齐。12%手动读完和搁置情形通过隔离单元样本验证，未为了真机测试修改用户书籍状态。

最终圆角月历按“最近打开”在8月11日显示对应真实封面，主书卡片显示当前在读、进度1%及本月累计45秒。经典模板也能混合堆叠真实图片和书名占位；两种模板总时长保持一致。

## 刷新隔离与恢复

相对本阶段基线 f59595b，AutoRefreshConfig、Worker、Scheduler、Runtime及ScreenOffMonitorService均无修改；KOReader仍没有新增监听、调度或重试入口。读取模块沿用手动后台调用。

恢复原混合来源、最近30天、圆角卡片、Top5、启用落库及SCREEN_OFF模式和1分钟间隔，并把自定义日期恢复为原5月21日至6月11日。KOReader独立筛选恢复为全部，其它来源筛选保留原设置。

最终包真实熄屏进入Dozing。13:02:13，Worker识别MIXED/CALENDAR并按原规则跳过熄屏联网；13:02:43解锁后触发预热，首次DNS失败，原3秒重试后第二次成功；13:02:51完成network+db月历保存，fallback=false，Worker成功结束。未调整触发时机、最小间隔或网络重试。

statistics.sqlite3、bookinfo_cache.sqlite3、history.lua和本轮29份旁路文件，共32个源文件，SHA-256前后完全相同。完整源哈希、两种月历PNG、筛选PNG、诊断报告及压缩日志留在本轮本机临时目录；不提交个人书名和书籍原文件。

## 用户验证重点

在KOReader正常退出书籍后，手动刷新 App，核对当前进度与KOReader读完标记；测试仅在读、仅已读完、全部三个筛选；核对月历排序和封面。缺失旁路或不支持格式仍会占位，不能据此判断读完。KOReader仍只手动刷新、独立于混合来源，自动刷新接入继续留到后续阶段。
