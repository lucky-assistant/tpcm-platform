package com.acjs.tpcm.common.utils;

import java.io.IOException;
import java.lang.management.GarbageCollectorMXBean;
import java.lang.management.ManagementFactory;
import java.lang.management.MemoryMXBean;
import java.lang.management.MemoryUsage;
import java.lang.management.OperatingSystemMXBean;
import java.lang.management.RuntimeMXBean;
import java.lang.management.ThreadMXBean;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.FileStore;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 服务器宿主机、指定进程与 JVM 运行态资源采集工具类（纯 JDK 原生实现，零三方原生库依赖）
 * <p>
 * 设计原则：
 * 1. 基础指标（CPU、物理内存、JVM 堆/GC/线程、磁盘空间、指定进程 PID CPU/内存）完全跨平台零三方依赖；
 * 2. 深度硬件与内核指标（网卡实时 RX/TX 带宽、磁盘 IOPS 与读写吞吐、CPU 传感器温度、硬件序列号与主板/机器指纹）
 *    专攻 Linux 生产环境，直接读取 {@code /proc} 与 {@code /sys} 内核虚拟文件，零 JNA 与原生动态库隐患；
 *    在非 Linux 开发机（macOS / Windows）上自动安全降级返回空集合或 {@code -1 / "N/A"}，绝不抛异常。
 * </p>
 */
public final class SystemResourceUtils {

    /**
     * 默认在 {@link #listDiskInfos()} 中过滤的伪文件系统/只读镜像类型（避免 squashfs 100% 占满或 devfs/tmpfs 干扰监控）
     */
    private static final Set<String> IGNORED_PSEUDO_FS_TYPES = Set.of(
            "tmpfs", "devtmpfs", "devfs", "autofs", "proc", "sysfs",
            "cgroup", "cgroup2", "squashfs", "nsfs", "debugfs", "tracefs",
            "securityfs", "fusectl", "pstore", "mqueue", "hugetlbfs",
            "rpc_pipefs", "binfmt_misc", "configfs", "ramfs"
    );

    private static final Pattern LINUX_VM_RSS_PATTERN = Pattern.compile("^VmRSS:\\s*(\\d+)\\s*kB$", Pattern.MULTILINE);
    private static final Pattern LINUX_IGNORED_DISK_DEVICE = Pattern.compile("^(loop|ram|zram|sr|fd)\\d*.*$");
    /** 判断是否处于容器内存限额（当 JVM cgroup 总内存低于宿主机 /proc/meminfo MemTotal 的 95% 时视为容器限额） */
    private static final double CONTAINER_MEM_RATIO_THRESHOLD = 0.95;
    private static final long SECTOR_BYTES = 512L;
    private static final long MIN_SAMPLE_MILLIS = 100L;
    private static final long MAX_SAMPLE_MILLIS = 5_000L;
    private static final Duration DEFAULT_CPU_SAMPLE_INTERVAL = Duration.ofMillis(300);
    private static final Duration DEFAULT_IO_SAMPLE_INTERVAL = Duration.ofMillis(500);

    private static final boolean IS_LINUX = System.getProperty("os.name", "")
            .toLowerCase(Locale.ROOT)
            .contains("linux");
    private static final boolean IS_WINDOWS = System.getProperty("os.name", "")
            .toLowerCase(Locale.ROOT)
            .contains("win");

    private SystemResourceUtils() {
    }

    // ========================================================================
    // 一、 强类型资源快照模型（直接支持 Jackson JSON 序列化）
    // ========================================================================

    /**
     * 操作系统与主机基础信息
     *
     * @param osName    操作系统名称
     * @param osVersion 操作系统版本
     * @param osArch    CPU 架构（如 x86_64 / aarch64）
     * @param hostName  主机名
     * @param hostIp    宿主机局域网 IPv4 地址
     */
    public record OsInfo(
            String osName,
            String osVersion,
            String osArch,
            String hostName,
            String hostIp
    ) {
    }

    /**
     * CPU 运行态指标
     *
     * @param logicalCores          可用逻辑核心数（容器内感知配额）
     * @param systemCpuLoadPercent  整机 CPU 使用率百分比（0.00~100.00；不可用或首次基线采样未就绪时返回 -1.0）
     * @param processCpuLoadPercent 当前 JVM 进程 CPU 使用率百分比（0.00~100.00；不可用时返回 -1.0）
     * @param systemLoadAverage     最近 1 分钟系统平均负载（不支持平台返回 -1.0）
     */
    public record CpuInfo(
            int logicalCores,
            double systemCpuLoadPercent,
            double processCpuLoadPercent,
            double systemLoadAverage
    ) {
    }

    /**
     * 宿主机（或容器）物理内存指标
     *
     * @param totalBytes    总物理内存（字节；不可用时返回 -1）
     * @param usedBytes     已用物理内存（字节；不可用时返回 -1）
     * @param freeBytes     可用物理内存（字节；不可用时返回 -1）
     * @param usagePercent  物理内存使用率百分比（0.00~100.00；不可用时返回 -1.0）
     * @param totalReadable 可读总量（如 "16.00 GB"）
     * @param usedReadable  可读已用量
     * @param freeReadable  可读可用量
     */
    public record MemoryInfo(
            long totalBytes,
            long usedBytes,
            long freeBytes,
            double usagePercent,
            String totalReadable,
            String usedReadable,
            String freeReadable
    ) {
    }

    /**
     * JVM 内存、GC 与线程运行态指标
     *
     * @param pid                当前 JVM 进程号
     * @param heapMaxBytes       堆内存最大上限（字节；未设上限时回退为 committed）
     * @param heapCommittedBytes JVM 当前已向操作系统申请的堆内存（字节）
     * @param heapUsedBytes      当前已使用堆内存（字节）
     * @param heapUsagePercent   堆内存使用率百分比（0.00~100.00）
     * @param nonHeapUsedBytes   非堆内存已用量（字节）
     * @param gcCount            累计 GC 次数
     * @param gcTimeMillis       累计 GC 停顿耗时（毫秒）
     * @param threadCount        当前活跃线程数
     * @param peakThreadCount    历史峰值线程数
     * @param startTimeMillis    JVM 启动时间戳（毫秒）
     * @param uptimeMillis       JVM 持续运行时长（毫秒）
     * @param javaVersion        当前运行时版本字符串
     * @param jvmName            JVM 虚拟机实现名称
     */
    public record JvmInfo(
            long pid,
            long heapMaxBytes,
            long heapCommittedBytes,
            long heapUsedBytes,
            double heapUsagePercent,
            long nonHeapUsedBytes,
            long gcCount,
            long gcTimeMillis,
            int threadCount,
            int peakThreadCount,
            long startTimeMillis,
            long uptimeMillis,
            String javaVersion,
            String jvmName
    ) {
    }

    /**
     * 单个磁盘分区 / 挂载点空间指标
     *
     * @param mountPath      目标路径或分区标识描述
     * @param storeName      存储设备或卷名称
     * @param fileSystemType 文件系统类型（如 ext4 / apfs / xfs / NTFS）
     * @param totalBytes     分区总容量（字节）
     * @param usableBytes    当前用户可用剩余空间（字节，已扣除系统保留块）
     * @param usedBytes      已占用空间（字节）
     * @param usagePercent   磁盘使用率百分比（0.00~100.00）
     * @param totalReadable  可读总容量
     * @param usableReadable 可读剩余空间
     * @param usedReadable   可读已用空间
     */
    public record DiskInfo(
            String mountPath,
            String storeName,
            String fileSystemType,
            long totalBytes,
            long usableBytes,
            long usedBytes,
            double usagePercent,
            String totalReadable,
            String usableReadable,
            String usedReadable
    ) {
    }

    /**
     * 指定进程（外部或当前进程）运行态与资源占用指标
     *
     * @param pid              进程 ID
     * @param parentPid        父进程 ID（不可用时返回 -1）
     * @param command          可执行程序路径
     * @param commandLine      完整启动命令行
     * @param user             进程属主用户名
     * @param alive            进程是否存活
     * @param cpuPercent       单核口径 CPU 使用率（类似 top/ps，1 个满载核心=100%；未采样或不可用返回 -1.0）
     * @param cpuSystemPercent 整机口径 CPU 使用率（按逻辑核数归一化 0.00~100.00；未采样或不可用返回 -1.0）
     * @param rssBytes         常驻物理内存 RSS（字节；不可用返回 -1）
     * @param rssReadable      可读物理内存占用（如 "128.50 MB"）
     * @param cpuTimeMillis    进程自启动累计消耗 CPU 时间（毫秒；不可用返回 -1）
     * @param startTimeMillis  进程启动时间戳（毫秒；不可用返回 -1）
     */
    public record ProcessInfo(
            long pid,
            long parentPid,
            String command,
            String commandLine,
            String user,
            boolean alive,
            double cpuPercent,
            double cpuSystemPercent,
            long rssBytes,
            String rssReadable,
            long cpuTimeMillis,
            long startTimeMillis
    ) {
    }

