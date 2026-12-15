#!/system/bin/sh
# @title 性能与温控采样
# @desc 周期性采样目标进程的 CPU、内存占用与设备温度
# @param PKG_NAME|目标包名|com.rtshell.aiworkbench
# @param SECONDS|采样时长(秒)|5

PKG="${PKG_NAME:-com.rtshell.aiworkbench}"
DURATION="${SECONDS:-5}"
COUNT=0

echo "=== 开始采样 [$PKG]，时长 ${DURATION}s ==="
while [ "$COUNT" -lt "$DURATION" ]; do
    COUNT=$((COUNT + 1))
    TS=$(date '+%H:%M:%S' 2>/dev/null || echo "$COUNT")
    PID=$(pidof "$PKG" 2>/dev/null | awk '{print $1}')
    if [ -n "$PID" ]; then
        STAT=$(ps -p "$PID" -o pid,pcpu,rss,name 2>/dev/null | tail -n 1)
    else
        STAT="进程未运行"
    fi
    TEMP=$(cat /sys/class/thermal/thermal_zone0/temp 2>/dev/null | head -n 1)
    echo "[$TS] $STAT | thermal0=${TEMP:-N/A}"
    sleep 1
done

echo ""
echo "--- 内存摘要 (dumpsys meminfo) ---"
dumpsys meminfo "$PKG" 2>/dev/null | head -n 20 || echo "无权限或进程未启动"
echo "=== 采样结束 ==="
