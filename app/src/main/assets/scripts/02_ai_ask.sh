#!/system/bin/sh
# @title AI 命令行问答
# @desc 通过本地 127.0.0.1 AI 代理向当前激活模型提问
# @param QUESTION|提问内容|请简述如何排查 Android 应用 ANR 问题

PROXY_URL="${AI_PROXY_URL:-http://127.0.0.1:18080}"
MODEL="${AI_ACTIVE_MODEL:-gpt-4o-mini}"
Q="${QUESTION:-请简述如何排查 Android 应用 ANR 问题}"

if ! command -v curl >/dev/null 2>&1; then
    echo "[错误] 需要 curl 命令才能调用 AI 代理"
    exit 1
fi

ESCAPED_Q=$(printf '%s' "$Q" | sed 's/\\/\\\\/g; s/"/\\"/g' | tr '\n' ' ')
PAYLOAD="{\"model\":\"$MODEL\",\"stream\":false,\"messages\":[{\"role\":\"user\",\"content\":\"$ESCAPED_Q\"}]}"

echo ">>> 请求模型: $MODEL ($PROXY_URL/v1/chat/completions)"
curl -sS -m 60 -X POST "$PROXY_URL/v1/chat/completions" \
    -H "Content-Type: application/json" \
    -d "$PAYLOAD"
echo ""
