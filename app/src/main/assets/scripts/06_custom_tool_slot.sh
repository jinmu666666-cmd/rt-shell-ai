#!/system/bin/sh
# @title 自定义工具扩展槽
# @desc 预留给用户自定义调试与自动化工具的干净扩展模板
# @param TARGET_PKG|目标包名|com.rtshell.aiworkbench
# @param EXTRA_ARGS|附加参数|--verbose

PKG="${TARGET_PKG:-com.rtshell.aiworkbench}"
ARGS="${EXTRA_ARGS:-}"

echo "=== 自定义工具扩展槽 ==="
echo "TARGET_PKG: $PKG"
echo "EXTRA_ARGS: $ARGS"
echo "WORK_DIR: ${WORK_DIR:-$(pwd)}"
echo "AI_PROXY_URL: ${AI_PROXY_URL:-http://127.0.0.1:18080}"

# 在此处添加你自己的只读诊断或自动化命令
echo "提示: 可在脚本编辑器中修改此模板，接入你自己的分析工具链。"
echo "=== 执行完毕 ==="
