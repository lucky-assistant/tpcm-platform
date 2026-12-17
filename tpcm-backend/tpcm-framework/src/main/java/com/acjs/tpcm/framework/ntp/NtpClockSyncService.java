package com.acjs.tpcm.framework.ntp;

import com.acjs.tpcm.framework.config.TpcmProperties;
import com.acjs.tpcm.framework.scheduler.QuartzManageUtils;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.stereotype.Service;

import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * 预留功能：NTP 系统时钟同步与宿主机时间篡改侦测服务（默认关闭）
 * <p>
 * 主要能力与边界：
 * 1. 双时钟差值侦测：启动时记录挂钟基准 {@code wallMillis} 与单调基准 {@code nanoTime}，
 *    后台每 10 秒比对挂钟与 {@code System.nanoTime()} 流逝差值；偏差超阈值时记录推算的物理时间至 {@code SECURITY_LOGGER}；
 * 2. 纯 Java SNTP 四时间戳测算：支持主备白名单 NTP 源并校验 Stratum 层级（拒绝 Stratum >= 16 的无效源）；
 * 3. 异常偏差熔断保护：单次偏移超出 {@code maxAllowOffsetMs}（默认 24 小时）或目标年份早于 2025 年时拒绝自动改时；
 * 4. 参数化调用系统校时命令：通过 {@link LocalDateTime} 定长格式化字符串经 {@link ProcessBuilder} 参数数组传入
 *    （Linux 执行 {@code sudo -n timedatectl set-time} 与 {@code sudo -n hwclock -w}；Windows 执行 {@code cmd /c}），不拼接原始用户输入；
 * 5. 联动刷新 Quartz：修改系统挂钟后重置双时钟基线，并调用 {@link QuartzManageUtils#rescheduleAllActiveTriggers()} 重对齐活跃触发器。
 * </p>
 */
@Service
@ConditionalOnExpression("${tpcm.ntp.enabled:false} or ${tpcm.ntp.tamper-detect-enabled:false}")
public class NtpClockSyncService {

    private static final Logger secLog = LoggerFactory.getLogger("SECURITY_LOGGER");
    private static final DateTimeFormatter OS_DATETIME_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static final DateTimeFormatter WIN_DATE_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd");
    private static final DateTimeFormatter WIN_TIME_FMT = DateTimeFormatter.ofPattern("HH:mm:ss");

    /**
     * NTP 1900 纪元至 Unix 1970 纪元的固定秒差（2208988800L）
     */
    private static final long NTP_UNIX_EPOCH_OFFSET_SEC = 2208988800L;

    private final TpcmProperties properties;
    private final QuartzManageUtils quartzManageUtils;

    private record ClockBaseline(long wallMillis, long nanoTime) {
    }

    private volatile ClockBaseline clockBaseline;
    private volatile long lastMeasuredNtpOffsetMs = 0L;

    private ScheduledExecutorService monitorExecutor;

    public NtpClockSyncService(
            TpcmProperties properties,
            QuartzManageUtils quartzManageUtils) {
        this.properties = properties;
        this.quartzManageUtils = quartzManageUtils;
        resetClockBaseline();
    }

    @PostConstruct
    public void startMonitor() {
        boolean ntpEnabled = properties.getNtp().isEnabled();
        boolean tamperEnabled = properties.getNtp().isTamperDetectEnabled() || ntpEnabled;
        int syncInterval = Math.max(15, properties.getNtp().getSyncIntervalSeconds());
        this.monitorExecutor = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "tpcm-ntp-anti-tamper-guard");
            t.setDaemon(true);
            return t;
        });
        if (tamperEnabled) {
            // 1. 每 10 秒运行一次本地双时钟防恶意篡改哨兵（零网络开销，支持纯断网环境独立运行）
            this.monitorExecutor.scheduleAtFixedRate(this::detectLocalClockTampering, 10, 10, TimeUnit.SECONDS);
        }
        if (ntpEnabled) {
            // 2. 按配置周期向可信白名单 NTP 服务器执行测算与系统校时
            this.monitorExecutor.scheduleAtFixedRate(this::syncWithTrustedNtpServers, 5, syncInterval, TimeUnit.SECONDS);
        }
        secLog.info("时钟安全哨兵已启动: 本地防篡改侦测={}, 远程NTP自动校时={}, 授时源={}",
                tamperEnabled, ntpEnabled, properties.getNtp().getServers());
    }

    /**
     * 本地双时钟基线比对哨兵：实时抓获人为执行 date -s 修改宿主机时间行为
     */
    private void detectLocalClockTampering() {
        try {
            ClockBaseline baseline = this.clockBaseline;
            long nowWall = System.currentTimeMillis();
            long nowNano = System.nanoTime();

            long wallElapsedMs = nowWall - baseline.wallMillis();
            long monoElapsedMs = (nowNano - baseline.nanoTime()) / 1_000_000L;
            long jumpDeltaMs = wallElapsedMs - monoElapsedMs;
            long threshold = Math.max(1500L, properties.getNtp().getDriftThresholdMs());

            if (Math.abs(jumpDeltaMs) > threshold) {
                long trueEstimatedEpochMs = baseline.wallMillis() + monoElapsedMs;
                String trueTimeStr = formatEpochMillis(trueEstimatedEpochMs);
                String tamperedTimeStr = formatEpochMillis(nowWall);

                // 记录至不可抵赖安全日志（不向全站普通低权限用户广播内部时钟架构告警，避免信息暴露）
                secLog.error("[CLOCK-TAMPER-ALERT] 侦测到宿主机系统时间发生非自然跳变/疑似人为篡改！跳变幅度={}ms | 单调推算真实时间={} | 当前系统挂钟={}",
                        jumpDeltaMs, trueTimeStr, tamperedTimeStr);

                // 重置基线防重复风暴报警；若同时启用了远程 NTP 校时则立即触发还原系统时间
                resetClockBaseline();
                if (properties.getNtp().isEnabled()) {
                    syncWithTrustedNtpServers();
                }
            }
        } catch (Exception ex) {
            secLog.warn("本地时钟防篡改巡检发生异常（已忽略本轮）: {}", ex.getMessage());
        }
    }

    /**
     * 连接可信 NTP 服务器测算时钟偏移，超阈值时执行安全熔断校验并修改操作系统时钟
     */
    public synchronized void syncWithTrustedNtpServers() {
        List<String> servers = properties.getNtp().getServers();
        if (servers == null || servers.isEmpty()) {
            return;
        }
        for (String serverHost : servers) {
            try {
                Long offsetMs = queryNtpOffsetMillis(serverHost.trim(), 3000);
                if (offsetMs == null) {
                    continue;
                }
                this.lastMeasuredNtpOffsetMs = offsetMs;
                long threshold = properties.getNtp().getDriftThresholdMs();
                if (Math.abs(offsetMs) < threshold) {
                    return; // 误差在正常允许范围内，无需改动系统时间
                }

                long targetEpochMs = System.currentTimeMillis() + offsetMs;
                LocalDateTime targetTime = LocalDateTime.ofInstant(Instant.ofEpochMilli(targetEpochMs), ZoneId.systemDefault());

                // 熔断防呆校验：拒绝小于 2025 年或超出最大允许偏差的异常授时包
                if (targetTime.getYear() < 2025 || Math.abs(offsetMs) > properties.getNtp().getMaxAllowOffsetMs()) {
                    secLog.error("[NTP-CIRCUIT-BREAKER] 授时源 [{}] 返回偏差过大 ({}ms, 目标时间={})，触发安全熔断拒绝自动改时！",
                            serverHost, offsetMs, targetTime.format(OS_DATETIME_FMT));
                    return;
                }

                if (properties.getNtp().isModifySystemClock()) {
                    boolean changed = applyOsSystemClock(targetTime);
                    if (changed) {
                        resetClockBaseline();
                        quartzManageUtils.rescheduleAllActiveTriggers();
                        secLog.info("[NTP-SYNC-OK] 已根据授时源 [{}] 将操作系统时间统一校准为 {} (修正偏差 {}ms)",
                                serverHost, targetTime.format(OS_DATETIME_FMT), offsetMs);
                    }
                }
                return;
            } catch (Exception e) {
                secLog.warn("请求 NTP 授时服务器 [{}] 失败，尝试下一个备用源: {}", serverHost, e.getMessage());
            }
        }
    }

    /**
     * 纯 JDK UDP 实现标准 SNTP (RFC 4330) 四时间戳偏移量计算
     */
    private Long queryNtpOffsetMillis(String host, int timeoutMs) throws Exception {
        byte[] reqBuf = new byte[48];
        // LI = 0, Version = 3, Mode = 3 (Client) -> 0x1B
        reqBuf[0] = 0x1B;

        InetAddress address = InetAddress.getByName(host);
        long t1 = System.currentTimeMillis();
        writeNtpTimestamp(reqBuf, 40, t1);
        byte[] sentOriginate = Arrays.copyOfRange(reqBuf, 40, 48);

        byte[] respBuf = new byte[48];
        int receivedLen;
        long t4;
        try (DatagramSocket socket = new DatagramSocket()) {
            socket.setSoTimeout(timeoutMs);
            // 绑定对端地址与端口，仅接收目标 NTP 服务器的回包
            socket.connect(address, 123);
            DatagramPacket request = new DatagramPacket(reqBuf, reqBuf.length);
            socket.send(request);
            DatagramPacket response = new DatagramPacket(respBuf, respBuf.length);
            socket.receive(response);
            receivedLen = response.getLength();
            t4 = System.currentTimeMillis();
        }

        if (receivedLen < 48) {
            secLog.warn("丢弃长度不足 48 字节的截断 NTP 响应 [host={}, len={}]", host, receivedLen);
            return null;
        }
        int li = (respBuf[0] >> 6) & 0x03;
        int mode = respBuf[0] & 0x07;
        int stratum = respBuf[1] & 0xFF;
        if (li == 3 || (mode != 4 && mode != 5) || stratum == 0 || stratum >= 16) {
            secLog.warn("丢弃无效头或未同步层级的 NTP 响应 [host={}, li={}, mode={}, stratum={}]", host, li, mode, stratum);
            return null;
        }
        if (!Arrays.equals(sentOriginate, 0, 8, respBuf, 24, 32)) {
            secLog.warn("丢弃 Originate 时间戳不匹配的疑似伪造/错乱 NTP 响应 [host={}]", host);
            return null;
        }

        long t2 = readNtpTimestamp(respBuf, 32);
        long t3 = readNtpTimestamp(respBuf, 40);
        // 标准 SNTP 时钟偏移公式：offset = ((t2 - t1) + (t3 - t4)) / 2
        return ((t2 - t1) + (t3 - t4)) / 2L;
    }

    /**
     * 跨平台零命令注入修改操作系统时间并同步写入硬件时钟（带 10 秒超时与防管道阻塞保护）
     */
    private boolean applyOsSystemClock(LocalDateTime targetTime) {
        String osName = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        try {
            if (osName.contains("win")) {
                String datePart = targetTime.format(WIN_DATE_FMT);
                String timePart = targetTime.format(WIN_TIME_FMT);
                int c1 = execCommandWithTimeout(10, "cmd", "/c", "date", datePart);
                int c2 = execCommandWithTimeout(10, "cmd", "/c", "time", timePart);
                return c1 == 0 && c2 == 0;
            } else {
                // Linux / 银河麒麟 / 统信 UOS：使用 sudo -n（非交互免密白名单）调用 timedatectl 并写回 CMOS 硬件时钟
                String formatted = targetTime.format(OS_DATETIME_FMT);
                int code = execCommandWithTimeout(10, "sudo", "-n", "/usr/bin/timedatectl", "set-time", formatted);
                if (code != 0) {
                    // 无 systemd 环境回退至 date -s
                    code = execCommandWithTimeout(10, "sudo", "-n", "/bin/date", "-s", formatted);
                }
                if (code == 0) {
                    execCommandWithTimeout(10, "sudo", "-n", "/sbin/hwclock", "-w");
                    return true;
                }
                secLog.warn("修改 Linux 系统时间返回非零状态码 ({})，请参考运维文档检查 /etc/sudoers.d/tpcm-ntp 授权", code);
                return false;
            }
        } catch (Exception e) {
            secLog.error("调用操作系统校时命令异常: {}", e.getMessage());
            return false;
        }
    }

    private int execCommandWithTimeout(long timeoutSeconds, String... command) throws Exception {
        ProcessBuilder pb = new ProcessBuilder(command);
        pb.redirectErrorStream(true);
        pb.redirectOutput(ProcessBuilder.Redirect.DISCARD);
        Process process = pb.start();
        process.getOutputStream().close();
        boolean finished = process.waitFor(timeoutSeconds, TimeUnit.SECONDS);
        if (!finished) {
            process.destroyForcibly();
            secLog.warn("执行操作系统校时命令超时({}s)，已强制终止: {}", timeoutSeconds, command[0]);
            return -1;
        }
        return process.exitValue();
    }

    private void resetClockBaseline() {
        this.clockBaseline = new ClockBaseline(System.currentTimeMillis(), System.nanoTime());
    }

    private String formatEpochMillis(long ms) {
        return LocalDateTime.ofInstant(Instant.ofEpochMilli(ms), ZoneId.systemDefault()).format(OS_DATETIME_FMT);
    }

    private void writeNtpTimestamp(byte[] buf, int offset, long epochMillis) {
        long seconds = (epochMillis / 1000L) + NTP_UNIX_EPOCH_OFFSET_SEC;
        long fraction = ((epochMillis % 1000L) * 0x100000000L) / 1000L;
        for (int i = 3; i >= 0; i--) {
            buf[offset + i] = (byte) (seconds & 0xFF);
            seconds >>= 8;
        }
        for (int i = 7; i >= 4; i--) {
            buf[offset + i] = (byte) (fraction & 0xFF);
            fraction >>= 8;
        }
    }

    private long readNtpTimestamp(byte[] buf, int offset) {
        long seconds = 0;
        for (int i = 0; i < 4; i++) {
            seconds = (seconds << 8) | (buf[offset + i] & 0xFF);
        }
        long fraction = 0;
        for (int i = 4; i < 8; i++) {
            fraction = (fraction << 8) | (buf[offset + i] & 0xFF);
        }
        return ((seconds - NTP_UNIX_EPOCH_OFFSET_SEC) * 1000L) + ((fraction * 1000L) / 0x100000000L);
    }

    public long getLastMeasuredNtpOffsetMs() {
        return lastMeasuredNtpOffsetMs;
    }

    @PreDestroy
    public void shutdown() {
        if (monitorExecutor != null) {
            monitorExecutor.shutdownNow();
        }
    }
}
