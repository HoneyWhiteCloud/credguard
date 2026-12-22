# CredGuard Redesign（人机交互改版）

本目录存放 **CredGuard 控制端 App 的新版 UI** 及其配套的**守护进程改动**。原有的 `android/` 与 `credguard/` 不做任何修改，方便对比与回退。

> 改版依据：《CredGuard Android App 人机交互（HCI）审查与优化方案》。本轮实现了第一阶段（P0）的全部 7 项，以及第二、三阶段中的部分关键项（见下文「本轮改动清单」）。

## 目录结构

```text
redesign/
├── README.md                 # 本文件
├── android/                  # 新版控制端 App（独立 Gradle 工程，仅含 :app 模块）
│   └── app/src/main/
│       ├── kotlin/com/credguard/app/...      # 在原代码基础上修改
│       └── res/values*/strings_redesign.xml  # 新增文案（en / zh-CN / zh-TW），与原 strings.xml 分离
├── backend/                  # 守护进程改动（独立 Cargo workspace）
│   ├── Cargo.toml            # 独立 workspace，通过路径复用根目录的 credguard-common
│   ├── Cargo.lock
│   ├── build-daemon.sh       # 交叉编译 aarch64 静态守护进程 → redesign/dist/credguard
│   └── credguard/            # credguard 守护进程 crate（已加入 event_id）
└── dist/                     # 构建产物（已被 .gitignore 忽略）
```

- `applicationId` 仍为 `com.credguard.app`：守护进程的广播目标是这个包名，新版 App 会**覆盖安装**旧版。
- eBPF 探针（`credguard-ebpf`）和 `credguard-common` 没有改动，继续沿用根目录的实现。

## 本轮改动清单

### 守护进程（`backend/credguard`）

| 改动 | 位置 |
| :--- | :--- |
| 每条 JSONL 记录新增 `event_id` 字段（格式 `<守护进程启动毫秒 hex>-<计数器 hex>`，重启后不会重复） | `logger.rs` `JsonlLogger::next_event_id` |
| 唤醒广播新增 `--es event_id <id>`，通知与日志记录一一对应 | `notify.rs` `NotifyMeta.event_id` |
| 4 处写日志的位置（提权/系统调用事件、诊断事件、SELinux 状态切换、完整性篡改）都会**先分配 ID，再发通知、写记录** | `main.rs` |
| 新增单元测试 `event_ids_are_unique_and_prefixed` | `logger.rs` |

**兼容性**：`event_id` 是新增的可选字段。旧版 App 会忽略未知的 JSON 字段和广播 extra；新版 App 遇到旧记录（没有 `event_id`）时，会改用内容哈希生成稳定 key。

### 控制端 App（`android/app`）

**P0（全部完成）**

| # | 问题 | 改法 |
| :-: | :--- | :--- |
| 1 | 返回键直接丢弃草稿 | 新增 `BackHandler`：非总览 Tab 先回到总览；有草稿时弹出「保存 / 放弃并退出 / 继续编辑」。草稿和当前 Tab 写入 `SavedStateHandle`，进程被杀后可以恢复并提示 |
| 2 | 测试通知静默保存草稿 | 有草稿时弹出「先保存再测试 / 用已保存配置测试 / 取消」 |
| 3 | 白名单芯片点击即删除 | 只有尾部 × 才能删除；删除后显示「撤销」（只回滚这一项，不影响之后的其他编辑）。输入框会提示「已存在 / 必须以 / 开头 / 请输入数字」 |
| 4 | 不可逆操作没有确认 | 重建基线（存在未处理的篡改告警时列出文件，按钮改为「仍然重建」）、清理已放行历史、清空事件（显示条数和高危数，提供「先导出」）、停止守护进程，统一使用 `ConfirmRequest` 对话框 |
| 5 | 放行 UID 一键生效 | 确认对话框显示应用图标、名称、包名、UID、提权次数和风险提示；撤销提示不会再被其他消息顶掉 |
| 6 | 日志列表 key 含序号 | 改用 `EventRecord.key`（优先 `event_id`，否则内容哈希 + 重复序号），展开状态改用 `rememberSaveable` |
| 7 | Root 检测 4 秒超时 | 首次检测最长等待 30 秒，超过 0.8 秒时显示「正在等待 Root 授权…」；区分拒绝、超时、找不到 su 三种情况，横幅和 Snackbar 都提供「重新检测」 |

**其他已完成项**