    /**
     * Linux 网卡实时流量与带宽指标（来源 {@code /proc/net/dev}）
     *
     * @param interfaceName  网卡名称（如 eth0 / ens33）
     * @param rxBytesTotal   累计接收总字节数
     * @param txBytesTotal   累计发送总字节数
     * @param rxBytesPerSec  实时接收速率（字节/秒）
     * @param txBytesPerSec  实时发送速率（字节/秒）
     * @param rxRateReadable 可读接收带宽（如 "2.35 MB/s"）
     * @param txRateReadable 可读发送带宽（如 "512.00 KB/s"）
     */
    public record NetworkTrafficInfo(
            String interfaceName,
            long rxBytesTotal,
            long txBytesTotal,
            long rxBytesPerSec,
            long txBytesPerSec,
            String rxRateReadable,
            String txRateReadable
    ) {
    }

    /**
     * Linux 磁盘实时 IOPS 与读写吞吐指标（来源 {@code /proc/diskstats}）
     *
     * @param deviceName        块设备名（如 sda / vda / nvme0n1）
     * @param readIops          每秒读请求数（Read IOPS）
     * @param writeIops         每秒写请求数（Write IOPS）
     * @param totalIops         每秒总 I/O 请求数（Total IOPS）
     * @param readBytesPerSec   实时读吞吐（字节/秒）
     * @param writeBytesPerSec  实时写吞吐（字节/秒）
     * @param readRateReadable  可读读速率（如 "18.40 MB/s"）
     * @param writeRateReadable 可读写速率（如 "6.10 MB/s"）
     */
    public record DiskIoInfo(
            String deviceName,
            double readIops,
            double writeIops,
            double totalIops,
            long readBytesPerSec,
            long writeBytesPerSec,
            String readRateReadable,
            String writeRateReadable
    ) {
    }

    /**
     * Linux 传感器温度指标（来源 {@code /sys/class/thermal} 或 {@code /sys/class/hwmon}）
     *
     * @param sensorName 传感器名称（如 x86_pkg_temp / cpu-thermal / coretemp）
     * @param celsius    摄氏温度（℃）
     */
    public record TemperatureInfo(
            String sensorName,
            double celsius
    ) {
    }

    /**
     * Linux 宿主机硬件标识与序列号信息（来源 {@code /sys/class/dmi/id/*}、{@code /proc/cpuinfo} 与 {@code /etc/machine-id}）
     * <p>
     * 说明：非 root 用户或容器环境下部分 DMI 序列号文件权限为 {@code 0400}，无法读取的字段会安全回退为 {@code "N/A"}。
     * </p>
     *
     * @param cpuModel      CPU 型号名称
     * @param productName   服务器/主板产品型号
     * @param productSerial 整机硬件序列号（常用于私有化部署授权指纹）
     * @param productUuid   系统硬件 UUID
     * @param boardSerial   主板序列号
     * @param machineId     操作系统唯一机器标识（{@code /etc/machine-id}）
     */
    public record HardwareInfo(
            String cpuModel,
            String productName,
            String productSerial,
            String productUuid,
            String boardSerial,
            String machineId
    ) {
    }

    /**
     * Linux 系统平均负载与调度队列指标（来源 {@code /proc/loadavg}，与 {@code uptime} 完全一致）
     *
     * @param load1m         最近 1 分钟平均负载
     * @param load5m         最近 5 分钟平均负载
     * @param load15m        最近 15 分钟平均负载
     * @param runningThreads 当前正在 CPU 上运行的调度实体数
     * @param totalThreads   系统当前总调度实体数
     */
    public record LoadAverageInfo(
            double load1m,
            double load5m,
            double load15m,
            int runningThreads,
            int totalThreads
    ) {
    }

    /**
     * Linux CPU 时间片细分使用率（来源 {@code /proc/stat}，重点包含数据库/磁盘瓶颈排查关键指标 {@code iowaitPercent}）
     *
     * @param totalUsagePercent 总 CPU 使用率（0.00~100.00）
     * @param userPercent       用户态占比（含 nice）
     * @param systemPercent     内核态占比（含 irq / softirq）
     * @param iowaitPercent     I/O 等待占比（磁盘慢时此项显著飙高）
     * @param idlePercent       空闲占比
     */
    public record LinuxCpuStatInfo(
            double totalUsagePercent,
            double userPercent,
            double systemPercent,
            double iowaitPercent,
            double idlePercent
    ) {
    }

    /**
     * Linux 生产服务器全景资源快照（单次采样窗口同步采集 CPU/网卡/磁盘 IOPS，不重复休眠）
     *
     * @param os               操作系统与主机信息
     * @param cpu              基础 CPU 指标
     * @param linuxCpuStat     Linux /proc/stat 细分 CPU 指标（非 Linux 为 null）
     * @param loadAverage      Linux 1/5/15 分钟系统负载（非 Linux 回退 1 分钟负载，5/15 分钟为 -1.0）
     * @param memory           物理内存指标（Linux 非容器按 MemAvailable 对齐 free -h；容器内自动感知 cgroup 限额）
     * @param jvm              JVM 运行态指标
     * @param disks            有效磁盘分区容量列表
     * @param networkTraffic   Linux 网卡实时带宽（非 Linux 为空列表）
     * @param diskIo           Linux 磁盘实时 IOPS 与读写吞吐（非 Linux 为空列表）
     * @param cpuTempCelsius   Linux 首选 CPU 温度（℃；非 Linux 或无传感器为 -1.0）
     * @param hardware         Linux 硬件序列号与机器指纹（非 Linux 字段为 N/A）
     * @param sampledAtMillis  采样时间戳（毫秒）
     */
    public record LinuxFullSnapshot(
            OsInfo os,
            CpuInfo cpu,
            LinuxCpuStatInfo linuxCpuStat,
            LoadAverageInfo loadAverage,
            MemoryInfo memory,
            JvmInfo jvm,
            List<DiskInfo> disks,
            List<NetworkTrafficInfo> networkTraffic,
            List<DiskIoInfo> diskIo,
            double cpuTempCelsius,
            HardwareInfo hardware,
            long sampledAtMillis
    ) {
    }

    /**
     * 服务器运行态全景资源快照
     *
     * @param os              操作系统与主机信息
     * @param cpu             CPU 指标
     * @param memory          物理内存指标
     * @param jvm             JVM 运行态指标
     * @param disks           当前有效磁盘分区列表
     * @param sampledAtMillis 采样时间戳（毫秒）
     */
    public record ServerResourceSnapshot(
            OsInfo os,
            CpuInfo cpu,
            MemoryInfo memory,
            JvmInfo jvm,
            List<DiskInfo> disks,
            long sampledAtMillis
    ) {
    }

    // ========================================================================
    // 二、 跨平台基础指标采集（CPU / 内存 / JVM / 磁盘）
    // ========================================================================

    /**
     * 判断当前运行环境是否为 Linux 操作系统
     */
    public static boolean isLinux() {
        return IS_LINUX;
    }

    /**
     * 判断当前运行环境是否为 Windows 操作系统
     */
    public static boolean isWindows() {
        return IS_WINDOWS;
    }

    /**
     * 获取当前 JVM 进程 ID
     */
    public static long getCurrentPid() {
        return ProcessHandle.current().pid();
    }

    /**
     * 获取操作系统与宿主机基础信息
     *
     * @return 操作系统与主机名/IP 信息
     */
    public static OsInfo getOsInfo() {
        String hostName = "unknown";
        try {
            hostName = InetAddress.getLocalHost().getHostName();
        } catch (Exception ignored) {
        }
        String osName = System.getProperty("os.name", "unknown");
        if (IS_LINUX) {
            String distro = readLinuxDistributionName();
            if (!distro.isEmpty()) {
                osName = distro;
            }
        }
        return new OsInfo(
                osName,
                System.getProperty("os.version", "unknown"),
                System.getProperty("os.arch", "unknown"),
                hostName,
                IpUtils.getLocalHostIp()
        );
    }

    /**
     * 读取 Linux 发行版与厂商名称（兼容 Ubuntu / 银河麒麟 Kylin V10 / 统信 UOS / openEuler / CentOS 等）
     */
    private static String readLinuxDistributionName() {
        String osRelease = readTextQuietly(Path.of("/etc/os-release"));
        if (osRelease != null && !osRelease.isBlank()) {
            String prettyName = null;
            String name = null;
            String version = null;
            for (String rawLine : osRelease.split("\\r?\\n")) {
                String line = rawLine.trim();
                if (line.startsWith("PRETTY_NAME=")) {
                    prettyName = unquote(line.substring("PRETTY_NAME=".length()));
                } else if (line.startsWith("NAME=")) {
                    name = unquote(line.substring("NAME=".length()));
                } else if (line.startsWith("VERSION=")) {
                    version = unquote(line.substring("VERSION=".length()));
                }
            }
            if (prettyName != null && !prettyName.isBlank()) {
                return prettyName;
            }
            if (name != null && !name.isBlank()) {
                return (version != null && !version.isBlank()) ? (name + " " + version) : name;
            }
        }
        for (String fallbackFile : new String[]{"/etc/kylin-release", "/etc/uos-release", "/etc/redhat-release", "/etc/system-release"}) {
            String text = readTextQuietly(Path.of(fallbackFile));
            if (text != null && !text.isBlank()) {
                return text.split("\\r?\\n")[0].trim();
            }
        }
        return "";
    }

