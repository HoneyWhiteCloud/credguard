#!/system/bin/sh
export SKIPUNZIP=0

if [ "$ARCH" != "arm64" ]; then
  abort "! CredGuard 仅支持 arm64 (aarch64) 设备，当前架构: $ARCH"
fi

ui_print "- 检查内核 BPF / Tracing 支持..."
if [ ! -d /sys/fs/bpf ]; then
  ui_print "! 警告: 未检测到 /sys/fs/bpf，部分 eBPF 功能可能受限"
fi

if [ ! -d /sys/kernel/tracing ] && [ ! -d /sys/kernel/debug/tracing ]; then
  ui_print "! 警告: 未检测到 tracefs，TracePoint 探针可能无法挂载"
fi

DATA_DIR="/data/adb/credguard"
mkdir -p "$DATA_DIR"
if [ ! -f "$DATA_DIR/config.toml" ]; then
  cp "$MODPATH/config.toml" "$DATA_DIR/config.toml"
  ui_print "- 已初始化默认配置到 $DATA_DIR/config.toml"
else
  ui_print "- 保留已有配置 $DATA_DIR/config.toml"
fi

if [ -d "$MODPATH/bin" ]; then
  set_perm_recursive "$MODPATH/bin" 0 0 0755 0755
fi
set_perm "$MODPATH/action.sh" 0 0 0755
set_perm "$MODPATH/service.sh" 0 0 0755
set_perm "$MODPATH/uninstall.sh" 0 0 0755

ui_print "- CredGuard 纯后端守护模块安装完成"
ui_print "- 请搭配 CredGuard 控制端 App 管理规则并接收实时告警"
ui_print "- 日志路径: $DATA_DIR/events.jsonl"
