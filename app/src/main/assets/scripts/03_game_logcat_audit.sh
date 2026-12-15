#!/system/bin/sh
# @title 应用 Logcat 异常审计
# @desc 收集目标包名最近的 Error / ANR / Fatal 崩溃日志并发送给 AI 代理分析
# @param PKG_NAME|目标包名|com.rtshell.aiworkbench

PKG="${PKG_NAME:-com.rtshell.aiworkbench}"
PROXY_URL="${AI_PROXY_URL:-http://127.0.0.1:18080}"
MODEL="${AI_ACTIVE_MODEL:-gpt-4o-mini}"

echo "=== 正在采集包名 [$PKG] 的异常日志 ==="
PID=$(pidof "$PKG" 2>/dev/null | awk '{print $1}')
echo "当前 PID: ${PID:-未运行}"

LOGS=$(logcat -d -t 400 *:E 2>/dev/null | grep -E "$PKG|FATAL|ANR|Crash" | tail -n 60)
if [ -z "$LOGS" ]; then
    echo "未在最近 logcat 中发现匹配 [$PKG] 的错误日志。"
    exit 0
fi

echo "$LOGS"
echo ""

if command -v curl >/dev/null 2>&1; then
    echo "=== 正在发送日志摘要给 AI 代理分析 ==="
    ESCAPED_LOGS=$(printf '%s' "$LOGS" | sed 's/\\/\\\\/g; s/"/\\"/g' | tr '\n' ' ' | cut -c 1-3500)
    PAYLOAD="{\"model\":\"$MODEL\",\"stream\":false,\"messages\":[{\"role\":\"system\",\"content\":\"你是Android系统与崩溃分析工程师，请用中文给出根因和修复建议。\"},{\"role\":\"user\",\"content\":\"包名: $PKG\n日志片段:\n$ESCAPED_LOGS\"}]}"
    curl -sS -m 60 -X POST "$PROXY_URL/v1/chat/completions" \
        -H "Content-Type: application/json" \
        -d "$PAYLOAD"
    echo ""
fi