    private static String unquote(String raw) {
        String s = raw == null ? "" : raw.trim();
        if (s.length() >= 2 && ((s.startsWith("\"") && s.endsWith("\"")) || (s.startsWith("'") && s.endsWith("'")))) {
            return s.substring(1, s.length() - 1).trim();
        }
        return s;
    }

    /**
     * 非阻塞直读 CPU 核心数、系统与进程使用率及 1 分钟平均负载（0 毫秒阻塞，适合定时轮询调用）
     * <p>
     * 提示：JVM 刚启动首次读取时可能尚未完成基线采样返回 {@code -1.0} 或 {@code 0.0}；
     * 若需一次性精确获取瞬时 CPU 使用率，请调用 {@link #sampleCpuInfo()}。
     * </p>
     *
     * @return CPU 运行态指标
     */
    public static CpuInfo getCpuInfo() {
        OperatingSystemMXBean osBean = ManagementFactory.getOperatingSystemMXBean();
        int cores = Math.max(1, osBean.getAvailableProcessors());
        double loadAvg = osBean.getSystemLoadAverage();
        double normalizedLoadAvg = loadAvg < 0.0 ? -1.0 : round2(loadAvg);

        double sysCpuPercent = -1.0;
        double procCpuPercent = -1.0;
        if (osBean instanceof com.sun.management.OperatingSystemMXBean sunBean) {
            double rawSys = sunBean.getCpuLoad();
            double rawProc = sunBean.getProcessCpuLoad();
            if (rawSys >= 0.0) {
                sysCpuPercent = clampPercent(rawSys * 100.0);
            }
            if (rawProc >= 0.0) {
                procCpuPercent = clampPercent(rawProc * 100.0);
            }
        }
        return new CpuInfo(cores, sysCpuPercent, procCpuPercent, normalizedLoadAvg);
    }

    /**
     * 带预热间隔采样瞬时 CPU 使用率（默认采样窗口 300ms，解决首次直读返回 -1.0 / 0.0 问题）
     *
     * @return 采样后的 CPU 运行态指标
     */
    public static CpuInfo sampleCpuInfo() {
        return sampleCpuInfo(DEFAULT_CPU_SAMPLE_INTERVAL);
    }

    /**
     * 带自定义采样窗口获取瞬时 CPU 使用率（采样间隔限制在 100ms ~ 5000ms 之间）
     *
     * @param interval 采样间隔
     * @return 采样后的 CPU 运行态指标
     */
    public static CpuInfo sampleCpuInfo(Duration interval) {
        long sleepMs = normalizeSampleMillis(interval, DEFAULT_CPU_SAMPLE_INTERVAL.toMillis());
        // 首次读取建立采样基线，休眠后再次读取获得真实瞬时负载
        getCpuInfo();
        sleepQuietly(sleepMs);
        return getCpuInfo();
    }

    /**
     * 获取宿主机（或容器限额内）物理内存使用情况
     * <p>
     * Linux 优先精准口径：
     * 在物理机或虚拟机 Linux 上优先读取 {@code /proc/meminfo} 的 {@code MemAvailable}（与 {@code free -h} 完全一致，
     * 避免把可回收的 Page Cache 误算为已用内存触发假告警）；若检测到处于 Docker/K8s 容器内存限额内，
     * 则自动沿用 JVM cgroup 感知值，确保反映容器真实配额。
     * </p>
     *
     * @return 物理内存指标（若无法采集则各项数值返回 -1）
     */
    public static MemoryInfo getMemoryInfo() {
        OperatingSystemMXBean osBean = ManagementFactory.getOperatingSystemMXBean();
        long jvmTotal = -1L;
        long jvmFree = -1L;
        if (osBean instanceof com.sun.management.OperatingSystemMXBean sunBean) {
            jvmTotal = sunBean.getTotalMemorySize();
            jvmFree = Math.max(0L, sunBean.getFreeMemorySize());
        }

        if (IS_LINUX) {
            long[] memInfo = parseLinuxMemInfo(readTextQuietly(Path.of("/proc/meminfo")));
            if (memInfo != null && memInfo[0] > 0L) {
                long hostTotal = memInfo[0];
                long hostAvail = Math.max(0L, Math.min(hostTotal, memInfo[1]));
                boolean inContainerLimit = jvmTotal > 0L && jvmTotal < (long) (hostTotal * CONTAINER_MEM_RATIO_THRESHOLD);
                if (!inContainerLimit) {
                    long used = hostTotal - hostAvail;
                    double percent = clampPercent(used * 100.0 / hostTotal);
                    return new MemoryInfo(
                            hostTotal,
                            used,
                            hostAvail,
                            percent,
                            FileUtils.formatReadableSize(hostTotal),
                            FileUtils.formatReadableSize(used),
                            FileUtils.formatReadableSize(hostAvail)
                    );
                }
            }
        }

        if (jvmTotal > 0L) {
            long safeFree = Math.min(Math.max(0L, jvmFree), jvmTotal);
            long used = jvmTotal - safeFree;
            double percent = clampPercent(used * 100.0 / jvmTotal);
            return new MemoryInfo(
                    jvmTotal,
                    used,
                    safeFree,
                    percent,
                    FileUtils.formatReadableSize(jvmTotal),
                    FileUtils.formatReadableSize(used),
                    FileUtils.formatReadableSize(safeFree)
            );
        }
        return new MemoryInfo(-1L, -1L, -1L, -1.0, "N/A", "N/A", "N/A");
    }

    /**
     * 获取 JVM 堆内存、非堆内存、GC 累计统计、线程数与运行时长指标
     *
     * @return JVM 运行态指标
     */
    public static JvmInfo getJvmInfo() {
        MemoryMXBean memBean = ManagementFactory.getMemoryMXBean();
        MemoryUsage heap = memBean.getHeapMemoryUsage();
        MemoryUsage nonHeap = memBean.getNonHeapMemoryUsage();

        long heapUsed = Math.max(0L, heap.getUsed());
        long heapCommitted = Math.max(heapUsed, heap.getCommitted());
        long heapMax = heap.getMax() > 0L ? heap.getMax() : heapCommitted;
        double heapPercent = heapMax > 0L ? clampPercent(heapUsed * 100.0 / heapMax) : 0.0;
        long nonHeapUsed = Math.max(0L, nonHeap.getUsed());

        long gcCount = 0L;
        long gcTimeMs = 0L;
        for (GarbageCollectorMXBean gc : ManagementFactory.getGarbageCollectorMXBeans()) {
            long count = gc.getCollectionCount();
            long time = gc.getCollectionTime();
            if (count > 0L) {
                gcCount += count;
            }
            if (time > 0L) {
                gcTimeMs += time;
            }
        }

        ThreadMXBean threadBean = ManagementFactory.getThreadMXBean();
        RuntimeMXBean runtimeBean = ManagementFactory.getRuntimeMXBean();

        return new JvmInfo(
                getCurrentPid(),
                heapMax,
                heapCommitted,
                heapUsed,
                heapPercent,
                nonHeapUsed,
                gcCount,
                gcTimeMs,
                threadBean.getThreadCount(),
                threadBean.getPeakThreadCount(),
                runtimeBean.getStartTime(),
                runtimeBean.getUptime(),
                System.getProperty("java.version", "unknown"),
                runtimeBean.getVmName()
        );
    }

    /**
     * 获取指定路径所在磁盘分区的空间使用情况（最适用于检查上传目录、日志目录、备份目录所在盘）
     * <p>
     * 若目标子目录尚未创建，自动逐级向上定位最近的已存在祖先目录，避免因目录未提前建立而抛异常。
     * </p>
     *
     * @param path 待检查的目录或文件路径（传入 {@code null} 时默认检查当前工作目录）
     * @return 该路径所在分区的磁盘空间指标
     */
    public static DiskInfo getDiskInfo(Path path) {
        Path normalized = (path == null ? Path.of(".") : path).toAbsolutePath().normalize();
        Path probe = findNearestExistingPath(normalized);
        if (probe == null) {
            throw new IllegalArgumentException("无法解析磁盘路径: " + normalized);
        }
        try {
            FileStore store = Files.getFileStore(probe);
            return buildDiskInfo(normalized.toString(), store);
        } catch (IOException | SecurityException ex) {
            long total = Math.max(0L, probe.toFile().getTotalSpace());
            long usable = Math.max(0L, Math.min(total, probe.toFile().getUsableSpace()));
            long used = Math.max(0L, total - usable);
            double percent = total > 0L ? clampPercent(used * 100.0 / total) : 0.0;
            return new DiskInfo(
                    normalized.toString(),
                    probe.toString(),
                    "unknown",
                    total,
                    usable,
                    used,
                    percent,
                    FileUtils.formatReadableSize(total),
                    FileUtils.formatReadableSize(usable),
                    FileUtils.formatReadableSize(used)
            );
        }
    }

