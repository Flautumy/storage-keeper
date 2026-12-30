# 存储优化 · Storage Keeper

**1.2.0 · Android 8.0 及以上 · 无需 Root · 本机处理**

手机空间越来越少时，可以先看哪些应用增长最快，再核对缓存、下载副本和卸载后留下的文件。扫描只读，后台不会自动删除文件。应用不申请联网权限。

[使用说明](docs/OPPO使用说明.md)　[微信空间](docs/微信空间研究.md)　[构建](#构建)　[测试记录](docs/测试记录.md)　[使用与再发布](#使用与再发布)

<p>
  <img src="docs/screens/home.png" width="29%" alt="概览与应用占用排行">
  <img src="docs/screens/wxcompare.png" width="29%" alt="微信公开文件和重复下载对照">
  <img src="docs/screens/appdelta.png" width="29%" alt="应用缓存清理前后的变化">
</p>

以上界面来自 Android 模拟器，使用合成文件和测试应用。微信分析限于系统统计及可访问的公开文件，无法读取私有聊天数据库。

| 想了解什么 | 从哪里开始 |
| --- | --- |
| 最近哪些应用增长最快 | 「应用」按增长排序，进入详情看占用趋势。需授予使用情况访问权限 |
| 微信导出的文件还有几份 | 「清理 → 微信空间 → 查找重复文件」。共享文件扫描按需申请文件权限 |
| 清理缓存后省下了多少空间 | 从应用空间页打开目标应用或系统设置，处理后返回查看变化 |
| 移错了文件怎么办 | 在回收站恢复原路径。暂存仍占空间，确认彻底删除后无法撤销 |

## 使用与再发布

本仓库公开项目源码、构建脚本、测试与文档，暂未采用开源许可证。除适用法律、GitHub 平台条款或第三方许可已授予的权利外，项目作者暂未授权他人再发布本项目的原创代码、修改版或编译安装包。

第三方内容按各自的许可使用。部分文件签名识别规则改编自 h2non/filetype，原有 [MIT 许可和署名](app/src/main/res/raw/third_party.txt) 保留。仓库不含发行签名私钥、个人数据或预编译 APK。

## 1.2.0 · 微信空间和应用分析

- 在「清理 → 微信空间」查找公开副本，或从应用详情分析其他应用。当前用户的用量来自 [StorageStats](https://developer.android.com/reference/android/app/usage/StorageStats)，「其中 · 外部缓存」已计入缓存。进入系统设置或打开目标应用前重新读取一次，返回后按同一用户、UID 和安装时间核对。这个临时对比只保留在本次页面，系统回收进程或退出页面后不保留。不能把手机整体可用空间变化全归因于一个应用。
- 按 [MediaStore 的来源字段](https://developer.android.com/reference/android/provider/MediaStore.MediaColumns#OWNER_PACKAGE_NAME) 和常见导出目录分开标注。Android 10 以下只用目录线索。系统可能隐藏或缺失来源，移动过的文件也可能失去归属。检查主共享卷的常见公共目录、当前应用的共享媒体和微信的部分旧导出路径，跳过账户目录、隐藏目录、已知缓存及数据库路径。[所有文件访问权限](https://developer.android.com/training/data-storage/manage-all-files) 也无法让本工具进入其他应用的私有目录。参见 [研究依据与取舍](docs/微信空间研究.md)。
- 只对至少 64 KiB 且包含目标应用来源的同尺寸组，做首尾预筛和完整 SHA-256 比对。同一文件身份只计一次。共享文件分析最多访问 12 万项、保留 6 万条文件记录、递归 14 层、完整散列读取预算 32 GB、展示 600 对副本和最大的 20 份。系统来源查询超过 6 万行时回退到目录推测。触及扫描上限或来源查询失败时禁止在专页选择副本。可见文件数和相同内容的字节数都不能直接换算为可回收空间。
- 微信空间没有自动勾选。可选项目仅限 Download 或 Downloads 根目录下超过 7 天、比保留件晚或同龄、文件名仅多一个数字括号后缀、内容完全相同的额外下载。要有可识别且不属于目标应用或已知聊天软件的系统来源。保留件须在标准公共目录内。保护名单、聊天路径、敏感名称、系统标记或证据变化都会限制操作。移动前重新核对两端文件和媒体状态，彻底删除前再次逐字节确认保留件。扫描结果不写入用量历史，主动暂存时才在本机回收索引保存还原所需的信息。

## 普通文件一键清理

- 扫描只读。下载根目录里超过 7 天、带括号数字后缀的 APK 必须能被系统解析，原包和副本均需超过 7 天，原包不能更新，完整 SHA-256 一致，移动和彻底删除前分别逐字节核对。相机、相册、录音、文档等目录只参与重复比对，不提供重复移除入口。
- 对主共享卷上精确包名目录或 Android/media 下的过期 Glide 写入临时文件，只认 cache/image_manager_disk_cache 中有有效 journal 和未完成 DIRTY 记录的 64 位十六进制文件名。日志和文件须达到 14 天，早于已记录的卸载，距卸载 24 小时到 90 天，且应用未重装。受保护路径、聊天应用和已知个人内容跳过。其他疑似残留仅人工核对。
- API 30 起查询系统收藏、写入和回收标记，API 29 查写入标记。API 29 起自动处理的安装包副本必须能查明来源，API 30 起两端还需完整媒体索引。未索引缓存依靠卸载和日志等多项证据，系统状态查询失败时保守跳过。厂商私有收藏未必写入 MediaStore。
- 暂存给本次操作分配单独批次，可撤销或二次确认后单独释放。兼容 1.0.x 回收记录。操作前重查保护名单、应用状态和路径。不在后台自动删除。系统清缓存走单独的确认流程，显示手机可用空间的前后差。
- 本轮独立实现规则，参考了 [Files by Google 的原件和回收站做法](https://support.google.com/files/answer/9764075)、[Czkawka 的头尾预筛选](https://github.com/qarmin/czkawka/blob/master/instructions/INSTRUCTION_CORE.md#duplicate-finder)、[fdupes 的逐字节确认](https://github.com/adrianlopezroche/fdupes/blob/master/README.md) 与 [Glide 缓存日志格式](https://github.com/bumptech/glide/blob/master/third_party/disklrucache/src/main/java/com/bumptech/glide/disklrucache/DiskLruCache.java)。没有嵌入这些项目的程序或外部服务。
- 官方接口参见 [Android 媒体查询](https://developer.android.com/reference/android/provider/MediaStore#QUERY_ARG_MATCH_TRASHED)、[外部缓存请求](https://developer.android.com/reference/android/os/storage/StorageManager#ACTION_CLEAR_APP_CACHE) 和 [应用自带的管理空间入口](https://developer.android.com/reference/android/os/storage/StorageManager#getManageSpaceActivityIntent(java.lang.String,%20int))。

## 构建

包名为 `cn.storage.keeper`，最低 API 26，编译及目标 API 36。界面和存储服务使用原生 Java 与 Android 框架。

在 Windows PowerShell 7 使用 JDK 17、Android SDK Platform 36 和 Build-Tools 36.0.0，运行以下命令。SDK 和 JDK 的路径可由参数指定，亦可使用 JAVA_HOME 和 ANDROID_HOME。当前工作目录能自动发现 .work 内的本地工具。

```powershell
.\build.ps1 -Jdk "C:\path\to\jdk17" -Sdk "C:\path\to\sdk" -Test
python .\tests\test_history.py
node .\tools\guide.cjs
```

脚本只使用本地工具。它通过 aapt2、javac、D8、zipalign 和 apksigner 生成 dist/存储优化-1.2.0.apk 和 SHA256.txt。首次在新工作区运行时，会生成独立签名，后续更新会复用 .work/keys 内的证书和随机密码。请分别在受保护的位置备份，避免共享此目录。源码包不含签名密钥。使用其他证书签名的安装包不能直接覆盖现有版本。

本项目还提供 Android Studio 的 settings.gradle 与 app/build.gradle，便于开发。交付 APK 经上述 PowerShell 构建路径验证。Android Studio 调试构建的签名与交付签名不同。

## 模块

| 文件 | 负责内容 |
|---|---|
| Monitor、MonitorJob、RemovalReceiver | 使用情况授权、按存储卷与 UID 分组、JobScheduler 定时采样、完整卸载事件、提醒 |
| History | 本地 SQLite、独立安装基线、24 小时变化与滚动历史 |
| Review、FileGuard | 只读扫描、文件头保护、卸载归属、SHA-256 去重、文件分布 |
| AppPanel、AppSources、AppReview | 微信与应用专页、系统归属、公开导出目录、跨目录内容对照、清理前后统计 |
| QuickClean、GlideEvidence | 一键清理白名单、未完成缓存核对、编号安装包与原件匹配 |
| LivePolicy、MediaSafety | 核对系统媒体标记、应用状态和保护名单 |
| Vault | 私有索引、同目录移动、原件复核、重装恢复 |
| Packing、PackJournal | 分段试压、ZIP 单文件压缩和还原、校验、空间余量保护、中断副本登记 |
| Ui、Art、MainActivity | 原生中文界面和系统设置入口 |

## 重要行为

- 应用总量按应用本体加包含缓存的数据量计算。缓存不能再次计入总量。分组显示避免共享 UID 重复计算，也不能把应用统计和公共文件统计直接相加。近 24 小时最早可用记录为增长基线。若缺少可对比的记录，改用前 36 小时内最近的一次，并在详情显示实际起点。同一应用重新安装后重新建档。15 分钟内按安装实例保留首尾点，超过两天的记录进一步降采样。30 天窗口在新采样时滚动。
- 后台使用持久化的 JobScheduler 周期任务，非精确闹钟。静默状态不做全盘扫描。卸载后按系统事件定向核查共享目录，未获授权时跳过，普通升级替换不作为卸载。实际运行时机由设备决定。提醒同类每日最多一次。
- 文件范围是主用户当前可读的主共享卷。公共相册、文档、下载和影音目录参与统计。私有目录、Android/data、Android/obb、隐藏项和符号链接不纳入普通清理。仅针对根目录或 Android/media 下精确包名目录内超过 7 天的特定临时文件提出残留建议。权限不足、应用保留数据、无法归属、格式未知等场景均可能影响结果。保护名单按路径生效。
- 普通扫描最多访问约 15 万条目录项、16 层递归、每类最多 2500 条候选，试压最多检查 240 份符合条件的新文件。达到阈值时界面标明部分结果。没有通过缓存大小推断具体文件是否可删。
- 压缩采用标准 ZIP，操作仅针对下载和文档中的闲置文件。不能透明压缩其他应用的缓存或游戏资源。归档资格在系统支持时按包查询，操作由用户进入系统完成。未申请卸载应用、无障碍或设备管理权限。
- 回收站采用原目录旁的隐藏文件夹，仍占空间。识别不到私有索引时只提供找回入口。共享存储可能被其他程序改动，不能把回收站当成备份。校验通过也无法保证文件不再被用户或其他应用需要。
- 压缩替换和去重清空时，校验字节内容后再次检查源文件和保留文件的大小、修改时间及文件系统可提供的身份信息。两个路径间的操作无法原子完成，重要内容请另行备份。中断留下的临时文件由私有记录认领，仅允许确认后移除。清除应用数据或卸载会失去临时记录。

## 开源与模型选择

参考了 [SD Maid SE](https://github.com/d4rken-org/sdmaid-se) 的工具分工和 [Material Files](https://github.com/zhanghai/MaterialFiles) 对文件系统边界的处理思路，未并入其源码及资源。FileGuard.java 移植了 [h2non/filetype v1.1.3](https://github.com/h2non/filetype/tree/v1.1.3/matchers) 的部分文件签名识别规则，MIT 许可随源码及 APK 内置，设置中可查看。

当前依据卸载事件、目录与文件头、完整内容比对、试压和实际用量变化给出建议。这些数据可验证，模型无法替代安卓权限，也不能保证判断用户意图。没有训练或下发大模型。后续若要学习个性化排序，先收集用户自愿标记、脱敏的保留和忽略反馈，单独验证误报率。模型不能作为删除依据。

## 发行边界

本项目按侧载测试环境验证。全文件访问和完整应用列表可见性均受 Google Play 政策约束，应用商店分发还需评估渠道、权限声明和审核要求。

[安卓存储统计](https://developer.android.com/reference/android/app/usage/StorageStatsManager) · [后台调度](https://developer.android.com/develop/background-work/background-tasks/persistent/getting-started/define-work) · [归档资格](https://developer.android.com/reference/android/content/pm/PackageManager#isAppArchivable(java.lang.String)) · [所有文件访问权限](https://support.google.com/googleplay/android-developer/answer/10467955) · [应用可见性](https://developer.android.com/training/package-visibility)

