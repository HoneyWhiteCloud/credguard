# CredGuard

[![CI](https://github.com/HoneyWhiteCloud/credguard/actions/workflows/ci.yml/badge.svg)](https://github.com/HoneyWhiteCloud/credguard/actions/workflows/ci.yml)
[![Release](https://github.com/HoneyWhiteCloud/credguard/actions/workflows/release.yml/badge.svg)](https://github.com/HoneyWhiteCloud/credguard/actions/workflows/release.yml)
[![Nightly](https://github.com/HoneyWhiteCloud/credguard/actions/workflows/nightly.yml/badge.svg)](https://github.com/HoneyWhiteCloud/credguard/actions/workflows/nightly.yml)

面向已 Root Android 设备（Magisk / KernelSU / ReSukiSU / APatch）的轻量级 **eBPF 内核提权监控哨兵**，采用 **「纯后端守护模块 + 独立原生 Android App」** 前后端分离架构。

> 名称含义：`Cred`（Linux 内核进程凭据 `struct cred`）+ `Guard`（哨兵守护），专注于检测内核态权限提升、容器/沙箱逃逸与提权后持久化篡改行为。

当前稳定版为 **[CredGuard v0.4.0 [E] Endorphin (Stable)](https://github.com/HoneyWhiteCloud/credguard/releases/tag/v0.4.0)**，版本码为 `4009000`。

> 从首个内啡肽稳定版开始，控制端和测试 APK 使用固定的正式签名。旧调试签名 APK 无法直接覆盖升级。请先导出日志并备份配置，再按 [升级说明](CHANGELOG.md) 操作。两个 APK 的签名证书 SHA-256 均为 `D3AC4065568B213C7121AED0EFBF013C2E3DB9718C01412CFD6F2D6FEF1845BA`。

---

## 整体架构

```mermaid
flowchart LR
    EBPF["Zero-BTF eBPF 探针 (20 Hooks)"] -->|"RingBuf (256 KiB)"| DAEMON["credguard 守护进程 (Rust / Tokio)"]
    DAEMON -->|"JSONL 审计"| LOGS["events.jsonl / baseline.json"]
    DAEMON -->|"root 显式广播 0x10000020"| APP["CredGuard App (com.credguard.app)"]
    DAEMON -->|"250/350/600/800ms 回查兜底"| SHELL["com.android.shell (AID 2000)"]
    APP -->|"su -c sh"| CLI["credguard CLI & service.sh"]
    PROBE["CredGuard 靶机 (com.credguard.probe)"] -.->|"无害 syscall / 回环 kTLS 触发"| EBPF
```

- **纯后端守护模块（无 WebUI）**：仅保留 `credguard` 静态守护进程与 `credguard.bpf.o`，兼容 **Magisk / KernelSU / ReSukiSU / APatch**；守护进程不依赖前端存活。
- **控制端 App 无网络权限**：`com.credguard.app` 不申请 `INTERNET` 权限，所有日志读取、白名单配置与状态监控均在本地完成。
- **零常驻唤醒式通知**：无需挂前台常驻通知，也无需 24 小时保活；触发高危事件时由守护进程通过 root 显式广播直接唤醒已停止的 App 接收器弹出原生通知。

---

## 核心特性

### 1. Zero-BTF eBPF 内核监控（20 个探针）

全部内核探针仅使用通用 BPF helper（`bpf_get_current_uid_gid` / `bpf_get_current_pid_tgid` / `bpf_get_current_comm` / `bpf_ktime_get_ns`），不硬编码厂商内核结构体偏移，也不强制依赖 `/sys/kernel/btf/vmlinux`：

1. **常规提权（`kretprobe/commit_creds`）**：实时捕捉普通 App（可配 `uid_min..=uid_max`）、Isolated 沙箱（`90000..=99999`）、`ADB Shell`（`2000`）与可选 `System`（`1000`）跨过 `commit_creds()` 跳变为特权 UID（`<= target_uid_max`）。
2. **DKOM 无函数调用提权兜底（`raw_syscalls:sys_exit` + `sched_process_fork/exec/exit`）**：通过 `LruHashMap`（65,536 槽位）按 `tid` 关联 `tgid` 跟踪受控线程初始 UID，即使漏洞绕过 `commit_creds()` 直接改写内核 `cred->uid`，系统调用返回时仍会被捕获。
3. **无 UID 跳变 / 后门利用链监控**：
   - **内核模块加载（`__arm64_sys_init_module` / `__arm64_sys_finit_module` / `module_load`）**：开机后任何 `.ko` 加载立即触发 `critical` 告警，抓取父进程并采集 `/proc/<pid>/fd` 目标路径，随后于 250ms 后复查 SELinux 状态。
   - **SELinux 状态篡改（`sel_write_enforce` / `selinux_status_update_setenforce`）**：结合 `selinux_poll_secs` 周期轮询兜底，实时抓出降级 Permissive 的动作。
   - **kTLS 挂载监控（`tls_init` / `tcp_set_ulp`）**：捕获 DirtyWrap 类利用内核 TLS 页缓存原语的前置准备动作。
   - **异常特权执行审计（`uid == 0` `sched_process_exec`）**：检测 `netd` / `iptables` / `crash_dump64` / `system_server` 等守护进程拉起交互式 Shell、从 `/data/local/tmp/` 等不可信路径以 `uid=0` 执行、`u:r:su:` 异常域。
   - **只读文件 SHA-256 完整性基线**：默认监控 `/system/bin/iptables`、`/system/bin/sh`、`crash_dump64`、`libc++.so` 等只读系统目标，按 `/proc/sys/kernel/random/boot_id` 持久化基线至 `baseline.json`（防进程重启洗白），并在命中 `PrivilegedExec` 时即时核验。
4. **高危系统调用采样（`kprobe/__arm64_sys_*`）**：覆盖 `io_uring_setup`、`userfaultfd`、`bpf`、`ptrace`、`memfd_create`、`perf_event_open`、`unshare`、`splice`，内置 ART/Zygote 启动降噪与按 `(event, uid, comm)` 的限流合并。

### 2. 防冻结、防漏报的三层唤醒机制

- **守护进程脱离 Freezer**：`service.sh` 启动脚本将自身及 `credguard` 子进程迁移至根 cgroup（`/sys/fs/cgroup/cgroup.procs` 及 v1 控制器），并设置 `oom_score_adj = -999`，同时清理残留/被冻结旧实例。
- **开机自豁免后台限制**：`service.sh` 自动将通知目标 App（默认 `com.credguard.app`）加入 `deviceidle whitelist`、授权 `RUN_IN_BACKGROUND` / `RUN_ANY_IN_BACKGROUND`，并将待机桶设为 `active`，在不常驻后台的前提下确保冷启动广播零延迟拉起。
- **非阻塞阶梯回查 + Shell 自动兜底**：守护进程以 `uid=0` 发送带 `FLAG_RECEIVER_FOREGROUND | FLAG_INCLUDE_STOPPED_PACKAGES`（`0x10000020`）的显式广播唤醒 App 内非导出 `AlertReceiver`。若收到 `result=0` 且 `fallback` 开启，则在独立异步任务中按 `250ms / 350ms / 600ms / 800ms` 阶梯轮询 `cmd notification list`——确认已入队则不重复弹窗；确实未能弹出或 App 未安装/被禁用时，自动降级为 `AID_SHELL (2000)` 执行 `cmd notification post` 补发兜底通知。

### 3. 原生 Android 控制端 App（`com.credguard.app`）

- **Material 3 + Monet 动态取色**：自适应盾牌桌面图标（含 Android 13+ Monochrome 单色图标）、Android 12+ 原生开屏衔接动画、双通知通道（`credguard_critical` / `credguard_info`，点击通知直达日志页并自动去除冗余标题前缀）。
- **精简与专家模式**。默认显示总览、防护和日志，在设置中打开专家模式后可使用以下四页。
  - **总览**：实时状态、RSS/OOM/cgroup/SELinux/探针数展示，启停重启、全链路测试通知、重建完整性基线、`免电池优化` 一键配置与最近高危告警。
  - **范围**：**严格 / 均衡 / 极简** 三档颗粒度预设、UID 范围与提权边界（`uid_min..uid_max`、`target_uid_max`）、全探针与 8 类高危 syscall 开关、可选攻击面 `sysctl` 收敛开关（`enable_hardening`）。
  - **策略**：通知等级/标签模式/冷却时间/包名/Shell 降级配置、限流与轮询周期、提权与系统调用白名单芯片编辑器。
  - **日志**：**事件 / 按应用 / 守护日志** 三段式视图；通过 `PackageManager` 解析 `UID → 真实应用名称、包名与图标`，支持按应用分组查看事件时间线、搜索过滤、复制 JSON 与一键将 UID 加入提权白名单。

- **配置和外观**。保存前会提示仅保存、热重载或重新挂载。可通过系统文件选择器导出配置与外观，导入草稿后审核。设置中还提供设备诊断和厂商后台管理指引。

### 4. 独立无害测试靶机 App（`com.credguard.probe`）

- 体积约 **256 KB** 的独立测试靶机，内嵌静态 Rust 探针二进制 `libprobe_bin.so`（`probe-bin`）。
- 可从真实普通应用沙箱（`uid >= 10000`, `u:r:untrusted_app`）触发无害系统调用（`memfd_create`、`userfaultfd`、`ptrace`、`splice`、`bpf`、`unshare`、`perf_event_open`、`io_uring_setup`）、本地 `127.0.0.1` 回环 `kTLS` 挂载以及可选的 `su -c id` 提权验证。
- 每项探测均运行在带 5 秒超时的独立隔离子进程中，Android `seccomp` 拦截返回 `SIGSYS (exit=159)` 也不会影响靶机主进程。

---

## 目录结构

```text
credguard/
├── Cargo.toml                  # Rust workspace（credguard / credguard-common / probe-bin）
├── build.sh                    # 一键编译 eBPF + arm64 守护进程（可选 --build-probe）并打包 ZIP
├── LICENSE                     # GPL-3.0
├── README.md
├── credguard-common/           # no_std 共享事件结构（48B Event）与 UidFilter 判定逻辑
├── credguard-ebpf/             # Zero-BTF eBPF 内核探针（aya-ebpf）
├── credguard/                  # 单线程 Tokio 守护进程（aya + epoll + 完整性/SELinux + 唤醒通知）
├── probe-bin/                  # 供靶机 App 调用的静态无害系统调用/回环 kTLS 触发器
├── module/                     # Magisk / KernelSU / APatch 纯后端模块模板（含 service.sh 与默认 config.toml）
└── android/
    ├── app/                    # CredGuard 控制端与原生通知 App（Kotlin + Compose + Material 3）
    └── probe/                  # CredGuard 靶机独立测试 App（com.credguard.probe）
```

---

## 运行环境与安装

### 环境要求
- Android 12+（`minSdk = 31`）、`arm64-v8a` 设备
- 已使用 **Magisk / KernelSU / ReSukiSU / APatch** 获取 Root 权限
- 内核支持 eBPF RingBuf（上游 Linux 5.8 起，厂商可能回移）、`CONFIG_BPF_SYSCALL=y`、`CONFIG_KPROBES=y`、`CONFIG_TRACEPOINTS=y`

### 安装步骤
1. 在 Root 管理器中刷入模块刷机包 `dist/credguard-v0.4.0.zip` 并**重启手机**。
2. 安装控制端 `dist/credguard-app-v0.4.0-release.apk`。
3. 打开 **CredGuard** App：
   - 在 Root 管理器中为 `CredGuard` 授予 Root 权限；
   - 授予通知权限后，可点击 **「测试通知」** 验证从守护进程直达系统通知栏的完整链路。
4. *(可选)* 安装 `dist/credguard-probe-v0.4.0-release.apk`（**CredGuard 靶机**）验收普通 App（`uid >= 10000`）的高危行为捕获与「按应用」时间线归因，验收完毕可直接卸载。

---

## 从源码编译

### 1. 编译纯后端模块（WSL / Linux）

在 WSL 跨盘编译时，将 `CARGO_TARGET_DIR` 设为 Linux 原生目录（如 `/tmp`）可显著提升速度。

```bash
# 1) 安装 bpf-linker（若未安装）
curl -fsSL https://github.com/aya-rs/bpf-linker/releases/latest/download/bpf-linker-x86_64-unknown-linux-musl.tar.zst -o /tmp/bpf-linker.tar.zst
tar --zstd -xf /tmp/bpf-linker.tar.zst -C ~/.cargo/bin && chmod +x ~/.cargo/bin/bpf-linker

# 2) 安装 arm64 musl 静态目标（零 NDK 编译；若已配置 ANDROID_NDK_HOME 则优先使用 NDK）
rustup target add aarch64-unknown-linux-musl

# 3) 运行单元测试与 Clippy 检查
CARGO_TARGET_DIR=/tmp/credguard-target cargo clippy --workspace --all-targets -- -D warnings
CARGO_TARGET_DIR=/tmp/credguard-target cargo test --workspace

# 4) 构建 eBPF + 用户态守护进程，并打包 module ZIP（加上 --build-probe 可同步更新靶机 libprobe_bin.so）
CARGO_TARGET_DIR=/tmp/credguard-build ./build.sh --build-probe
```

产物位于 `dist/credguard-v0.4.0.zip`（如开启 `--build-probe`，会同时产出 `android/probe/src/main/jniLibs/arm64-v8a/libprobe_bin.so`）。

### 2. 编译 Android 控制端与靶机 APK

```bash
cd android
./gradlew :app:assembleRelease :probe:assembleRelease :app:testDebugUnitTest
```

Release 构建默认开启 R8 代码与资源收缩（未配置正式发布签名时默认沿用 debug 签名以方便本地覆盖安装，正式分发请替换为自己的签名配置）。

---

## 常用数据路径与 CLI

后端数据与运行时文件统一存放在 `/data/adb/credguard/`（权限 `0700` / `0600`）：

| 路径 | 用途 |
| :--- | :--- |
| `/data/adb/credguard/config.toml` | 主配置文件（可通过 App 可视化编辑并热重载） |
| `/data/adb/credguard/events.jsonl` | 安全审计事件流（超 `max_log_bytes` 自动轮转为 `events.jsonl.1`） |
| `/data/adb/credguard/daemon.log` | 守护进程运行日志与探针挂载记录 |
| `/data/adb/credguard/baseline.json` | 只读文件 SHA-256 基线缓存（按 `boot_id` 校验） |
| `/data/adb/credguard/credguard.pid` | 当前运行守护进程 PID |
| `/data/adb/credguard/enable_hardening` | 存在该文件时在启动时应用 `io_uring` / `userfaultfd` / `perf_event` 收敛 `sysctl` |

常用守护进程子命令：

```sh
/data/adb/modules/credguard/bin/credguard --check-env
/data/adb/modules/credguard/bin/credguard --test-notify
/data/adb/modules/credguard/bin/credguard --dump-config-json
/data/adb/modules/credguard/bin/credguard --reset-baseline
```

---

## 发布通道与自动化工作流（Neuro-Channel Release Spec）

本项目严格遵循 **Neuro-Channel Release Spec** 神经递质六通道命名规范（底层 Git Tag 严格使用标准 SemVer，表层 Release 标题与紧凑徽章并列展示自定义名称与标准渠道锚点）：

| 代号 | 中文名 | 英文名 | 对应标准渠道 | Git Tag 规则 | GitHub Release 属性 |
| :---: | :--- | :--- | :--- | :--- | :--- |
| `[A]` | 肾上腺素版 | `Adrenaline` | Hotfix（应急热修复） | `vX.Y.(Z+1)` 或预发布顺延 | 按基线决定（正式补丁为 `Release`，预发布热修为 `Pre-release`） |
| `[C]` | 皮质醇版 | `Cortisol` | Canary（金丝雀） | `vX.Y.Z-alpha.0.YYYYMMDD` / `canary` | `Pre-release` |
| `[M]` | 褪黑素版 | `Melatonin` | Nightly（每夜构建） | `vX.Y.Z-alpha.YYYYMMDD` / `nightly` | `Pre-release`（每日 02:00 UTC+8 自动构建） |
| `[D]` | 多巴胺版 | `Dopamine` | Preview（预览版） | `vX.Y.Z-beta.N` / `vX.Y.Z-rc.N` | `Pre-release` |
| `[E]` | 内啡肽版 | `Endorphin` | Stable（稳定版） | `vX.Y.Z` | `Latest Release`（自动同步 `update.json` 与 `CHANGELOG.md`） |
| `[S]` | 血清素版 | `Serotonin` | LTS（长期支持版） | `vX.Y.Z`（`lts/vX.Y` 分支） | `Release`（独立维护线，不覆盖 `Latest`） |

- **CI 门禁（`.github/workflows/ci.yml`）**：自动校验 LF 换行符、ShellCheck、Neuro-Channel 规范自测、`cargo fmt`/`clippy`/`test`、eBPF + `aarch64` 静态二进制 16KB 页对齐与剥离状态、Android 单元测试/Lint 及 `com.credguard.app` 零 `INTERNET` 权限安全门禁。
- **正式发布（`.github/workflows/release.yml`）**：推送 `v*` 标签或手动触发（支持 `dry_run` 预检与通道选择）后，自动同步多端版本号与 `versionCode`、构建全套 4 件产物（模块 ZIP + 控制端 APK + 靶机 APK + `SHA256SUMS.txt`）、生成 GitHub SLSA Build Provenance 构建溯源证明，并在发布稳定版后通过 `.github/workflows/sync-update-json.yml` 自动签名提交更新 `update.json` 与 `CHANGELOG.md`。
- **APK 发布签名**。在仓库 Secrets 中配置 `ANDROID_KEYSTORE_BASE64`、`ANDROID_KEYSTORE_PASSWORD`、`ANDROID_KEY_ALIAS`、`ANDROID_KEY_PASSWORD` 。稳定版要求四项齐全，并在本仓库校验两个 APK 的正式签名证书。

---

## 定位说明与开源协议

- **与隐私/沙箱隔离工具的关系**：与专注于读取隐私追踪和应用沙箱隔离（Jail）的工具（如 [Big Brother](https://github.com/lihenggui/bigbrother)）相比，CredGuard 专注于更底层的 **内核提权利用链、LKM、kTLS 与系统完整性入侵检测**，两者面向不同安全层面，可并行配合使用且 CredGuard 不依赖 LSPosed 或 BTF。
- **合规声明**：本项目仅用于自有设备安全防护、授权漏洞防御验证及 Linux/Android 内核安全研究，请勿用于任何未授权用途。
- **开源协议**：遵循 [GNU General Public License v3.0](LICENSE)。