    /**
     * 列出当前宿主机所有有效磁盘挂载点空间统计（自动过滤容量为 0、伪文件系统及无权限挂载点）
     *
     * @return 有效磁盘分区列表（不可变视图）
     */
    public static List<DiskInfo> listDiskInfos() {
        return listDiskInfos(false);
    }

    /**
     * 列出当前宿主机磁盘挂载点空间统计
     *
     * @param includeVirtualFs 是否包含 tmpfs / devfs / squashfs 等伪文件系统（默认 {@code false}）
     * @return 磁盘分区列表（不可变视图）
     */
    public static List<DiskInfo> listDiskInfos(boolean includeVirtualFs) {
        List<DiskInfo> list = new ArrayList<>();
        Set<String> seenKeys = new LinkedHashSet<>();
        for (FileStore store : FileSystems.getDefault().getFileStores()) {
            try {
                long total = store.getTotalSpace();
                if (total <= 0L) {
                    continue;
                }
                String fsType = store.type() == null ? "" : store.type().trim().toLowerCase(Locale.ROOT);
                if (!includeVirtualFs && IGNORED_PSEUDO_FS_TYPES.contains(fsType)) {
                    continue;
                }
                String mountDesc = extractMountPath(store);
                String dedupKey = mountDesc + "|" + store.name() + "|" + total;
                if (!seenKeys.add(dedupKey)) {
                    continue;
                }
                list.add(buildDiskInfo(mountDesc, store));
            } catch (IOException | SecurityException ignored) {
                // 跳过不可访问或已离线卸载的挂载点
            }
        }
        return Collections.unmodifiableList(list);
    }

    /**
     * 判断指定路径所在磁盘分区是否仍有足够的可用剩余空间（上传大文件、导出报表、备份落盘前推荐调用）
     *
     * @param path              业务写入目录或目标文件
     * @param requiredFreeBytes 所需的最小可用字节数（{@code <= 0} 直接返回 {@code true}）
     * @return {@code true} 表示剩余空间充足；{@code false} 表示空间不足
     */
    public static boolean hasEnoughDiskSpace(Path path, long requiredFreeBytes) {
        if (requiredFreeBytes <= 0L) {
            return true;
        }
        return getDiskInfo(path).usableBytes() >= requiredFreeBytes;
    }

    /**
     * 判断指定路径所在磁盘分区使用率是否已达到或超过告警阈值（适合定时巡检推送 SSE 告警）
     *
     * @param path             待巡检目录
     * @param thresholdPercent 告警百分比阈值（0~100，例如 {@code 85.0} 代表 85%）
     * @return {@code true} 表示使用率已达到或超过阈值
     */
    public static boolean isDiskUsageAbove(Path path, double thresholdPercent) {
        if (Double.isNaN(thresholdPercent) || thresholdPercent < 0.0 || thresholdPercent > 100.0) {
            throw new IllegalArgumentException("磁盘告警阈值必须在 0~100 之间");
        }
        return getDiskInfo(path).usagePercent() >= thresholdPercent;
    }

    /**
     * 采集当前服务器基础资源快照（零阻塞，可直接序列化为 JSON）
     *
     * @return 服务器全景资源快照
     */
    public static ServerResourceSnapshot getSnapshot() {
        return new ServerResourceSnapshot(
                getOsInfo(),
                getCpuInfo(),
                getMemoryInfo(),
                getJvmInfo(),
                listDiskInfos(),
                System.currentTimeMillis()
        );
    }

    /**
     * 采集带精准 CPU 采样的服务器资源快照（推荐用于监控大盘接口）
     * <p>
     * 在 Linux 环境下同步读取 {@code /proc/stat} 两次差值（口径与 {@code top}/{@code htop} 完全一致），
     * 彻底避免 JVM {@code OperatingSystemMXBean} 首次直读返回 {@code -1.0} 或 {@code 0.0} 的问题。
     * </p>
     *
     * @param interval CPU 采样窗口（默认 300ms，限制 100ms ~ 5000ms）
     * @return 精准采样后的服务器资源快照
     */
    public static ServerResourceSnapshot sampleSnapshot(Duration interval) {
        long sleepMs = normalizeSampleMillis(interval, DEFAULT_CPU_SAMPLE_INTERVAL.toMillis());
        getCpuInfo();
        long[] stat1 = IS_LINUX ? parseLinuxCpuStat(readTextQuietly(Path.of("/proc/stat"))) : null;
        sleepQuietly(sleepMs);
        CpuInfo cpuInfo = getCpuInfo();
        if (IS_LINUX && stat1 != null) {
            long[] stat2 = parseLinuxCpuStat(readTextQuietly(Path.of("/proc/stat")));
            LinuxCpuStatInfo linuxCpu = stat2 != null ? computeLinuxCpuStat(stat1, stat2) : null;
            if (linuxCpu != null) {
                cpuInfo = new CpuInfo(
                        cpuInfo.logicalCores(),
                        linuxCpu.totalUsagePercent(),
                        cpuInfo.processCpuLoadPercent(),
                        cpuInfo.systemLoadAverage()
                );
            }
        }
        return new ServerResourceSnapshot(
                getOsInfo(),
                cpuInfo,
                getMemoryInfo(),
                getJvmInfo(),
                listDiskInfos(),
                System.currentTimeMillis()
        );
    }

    // ========================================================================
    // 三、 指定外部进程（PID / 关键字）CPU 与内存监控（跨平台纯 JDK 驱动）
    // ========================================================================

    /**
     * 非阻塞获取指定 PID 进程的基础状态与常驻内存 RSS（不采集瞬时 CPU 差值，{@code cpuPercent} 为 {@code -1.0}）
     *
     * @param pid 目标进程号
     * @return 进程信息；目标进程不存在时返回 {@link Optional#empty()}
     */
    public static Optional<ProcessInfo> getProcessInfo(long pid) {
        if (pid <= 0L) {
            return Optional.empty();
        }
        Optional<ProcessHandle> opt = ProcessHandle.of(pid);
        return opt.map(handle -> buildProcessInfo(handle, -1.0, -1.0));
    }

    /**
     * 采样计算指定 PID 进程的实时 CPU 使用率与常驻物理内存 RSS（默认采样窗口 300ms）
     * <p>
     * 原理：两次读取 JDK 原生 {@link ProcessHandle.Info#totalCpuDuration()} 并结合 {@link System#nanoTime()} 差值计算，
     * 同时返回单核口径 {@code cpuPercent}（与 top/ps 一致）与整机归一化口径 {@code cpuSystemPercent}（0~100%）。
     * </p>
     *
     * @param pid 目标进程号（可为当前 JVM 自身、同机 nginx/postgres/redis 或子进程）
     * @return 带实时 CPU 使用率与内存的进程信息；进程不存在时返回 {@link Optional#empty()}
     */
    public static Optional<ProcessInfo> sampleProcessInfo(long pid) {
        return sampleProcessInfo(pid, DEFAULT_CPU_SAMPLE_INTERVAL);
    }

    /**
     * 按自定义采样窗口计算指定 PID 进程的实时 CPU 使用率与内存 RSS（采样间隔限制在 100ms ~ 5000ms）
     *
     * @param pid      目标进程号
     * @param interval 采样间隔
     * @return 带实时 CPU 使用率与内存的进程信息；进程不存在时返回 {@link Optional#empty()}
     */
    public static Optional<ProcessInfo> sampleProcessInfo(long pid, Duration interval) {
        if (pid <= 0L) {
            return Optional.empty();
        }
        Optional<ProcessHandle> opt = ProcessHandle.of(pid);
        if (opt.isEmpty()) {
            return Optional.empty();
        }
        ProcessHandle handle = opt.get();
        Optional<Duration> cpu1Opt = handle.info().totalCpuDuration();
        long t1Nano = System.nanoTime();

        long sleepMs = normalizeSampleMillis(interval, DEFAULT_CPU_SAMPLE_INTERVAL.toMillis());
        sleepQuietly(sleepMs);

        Optional<ProcessHandle> afterOpt = ProcessHandle.of(pid);
        if (afterOpt.isEmpty()) {
            return Optional.empty();
        }
        ProcessHandle afterHandle = afterOpt.get();
        long elapsedNanos = Math.max(1L, System.nanoTime() - t1Nano);
        Optional<Duration> cpu2Opt = afterHandle.info().totalCpuDuration();

        double cpuPercent = -1.0;
        double cpuSystemPercent = -1.0;
        if (cpu1Opt.isPresent() && cpu2Opt.isPresent()) {
            long deltaCpuNanos = Math.max(0L, cpu2Opt.get().toNanos() - cpu1Opt.get().toNanos());
            double rawSingleCorePct = deltaCpuNanos * 100.0 / elapsedNanos;
            int cores = Math.max(1, Runtime.getRuntime().availableProcessors());
            cpuPercent = round2(Math.max(0.0, rawSingleCorePct));
            cpuSystemPercent = clampPercent(rawSingleCorePct / cores);
        }
        return Optional.of(buildProcessInfo(afterHandle, cpuPercent, cpuSystemPercent));
    }

