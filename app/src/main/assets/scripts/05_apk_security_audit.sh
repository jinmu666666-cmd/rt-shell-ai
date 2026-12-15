#!/system/bin/sh
# @title 自有 APK 防御性安全体检
# @desc 对自有应用执行静态安全检查：debuggable、allowBackup、导出组件与签名摘要
# @param PKG_NAME|自有应用包名|com.rtshell.aiworkbench

PKG="${PKG_NAME:-com.rtshell.aiworkbench}"
echo "=== APK 防御性安全体检: $PKG ==="

APK_PATH=$(pm path "$PKG" 2>/dev/null | head -n 1 | cut -d':' -f2)
if [ -z "$APK_PATH" ]; then
    echo "[错误] 未找到已安装包: $PKG"
    exit 1
fi
echo "APK 路径: $APK_PATH"
ls -lh "$APK_PATH" 2>/dev/null

echo ""
echo "--- Package Dump 关键安全项 ---"
DUMP=$(dumpsys package "$PKG" 2>/dev/null)
echo "$DUMP" | grep -E "flags=|DEBUGGABLE|ALLOW_BACKUP|versionCode|versionName" | head -n 15

echo ""
echo "--- 导出组件检查 (exported=true / intent-filter) ---"
echo "$DUMP" | grep -E "Activity|Service|Receiver|Provider|exported=" | head -n 30

echo ""
echo "--- 签名信息 ---"
echo "$DUMP" | grep -E "signatures|signing" | head -n 10
echo "=== 安全体检完成 ==="