- **通知直达事件**：点击通知后自动切到日志页、清除可能遮挡的筛选条件、滚动到对应事件并展开、高亮 1.8 秒；如果事件已不在缓冲区，给出提示。总览页「最近高危」条目也能直达具体事件。
- **反馈**：顶部进度条下方显示当前操作文案（`busyMessage`）；Snackbar 改为队列，不再互相覆盖；错误使用 error 配色并延长显示时间，提供「重试」或「复制详情」；常见 Root 错误翻译成易懂的说明；测试通知结果改为人话，Shell 降级时附带「一键优化唤醒」。
- **配置编辑**：底部保存条显示「N 项配置未保存」，并提示保存会重启守护进程；增加跨字段校验（`uid_min ≤ uid_max`；完整性文件和放行可执行文件必须是绝对路径。可疑执行前缀允许 `memfd:` 这类非路径值，因此不做此项校验），不合法时保存按钮置灰并显示原因；切换预设后显示「已应用『X』，修改了 N 项」并可撤销。
- **数字输入框**：输入过程中不再被强制改写；超出范围时保留用户输入并标红，同时阻止保存；输入框下方常驻显示允许范围。
- **日志页**：「已放行」与「隐藏已放行」不再能同时选中；空状态区分「没有事件」和「被筛选隐藏」（附「清除筛选」）；「按应用」时间线截断处改为「查看全部 N 条」按钮。
- **剪贴板**：复制内容标记为敏感（Android 13+ 剪贴板预览不显示）；超过 20 万字符时引导改用导出。
- **通知权限**：只自动请求一次；之后根据系统是否还能弹窗，选择弹出权限框或跳转设置页（不再同时打开两个界面）。
- **其他**：设置入口移到右上角；切换 Tab 后保留各页滚动位置；`SettingSwitchRow` 改为单个 `toggleable(Role.Switch)` 节点；切换语言同步到后端时会提示结果。

## 构建

### App

```powershell
cd redesign/android
.\gradlew.bat :app:assembleDebug :app:testDebugUnitTest :app:lintDebug
# 产物：redesign/android/app/build/outputs/apk/debug/app-debug.apk
```

`local.properties`（SDK 路径）是从根目录 `android/` 复制过来的，已被忽略，不会提交。

### 守护进程（WSL / Linux）

```bash
cd redesign/backend
cargo fmt --all -- --check
CARGO_TARGET_DIR=/tmp/credguard-redesign-target cargo clippy --all-targets -- -D warnings
./build-daemon.sh            # 先跑主机单元测试，再交叉编译 → redesign/dist/credguard
```

## 在设备上验证

1. 替换守护进程（需要 Root）：
   ```sh
   adb push redesign/dist/credguard /data/local/tmp/credguard
   adb shell su -c 'cp /data/local/tmp/credguard /data/adb/modules/credguard/bin/credguard && chmod 0755 /data/adb/modules/credguard/bin/credguard && sh /data/adb/modules/credguard/service.sh'
   ```
2. 安装 App：`adb install -r redesign/android/app/build/outputs/apk/debug/app-debug.apk`（如果旧版使用不同签名，需要先卸载）。
3. 建议的验收路径：
   - 用靶机 App 触发一次高危事件，点击通知，确认会定位并高亮这条事件；
   - 在「范围」页修改几项后按返回键，确认弹出未保存提示；
   - 在「策略」页删除一个白名单芯片，点击撤销后应恢复；
   - 点击总览页的「重建基线」，确认弹出确认框。

> [!NOTE]
> 本目录**没有**修改版本号（App `versionName` / 守护进程 `version` 仍为 `0.4.0-beta.1`）。合并回主线并发版时，请按 Neuro-Channel 规范先确定通道（建议 `[D]` 多巴胺版 · Preview，如 `v0.4.0-beta.2`）再统一递增。

## 后续计划（尚未实现）

- 告警「已读 / 已处理」状态、日志 Tab 未读徽章、总览 Hero 态势化
- 独立的事件详情页（人类可读的事件名、解释和处置动作：打开应用信息、强制停止、卸载）
- 通知操作按钮、通知分组、锁屏隐私版本（`setPublicVersion`）
- 常驻 root shell，或把一次刷新的全部读取合并成单次 su 调用
- 日志工具栏吸顶、守护日志按行渲染并支持搜索
- 首次使用就绪清单、保存前的逐项 diff 预览、自适应布局（NavigationRail）