    /**
     * 按进程名或命令行关键字检索宿主机存活进程列表（大小写不敏感，常用于定位 nginx / postgres / redis 等进程 PID）
     *
     * @param keyword 进程名或命令行关键字（不能为空白）
     * @return 匹配的进程信息列表（不可变视图）
     */
    public static List<ProcessInfo> findProcessesByKeyword(String keyword) {
        if (keyword == null || keyword.isBlank()) {
            return Collections.emptyList();
        }
        String kw = keyword.trim().toLowerCase(Locale.ROOT);
        List<ProcessInfo> matched = new ArrayList<>();
        ProcessHandle.allProcesses().forEach(handle -> {
            try {
                ProcessHandle.Info info = handle.info();
                String cmd = info.command().orElse("");
                String cmdLine = info.commandLine().orElse("");
                if (cmd.toLowerCase(Locale.ROOT).contains(kw)
                        || cmdLine.toLowerCase(Locale.ROOT).contains(kw)) {
                    matched.add(buildProcessInfo(handle, -1.0, -1.0));
                }
            } catch (Exception ignored) {
            }
        });
        return Collections.unmodifiableList(matched);
    }

    // ========================================================================
    // 四、 Linux 专项深度采集（网卡流量 / 磁盘 IOPS / CPU 温度 / 硬件序列号）
    //      零外部命令依赖，纯读取 /proc 与 /sys；非 Linux 系统安全降级返回空或 N/A
    // ========================================================================

    /**
     * 【仅 Linux】采样获取宿主机各物理/虚拟网卡实时 RX/TX 带宽速率（默认采样 500ms，自动过滤 lo 回环网卡）
     *
     * @return 网卡实时流量列表；非 Linux 系统返回空列表
     */
    public static List<NetworkTrafficInfo> sampleLinuxNetworkTraffic() {
        return sampleLinuxNetworkTraffic(DEFAULT_IO_SAMPLE_INTERVAL, false);
    }

    /**
     * 【仅 Linux】按指定采样窗口获取各网卡实时 RX/TX 带宽速率（来源 {@code /proc/net/dev}）
     *
     * @param interval        采样窗口（限制 100ms ~ 5000ms）
     * @param includeLoopback 是否包含本机回环网卡 {@code lo}
     * @return 网卡实时流量列表；非 Linux 系统返回空列表
     */
    public static List<NetworkTrafficInfo> sampleLinuxNetworkTraffic(Duration interval, boolean includeLoopback) {
        if (!IS_LINUX) {
            return Collections.emptyList();
        }
        String first = readTextQuietly(Path.of("/proc/net/dev"));
        if (first == null) {
            return Collections.emptyList();
        }
        Map<String, long[]> snap1 = parseLinuxNetDev(first, includeLoopback);
        long t1Nano = System.nanoTime();

        sleepQuietly(normalizeSampleMillis(interval, DEFAULT_IO_SAMPLE_INTERVAL.toMillis()));

        String second = readTextQuietly(Path.of("/proc/net/dev"));
        if (second == null) {
            return Collections.emptyList();
        }
        long elapsedNanos = Math.max(1L, System.nanoTime() - t1Nano);
        Map<String, long[]> snap2 = parseLinuxNetDev(second, includeLoopback);
        return computeNetworkTraffic(snap1, snap2, elapsedNanos);
    }

    /**
     * 【仅 Linux】采样获取各块设备实时磁盘 IOPS 与读写吞吐速率（默认采样 500ms，来源 {@code /proc/diskstats}）
     *
     * @return 块设备实时 I/O 列表；非 Linux 系统返回空列表
     */
    public static List<DiskIoInfo> sampleLinuxDiskIo() {
        return sampleLinuxDiskIo(DEFAULT_IO_SAMPLE_INTERVAL);
    }

    /**
     * 【仅 Linux】按指定采样窗口获取块设备实时磁盘 IOPS 与读写吞吐速率（自动过滤 loop/ram/zram/sr 等虚拟设备）
     *
     * @param interval 采样窗口（限制 100ms ~ 5000ms）
     * @return 块设备实时 I/O 列表；非 Linux 系统返回空列表
     */
    public static List<DiskIoInfo> sampleLinuxDiskIo(Duration interval) {
        if (!IS_LINUX) {
            return Collections.emptyList();
        }
        String first = readTextQuietly(Path.of("/proc/diskstats"));
        if (first == null) {
            return Collections.emptyList();
        }
        Map<String, long[]> snap1 = parseLinuxDiskStats(first);
        long t1Nano = System.nanoTime();

        sleepQuietly(normalizeSampleMillis(interval, DEFAULT_IO_SAMPLE_INTERVAL.toMillis()));

        String second = readTextQuietly(Path.of("/proc/diskstats"));
        if (second == null) {
            return Collections.emptyList();
        }
        long elapsedNanos = Math.max(1L, System.nanoTime() - t1Nano);
        Map<String, long[]> snap2 = parseLinuxDiskStats(second);
        return computeDiskIo(snap1, snap2, elapsedNanos);
    }

    /**
     * 【仅 Linux】读取全部可用温度传感器摄氏温度（优先扫描 {@code /sys/class/thermal/thermal_zone*}，回退 {@code /sys/class/hwmon}）
     *
     * @return 传感器温度列表；非 Linux 系统或虚拟机无传感器时返回空列表
     */
    public static List<TemperatureInfo> getLinuxCpuTemperatures() {
        if (!IS_LINUX) {
            return Collections.emptyList();
        }
        List<TemperatureInfo> result = new ArrayList<>();

        // 1. 优先读取标准 thermal_zone
        Path thermalRoot = Path.of("/sys/class/thermal");
        if (Files.isDirectory(thermalRoot)) {
            try (DirectoryStream<Path> stream = Files.newDirectoryStream(thermalRoot, "thermal_zone*")) {
                for (Path zone : stream) {
                    String rawTemp = readTextQuietly(zone.resolve("temp"));
                    Double celsius = parseMillidegreeCelsius(rawTemp);
                    if (celsius != null) {
                        String type = readTextQuietly(zone.resolve("type"));
                        String name = (type == null || type.isBlank()) ? zone.getFileName().toString() : type.trim();
                        result.add(new TemperatureInfo(name, celsius));
                    }
                }
            } catch (IOException ignored) {
            }
        }

        // 2. 若 thermal_zone 无读数，回退扫描 hwmon（如部分桌面/服务器主板 coretemp / k10temp）
        if (result.isEmpty()) {
            Path hwmonRoot = Path.of("/sys/class/hwmon");
            if (Files.isDirectory(hwmonRoot)) {
                try (DirectoryStream<Path> hwmons = Files.newDirectoryStream(hwmonRoot, "hwmon*")) {
                    for (Path hwmon : hwmons) {
                        String chipName = readTextQuietly(hwmon.resolve("name"));
                        String baseName = (chipName == null || chipName.isBlank())
                                ? hwmon.getFileName().toString() : chipName.trim();
                        try (DirectoryStream<Path> inputs = Files.newDirectoryStream(hwmon, "temp*_input")) {
                            for (Path input : inputs) {
                                Double celsius = parseMillidegreeCelsius(readTextQuietly(input));
                                if (celsius != null) {
                                    String labelFile = input.getFileName().toString().replace("_input", "_label");
                                    String label = readTextQuietly(hwmon.resolve(labelFile));
                                    String sensor = (label == null || label.isBlank())
                                            ? baseName + ":" + input.getFileName()
                                            : baseName + ":" + label.trim();
                                    result.add(new TemperatureInfo(sensor, celsius));
                                }
                            }
                        } catch (IOException ignored) {
                        }
                    }
                } catch (IOException ignored) {
                }
            }
        }
        return Collections.unmodifiableList(result);
    }

    /**
     * 【仅 Linux】获取首选 CPU 封装温度（优先匹配 x86_pkg_temp / cpu / coretemp / k10temp，找不到则返回最高读数；不可用返回 -1.0）
     *
     * @return CPU 摄氏温度（℃）；非 Linux 或无传感器时返回 {@code -1.0}
     */
    public static double getLinuxCpuTemperatureCelsius() {
        List<TemperatureInfo> sensors = getLinuxCpuTemperatures();
        if (sensors.isEmpty()) {
            return -1.0;
        }
        for (TemperatureInfo info : sensors) {
            String lower = info.sensorName().toLowerCase(Locale.ROOT);
            if (lower.contains("x86_pkg") || lower.contains("cpu") || lower.contains("coretemp") || lower.contains("k10temp")) {
                return info.celsius();
            }
        }
        double max = sensors.get(0).celsius();
        for (int i = 1; i < sensors.size(); i++) {
            double c = sensors.get(i).celsius();
            if (c > max) {
                max = c;
            }
        }
        return max;
    }

