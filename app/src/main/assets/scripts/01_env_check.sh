#!/system/bin/sh
# @title 环境与代理自检
# @desc 检查 Root 权限、SELinux、CPU 架构、磁盘空间与本地 AI 代理健康状态

echo "=== RT-Shell 环境自检 ==="
echo "工作目录: ${WORK_DIR:-$(pwd)}"
echo "脚本目录: ${SCRIPTS_DIR:-$(dirname "$0")}"
echo "当前用户: $(id 2>/dev/null || whoami)"
echo "系统架构: $(uname -m 2>/dev/null) / $(getprop ro.product.cpu.abi 2>/dev/null || echo unknown)"
echo "Android版本: $(getprop ro.build.version.release 2>/dev/null || echo unknown) (API $(getprop ro.build.version.sdk 2>/dev/null || echo unknown))"
echo "SELinux状态: $(getenforce 2>/dev/null || echo unavailable)"

echo ""
echo "--- 磁盘空间 ---"
df -h "${WORK_DIR:-/data/local/tmp}" 2>/dev/null | head -n 5

echo ""
echo "--- AI 代理配置 ---"
PROXY_URL="${AI_PROXY_URL:-http://127.0.0.1:18080}"
echo "AI_PROXY_URL: $PROXY_URL"
echo "AI_ACTIVE_PROVIDER: ${AI_ACTIVE_PROVIDER:-未设置}"
echo "AI_ACTIVE_MODEL: ${AI_ACTIVE_MODEL:-未设置}"

if command -v curl >/dev/null 2>&1; then
    echo "正在请求 $PROXY_URL/health ..."
    curl -sS -m 3 "$PROXY_URL/health" && echo "" || echo "[警告] 本地 AI 代理未响应"
else
    echo "[提示] 系统未安装 curl，跳过 HTTP 健康检查"
fi

echo "=== 自检完成 ==="