    /**
     * 【以 Linux 为主】获取 1/5/15 分钟系统平均负载与活跃调度线程数（Linux 直读 {@code /proc/loadavg}；非 Linux 仅回退 1 分钟负载）
     *
     * @return 系统平均负载指标
     */
    public static LoadAverageInfo getLinuxLoadAverage() {
        if (IS_LINUX) {
            LoadAverageInfo parsed = parseLinuxLoadAvg(readTextQuietly(Path.of("/proc/loadavg")));
            if (parsed != null) {
                return parsed;
            }
        }
        double load1 = ManagementFactory.getOperatingSystemMXBean().getSystemLoadAverage();
        return new LoadAverageInfo(load1 < 0.0 ? -1.0 : round2(load1), -1.0, -1.0, -1, -1);
    }

    /**
     * 【仅 Linux】通过 {@code /proc/stat} 两次采样获取细分 CPU 使用率（含 user / system / iowait / idle）
     *
     * @param interval 采样窗口（限制 100ms ~ 5000ms）
     * @return 细分 CPU 指标；非 Linux 系统返回 {@link Optional#empty()}
     */
    public static Optional<LinuxCpuStatInfo> sampleLinuxCpuStat(Duration interval) {
        if (!IS_LINUX) {
            return Optional.empty();
        }
        long[] s1 = parseLinuxCpuStat(readTextQuietly(Path.of("/proc/stat")));
        if (s1 == null) {
            return Optional.empty();
        }
        sleepQuietly(normalizeSampleMillis(interval, DEFAULT_CPU_SAMPLE_INTERVAL.toMillis()));
        long[] s2 = parseLinuxCpuStat(readTextQuietly(Path.of("/proc/stat")));
        if (s2 == null) {
            return Optional.empty();
        }
        return Optional.ofNullable(computeLinuxCpuStat(s1, s2));
    }

    /**
     * 【Linux 生产全景快照】单次采样窗口同步采集 CPU（含 iowait）、网卡实时带宽、磁盘 IOPS 及内存/JVM/磁盘/温度/硬件信息
     * <p>
     * 优势：仅休眠一次采样窗口即同步完成三类速率指标的基线与终值采集，避免串行等待；非 Linux 环境下自动降级填充跨平台基础字段。
     * </p>
     *
     * @param interval 统一采样窗口（推荐 300ms~1000ms，传 {@code null} 默认 500ms）
     * @return 完整服务器运行态全景快照
     */
    public static LinuxFullSnapshot sampleLinuxFullSnapshot(Duration interval) {
        long sleepMs = normalizeSampleMillis(interval, DEFAULT_IO_SAMPLE_INTERVAL.toMillis());
        // 1. 统一采集基线（CPU 预热 + Linux /proc/stat + /proc/net/dev + /proc/diskstats）
        getCpuInfo();
        long[] cpuStat1 = IS_LINUX ? parseLinuxCpuStat(readTextQuietly(Path.of("/proc/stat"))) : null;
        Map<String, long[]> net1 = IS_LINUX ? parseLinuxNetDev(readTextQuietly(Path.of("/proc/net/dev")), false) : null;
        Map<String, long[]> disk1 = IS_LINUX ? parseLinuxDiskStats(readTextQuietly(Path.of("/proc/diskstats"))) : null;
        long t1Nano = System.nanoTime();

        sleepQuietly(sleepMs);

        // 2. 统一采集终值并计算真实速率
        long elapsedNanos = Math.max(1L, System.nanoTime() - t1Nano);
        CpuInfo cpuInfo = getCpuInfo();
        LinuxCpuStatInfo cpuStatInfo = null;
        if (IS_LINUX && cpuStat1 != null) {
            long[] cpuStat2 = parseLinuxCpuStat(readTextQuietly(Path.of("/proc/stat")));
            if (cpuStat2 != null) {
                cpuStatInfo = computeLinuxCpuStat(cpuStat1, cpuStat2);
                if (cpuInfo.systemCpuLoadPercent() < 0.0 && cpuStatInfo != null) {
                    cpuInfo = new CpuInfo(cpuInfo.logicalCores(), cpuStatInfo.totalUsagePercent(),
                            cpuInfo.processCpuLoadPercent(), cpuInfo.systemLoadAverage());
                }
            }
        }
        List<NetworkTrafficInfo> netList = (IS_LINUX && net1 != null)
                ? computeNetworkTraffic(net1, parseLinuxNetDev(readTextQuietly(Path.of("/proc/net/dev")), false), elapsedNanos)
                : Collections.emptyList();
        List<DiskIoInfo> diskIoList = (IS_LINUX && disk1 != null)
                ? computeDiskIo(disk1, parseLinuxDiskStats(readTextQuietly(Path.of("/proc/diskstats"))), elapsedNanos)
                : Collections.emptyList();

        return new LinuxFullSnapshot(
                getOsInfo(),
                cpuInfo,
                cpuStatInfo,
                getLinuxLoadAverage(),
                getMemoryInfo(),
                getJvmInfo(),
                listDiskInfos(),
                netList,
                diskIoList,
                getLinuxCpuTemperatureCelsius(),
                getLinuxHardwareInfo(),
                System.currentTimeMillis()
        );
    }

    /**
     * 【仅 Linux】读取宿主机硬件型号、CPU 型号、整机/主板序列号与机器指纹（{@code /sys/class/dmi/id/*} 与 {@code /etc/machine-id}）
     * <p>
     * 非 Linux 系统或无权限读取的序列号字段安全回退为 {@code "N/A"}。
     * </p>
     *
     * @return Linux 硬件标识信息
     */
    public static HardwareInfo getLinuxHardwareInfo() {
        if (!IS_LINUX) {
            return new HardwareInfo("N/A", "N/A", "N/A", "N/A", "N/A", "N/A");
        }
        String cpuModel = parseLinuxCpuModel(readTextQuietly(Path.of("/proc/cpuinfo")));
        String productName = readDmiOrFallback("/sys/class/dmi/id/product_name");
        String productSerial = readDmiOrFallback("/sys/class/dmi/id/product_serial");
        String productUuid = readDmiOrFallback("/sys/class/dmi/id/product_uuid");
        String boardSerial = readDmiOrFallback("/sys/class/dmi/id/board_serial");
        String machineId = readDmiOrFallback("/etc/machine-id");
        if ("N/A".equals(machineId)) {
            machineId = readDmiOrFallback("/var/lib/dbus/machine-id");
        }
        return new HardwareInfo(cpuModel, productName, productSerial, productUuid, boardSerial, machineId);
    }

    // ========================================================================
    // 五、 内部解析与辅助方法（包级可见解析函数便于跨平台单测 100% 覆盖 Linux 逻辑）
    // ========================================================================

    /**
     * 解析 Linux {@code /proc/meminfo} 文本为 {@code [memTotalBytes, memAvailableBytes]}
     * <p>
     * 优先使用 {@code MemAvailable}（Linux 内核权威可用内存，含可回收 Page Cache）；
     * 若不含该行，则回退为 {@code MemFree + Buffers + Cached}。
     * </p>
     */
    static long[] parseLinuxMemInfo(String content) {
        if (content == null || content.isBlank()) {
            return null;
        }
        long totalKb = -1L;
        long availKb = -1L;
        long freeKb = 0L;
        long buffersKb = 0L;
        long cachedKb = 0L;
        for (String line : content.split("\\R")) {
            int colon = line.indexOf(':');
            if (colon <= 0) {
                continue;
            }
            String key = line.substring(0, colon).trim();
            String rest = line.substring(colon + 1).trim();
            String[] parts = rest.split("\\s+");
            if (parts.length == 0) {
                continue;
            }
            try {
                long kb = Long.parseLong(parts[0]);
                switch (key) {
                    case "MemTotal" -> totalKb = kb;
                    case "MemAvailable" -> availKb = kb;
                    case "MemFree" -> freeKb = kb;
                    case "Buffers" -> buffersKb = kb;
                    case "Cached" -> cachedKb = kb;
                    default -> {
                    }
                }
            } catch (NumberFormatException ignored) {
            }
        }
        if (totalKb <= 0L) {
            return null;
        }
        long effectiveAvailKb = availKb >= 0L ? availKb : Math.min(totalKb, freeKb + buffersKb + cachedKb);
        return new long[]{totalKb * 1024L, effectiveAvailKb * 1024L};
    }

    /**
     * 解析 Linux {@code /proc/loadavg} 文本（格式如 {@code 0.42 0.35 0.28 2/315 12345}）
     */
    static LoadAverageInfo parseLinuxLoadAvg(String content) {
        if (content == null || content.isBlank()) {
            return null;
        }
        String[] parts = content.trim().split("\\s+");
        if (parts.length < 4) {
            return null;
        }
        try {
            double l1 = round2(Double.parseDouble(parts[0]));
            double l5 = round2(Double.parseDouble(parts[1]));
            double l15 = round2(Double.parseDouble(parts[2]));
            int running = -1;
            int total = -1;
            String[] entityParts = parts[3].split("/");
            if (entityParts.length == 2) {
                running = Integer.parseInt(entityParts[0]);
                total = Integer.parseInt(entityParts[1]);
            }
            return new LoadAverageInfo(l1, l5, l15, running, total);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /**
     * 解析 Linux {@code /proc/stat} 首行 {@code cpu} 时间片：
     * {@code [user, nice, system, idle, iowait, irq, softirq, steal]}
     */
    static long[] parseLinuxCpuStat(String content) {
        if (content == null || content.isBlank()) {
            return null;
        }
        for (String line : content.split("\\R")) {
            String trimmed = line.trim();
            if (trimmed.startsWith("cpu ")) {
                String[] parts = trimmed.split("\\s+");
                if (parts.length < 5) {
                    return null;
                }
                long[] ticks = new long[8];
                try {
                    for (int i = 0; i < 8 && (i + 1) < parts.length; i++) {
                        ticks[i] = Long.parseLong(parts[i + 1]);
                    }
                    return ticks;
                } catch (NumberFormatException e) {
                    return null;
                }
            }
        }
        return null;
    }

    static LinuxCpuStatInfo computeLinuxCpuStat(long[] s1, long[] s2) {
        if (s1 == null || s2 == null || s1.length < 8 || s2.length < 8) {
            return null;
        }
        long userDelta = Math.max(0L, (s2[0] - s1[0]) + (s2[1] - s1[1]));
        long sysDelta = Math.max(0L, (s2[2] - s1[2]) + (s2[5] - s1[5]) + (s2[6] - s1[6]) + (s2[7] - s1[7]));
        long idleDelta = Math.max(0L, s2[3] - s1[3]);
        long iowaitDelta = Math.max(0L, s2[4] - s1[4]);
        long totalDelta = userDelta + sysDelta + idleDelta + iowaitDelta;
        if (totalDelta <= 0L) {
            return new LinuxCpuStatInfo(0.0, 0.0, 0.0, 0.0, 100.0);
        }
        double userPct = clampPercent(userDelta * 100.0 / totalDelta);
        double sysPct = clampPercent(sysDelta * 100.0 / totalDelta);
        double iowaitPct = clampPercent(iowaitDelta * 100.0 / totalDelta);
        double idlePct = clampPercent(idleDelta * 100.0 / totalDelta);
        double totalPct = clampPercent((totalDelta - idleDelta - iowaitDelta) * 100.0 / totalDelta);
        return new LinuxCpuStatInfo(totalPct, userPct, sysPct, iowaitPct, idlePct);
    }

    /**
     * 解析 Linux {@code /proc/net/dev} 文本为 {@code iface -> [rxBytes, txBytes]}
     */
    static Map<String, long[]> parseLinuxNetDev(String content, boolean includeLoopback) {
        Map<String, long[]> result = new LinkedHashMap<>();
        if (content == null || content.isBlank()) {
            return result;
        }
        String[] lines = content.split("\\R");
        for (String line : lines) {
            int colon = line.indexOf(':');
            if (colon <= 0) {
                continue;
            }
            String iface = line.substring(0, colon).trim();
            if (iface.isEmpty() || (!includeLoopback && "lo".equals(iface))) {
                continue;
            }
            String[] fields = line.substring(colon + 1).trim().split("\\s+");
            if (fields.length < 9) {
                continue;
            }
            try {
                long rxBytes = Long.parseLong(fields[0]);
                long txBytes = Long.parseLong(fields[8]);
                result.put(iface, new long[]{rxBytes, txBytes});
            } catch (NumberFormatException ignored) {
            }
        }
        return result;
    }

    static List<NetworkTrafficInfo> computeNetworkTraffic(
            Map<String, long[]> snap1, Map<String, long[]> snap2, long elapsedNanos) {
        double elapsedSec = Math.max(0.001, elapsedNanos / 1_000_000_000.0);
        List<NetworkTrafficInfo> list = new ArrayList<>();
        for (Map.Entry<String, long[]> entry : snap2.entrySet()) {
            String iface = entry.getKey();
            long[] after = entry.getValue();
            long[] before = snap1.get(iface);
            if (before == null) {
                continue;
            }
            long rxDelta = Math.max(0L, after[0] - before[0]);
            long txDelta = Math.max(0L, after[1] - before[1]);
            long rxRate = Math.round(rxDelta / elapsedSec);
            long txRate = Math.round(txDelta / elapsedSec);
            list.add(new NetworkTrafficInfo(
                    iface,
                    after[0],
                    after[1],
                    rxRate,
                    txRate,
                    FileUtils.formatReadableSize(rxRate) + "/s",
                    FileUtils.formatReadableSize(txRate) + "/s"
            ));
        }
        return Collections.unmodifiableList(list);
    }

    /**
     * 解析 Linux {@code /proc/diskstats} 文本为 {@code devName -> [readsCompleted, sectorsRead, writesCompleted, sectorsWritten]}
     */
    static Map<String, long[]> parseLinuxDiskStats(String content) {
        Map<String, long[]> result = new LinkedHashMap<>();
        if (content == null || content.isBlank()) {
            return result;
        }
        String[] lines = content.split("\\R");
        for (String line : lines) {
            String trimmed = line.trim();
            if (trimmed.isEmpty()) {
                continue;
            }
            String[] fields = trimmed.split("\\s+");
            if (fields.length < 14) {
                continue;
            }
            String devName = fields[2];
            if (LINUX_IGNORED_DISK_DEVICE.matcher(devName).matches()) {
                continue;
            }
            try {
                long readsCompleted = Long.parseLong(fields[3]);
                long sectorsRead = Long.parseLong(fields[5]);
                long writesCompleted = Long.parseLong(fields[7]);
                long sectorsWritten = Long.parseLong(fields[9]);
                if (readsCompleted == 0L && writesCompleted == 0L) {
                    continue;
                }
                result.put(devName, new long[]{readsCompleted, sectorsRead, writesCompleted, sectorsWritten});
            } catch (NumberFormatException ignored) {
            }
        }
        return result;
    }

    static List<DiskIoInfo> computeDiskIo(
            Map<String, long[]> snap1, Map<String, long[]> snap2, long elapsedNanos) {
        double elapsedSec = Math.max(0.001, elapsedNanos / 1_000_000_000.0);
        List<DiskIoInfo> list = new ArrayList<>();
        for (Map.Entry<String, long[]> entry : snap2.entrySet()) {
            String dev = entry.getKey();
            long[] after = entry.getValue();
            long[] before = snap1.get(dev);
            if (before == null) {
                continue;
            }
            long readOpsDelta = Math.max(0L, after[0] - before[0]);
            long readSectorsDelta = Math.max(0L, after[1] - before[1]);
            long writeOpsDelta = Math.max(0L, after[2] - before[2]);
            long writeSectorsDelta = Math.max(0L, after[3] - before[3]);

            double readIops = round2(readOpsDelta / elapsedSec);
            double writeIops = round2(writeOpsDelta / elapsedSec);
            double totalIops = round2((readOpsDelta + writeOpsDelta) / elapsedSec);
            long readBps = Math.round((readSectorsDelta * SECTOR_BYTES) / elapsedSec);
            long writeBps = Math.round((writeSectorsDelta * SECTOR_BYTES) / elapsedSec);

            list.add(new DiskIoInfo(
                    dev,
                    readIops,
                    writeIops,
                    totalIops,
                    readBps,
                    writeBps,
                    FileUtils.formatReadableSize(readBps) + "/s",
                    FileUtils.formatReadableSize(writeBps) + "/s"
            ));
        }
        return Collections.unmodifiableList(list);
    }

    /**
     * 解析 Linux 传感器毫摄氏度文本（如 "46500" -> 46.50℃，过滤异常极值）
     */
    static Double parseMillidegreeCelsius(String rawText) {
        if (rawText == null || rawText.isBlank()) {
            return null;
        }
        try {
            long raw = Long.parseLong(rawText.trim());
            // sysfs 标准为毫摄氏度（如 46500 -> 46.5℃，500 -> 0.5℃）；兼容少数直接返回整数摄氏度（[-150, 150]）的旧驱动
            double celsius = (Math.abs(raw) > 150L) ? (raw / 1000.0) : (double) raw;
            if (celsius < -40.0 || celsius > 150.0) {
                return null;
            }
            return round2(celsius);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /**
     * 从 Linux {@code /proc/cpuinfo} 文本提取 CPU 型号（兼容 x86 {@code model name}、龙芯/MIPS {@code cpu model} 与 ARM {@code Hardware/Model}）
     */
    static String parseLinuxCpuModel(String cpuInfoContent) {
        if (cpuInfoContent == null || cpuInfoContent.isBlank()) {
            return "N/A";
        }
        String hardwareFallback = null;
        String modelFallback = null;
        for (String line : cpuInfoContent.split("\\R")) {
            int colon = line.indexOf(':');
            if (colon <= 0) {
                continue;
            }
            String key = line.substring(0, colon).trim().toLowerCase(Locale.ROOT);
            String val = line.substring(colon + 1).trim();
            if (val.isEmpty()) {
                continue;
            }
            if ("model name".equals(key) || "cpu model".equals(key)) {
                return val;
            }
            if ("hardware".equals(key) && hardwareFallback == null) {
                hardwareFallback = val;
            } else if ("model".equals(key) && modelFallback == null && !val.matches("^\\d+$")) {
                // 跳过 x86 的纯数字 Stepping Model 编号（如 model : 106），仅保留 ARM 文本型号
                modelFallback = val;
            }
        }
        if (hardwareFallback != null) {
            return hardwareFallback;
        }
        return modelFallback == null ? "N/A" : modelFallback;
    }

    /**
     * 从 Linux {@code /proc/<pid>/status} 文本提取常驻物理内存 VmRSS（字节）
     */
    static long parseLinuxProcVmRssBytes(String statusContent) {
        if (statusContent == null || statusContent.isBlank()) {
            return -1L;
        }
        Matcher m = LINUX_VM_RSS_PATTERN.matcher(statusContent);
        if (m.find()) {
            try {
                return Long.parseLong(m.group(1)) * 1024L;
            } catch (NumberFormatException ignored) {
            }
        }
        return -1L;
    }

    private static ProcessInfo buildProcessInfo(ProcessHandle handle, double cpuPercent, double cpuSystemPercent) {
        ProcessHandle.Info info = handle.info();
        long pid = handle.pid();
        long parentPid = handle.parent().map(ProcessHandle::pid).orElse(-1L);
        String command = info.command().orElse("unknown");
        String commandLine = info.commandLine().orElse(command);
        String user = info.user().orElse("unknown");
        long cpuTimeMs = info.totalCpuDuration().map(Duration::toMillis).orElse(-1L);
        long startTimeMs = info.startInstant().map(Instant::toEpochMilli).orElse(-1L);
        long rssBytes = readProcessRssBytes(pid);
        String rssReadable = rssBytes >= 0L ? FileUtils.formatReadableSize(rssBytes) : "N/A";
        return new ProcessInfo(
                pid,
                parentPid,
                command,
                commandLine,
                user,
                handle.isAlive(),
                cpuPercent,
                cpuSystemPercent,
                rssBytes,
                rssReadable,
                cpuTimeMs,
                startTimeMs
        );
    }

    private static long readProcessRssBytes(long pid) {
        if (IS_LINUX) {
            String status = readTextQuietly(Path.of("/proc", String.valueOf(pid), "status"));
            return parseLinuxProcVmRssBytes(status);
        }
        if (!IS_WINDOWS) {
            try {
                ShellUtils.CommandResult r = ShellUtils.exec(
                        List.of("ps", "-p", String.valueOf(pid), "-o", "rss="),
                        ShellUtils.ExecOptions.builder().timeout(Duration.ofSeconds(2)).build());
                if (r.isSuccess()) {
                    String out = r.stdout().trim();
                    if (!out.isEmpty()) {
                        return Long.parseLong(out) * 1024L;
                    }
                }
            } catch (Exception ignored) {
            }
        }
        return -1L;
    }

    private static String readDmiOrFallback(String path) {
        String text = readTextQuietly(Path.of(path));
        return (text == null || text.isBlank()) ? "N/A" : text.trim();
    }

    private static String readTextQuietly(Path path) {
        try {
            if (!Files.isReadable(path)) {
                return null;
            }
            return Files.readString(path, StandardCharsets.UTF_8);
        } catch (IOException | SecurityException e) {
            return null;
        }
    }

    private static DiskInfo buildDiskInfo(String mountPath, FileStore store) throws IOException {
        long total = Math.max(0L, store.getTotalSpace());
        long usable = Math.max(0L, Math.min(total, store.getUsableSpace()));
        long used = Math.max(0L, total - usable);
        double percent = total > 0L ? clampPercent(used * 100.0 / total) : 0.0;
        String storeName = store.name() == null || store.name().isBlank() ? mountPath : store.name();
        String fsType = store.type() == null || store.type().isBlank() ? "unknown" : store.type();
        return new DiskInfo(
                mountPath,
                storeName,
                fsType,
                total,
                usable,
                used,
                percent,
                FileUtils.formatReadableSize(total),
                FileUtils.formatReadableSize(usable),
                FileUtils.formatReadableSize(used)
        );
    }

    private static Path findNearestExistingPath(Path path) {
        Path cursor = path;
        while (cursor != null) {
            if (Files.exists(cursor)) {
                return cursor;
            }
            cursor = cursor.getParent();
        }
        return null;
    }

    private static String extractMountPath(FileStore store) {
        String raw = store.toString();
        if (raw == null || raw.isBlank()) {
            return store.name() == null ? "unknown" : store.name();
        }
        String trimmed = raw.trim();
        if (trimmed.startsWith("/")) {
            int idx = trimmed.indexOf(" (");
            if (idx > 0) {
                return trimmed.substring(0, idx).trim();
            }
        }
        return trimmed;
    }

    private static long normalizeSampleMillis(Duration interval, long defaultMs) {
        long ms = (interval == null) ? defaultMs : interval.toMillis();
        return Math.max(MIN_SAMPLE_MILLIS, Math.min(MAX_SAMPLE_MILLIS, ms));
    }

    private static void sleepQuietly(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static double clampPercent(double val) {
        if (Double.isNaN(val) || Double.isInfinite(val)) {
            return 0.0;
        }
        double bounded = Math.max(0.0, Math.min(100.0, val));
        return round2(bounded);
    }

    private static double round2(double val) {
        if (Double.isNaN(val) || Double.isInfinite(val)) {
            return 0.0;
        }
        return BigDecimal.valueOf(val).setScale(2, RoundingMode.HALF_UP).doubleValue();
    }

    /**
     * 离线可运行使用示例（演示 CPU 预热采样、指定 PID 进程 CPU/内存、磁盘空间及 Linux 深度硬件指标）
     */
    public static void main(String[] args) {
        OsInfo os = getOsInfo();
        CpuInfo cpu = sampleCpuInfo(Duration.ofMillis(250));
        MemoryInfo mem = getMemoryInfo();
        JvmInfo jvm = getJvmInfo();

        System.out.println("=== 1. 主机与 CPU（250ms 预热采样） ===");
        System.out.println("OS: " + os.osName() + " (" + os.osArch() + "), Host: " + os.hostName() + " [" + os.hostIp() + "]");
        System.out.println("CPU 核数: " + cpu.logicalCores()
                + ", 系统使用率: " + cpu.systemCpuLoadPercent() + "%"
                + ", 当前进程使用率: " + cpu.processCpuLoadPercent() + "%"
                + ", 1分钟负载: " + cpu.systemLoadAverage());

        System.out.println("=== 2. 物理内存与 JVM（含 PID 与 GC 统计） ===");
        System.out.println("物理内存: 已用 " + mem.usedReadable() + " / 总量 " + mem.totalReadable() + " (" + mem.usagePercent() + "%)");
        System.out.println("JVM PID=" + jvm.pid()
                + ", 堆已用=" + FileUtils.formatReadableSize(jvm.heapUsedBytes())
                + "/" + FileUtils.formatReadableSize(jvm.heapMaxBytes())
                + " (" + jvm.heapUsagePercent() + "%), GC=" + jvm.gcCount() + "次/" + jvm.gcTimeMillis() + "ms"
                + ", 线程=" + jvm.threadCount());

        System.out.println("=== 3. 指定进程 PID 采样（以当前 JVM 自身 PID 为例） ===");
        sampleProcessInfo(getCurrentPid(), Duration.ofMillis(200)).ifPresent(proc ->
                System.out.println("PID=" + proc.pid()
                        + ", CPU(单核口径)=" + proc.cpuPercent() + "%"
                        + ", CPU(整机口径)=" + proc.cpuSystemPercent() + "%"
                        + ", RSS=" + proc.rssReadable()
                        + ", 累计CPU耗时=" + proc.cpuTimeMillis() + "ms"));

        System.out.println("=== 4. 磁盘空间与阈值校验 ===");
        DiskInfo curDisk = getDiskInfo(Path.of("./uploads/demo-not-created-yet"));
        System.out.println("目录分区: " + curDisk.storeName() + " [" + curDisk.fileSystemType() + "], 可用 "
                + curDisk.usableReadable() + " / 总量 " + curDisk.totalReadable() + " (" + curDisk.usagePercent() + "%)");
        System.out.println("是否至少剩余 100MB: " + hasEnoughDiskSpace(Path.of("."), 100L * 1024 * 1024));

        System.out.println("=== 5. Linux 专项深度采集（非 Linux 自动安全降级） ===");
        System.out.println("当前是否为 Linux: " + isLinux());
        System.out.println("网卡实时流量条数: " + sampleLinuxNetworkTraffic(Duration.ofMillis(200), false).size());
        System.out.println("磁盘实时 IOPS 条数: " + sampleLinuxDiskIo(Duration.ofMillis(200)).size());
        System.out.println("CPU 温度(℃): " + getLinuxCpuTemperatureCelsius());
        System.out.println("硬件信息: " + getLinuxHardwareInfo());
    }
}
