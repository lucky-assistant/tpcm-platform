package com.acjs.tpcm.common.utils;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

/**
 * {@link SystemResourceUtils} 全场景单元测试
 * （覆盖 CPU 预热采样、物理内存、JVM PID/GC、指定进程 CPU/RSS、磁盘阈值，以及 Linux /proc /sys 解析内核逻辑）
 */
class SystemResourceUtilsTest {

    @TempDir
    Path tempDir;

    @Test
    void shouldCollectOsCpuMemoryJvmAndSnapshotSafely() {
        SystemResourceUtils.ServerResourceSnapshot snap = SystemResourceUtils.getSnapshot();
        assertNotNull(snap);
        assertTrue(snap.sampledAtMillis() > 0L);

        assertNotNull(snap.os().osName());
        assertFalse(snap.os().osName().isBlank());
        assertNotNull(snap.os().hostIp());

        // CPU 预热采样
        SystemResourceUtils.CpuInfo sampledCpu = SystemResourceUtils.sampleCpuInfo(Duration.ofMillis(120));
        assertTrue(sampledCpu.logicalCores() >= 1);
        assertTrue(sampledCpu.systemCpuLoadPercent() == -1.0
                || (sampledCpu.systemCpuLoadPercent() >= 0.0 && sampledCpu.systemCpuLoadPercent() <= 100.0));
        assertTrue(sampledCpu.processCpuLoadPercent() == -1.0
                || (sampledCpu.processCpuLoadPercent() >= 0.0 && sampledCpu.processCpuLoadPercent() <= 100.0));

        if (snap.memory().totalBytes() > 0L) {
            assertEquals(snap.memory().totalBytes(), snap.memory().usedBytes() + snap.memory().freeBytes());
            assertTrue(snap.memory().usagePercent() >= 0.0 && snap.memory().usagePercent() <= 100.0);
        }

        // JVM PID、堆内存、GC 统计与线程数
        assertEquals(SystemResourceUtils.getCurrentPid(), snap.jvm().pid());
        assertTrue(snap.jvm().pid() > 0L);
        assertTrue(snap.jvm().heapMaxBytes() > 0L);
        assertTrue(snap.jvm().heapUsedBytes() >= 0L);
        assertTrue(snap.jvm().gcCount() >= 0L);
        assertTrue(snap.jvm().gcTimeMillis() >= 0L);
        assertTrue(snap.jvm().threadCount() >= 1);

        String json = JsonUtils.toJson(snap);
        assertTrue(JsonUtils.isValidJson(json));
        assertTrue(json.contains("\"gcCount\""));
    }

    @Test
    void shouldInspectCurrentAndExternalProcessesSafely() {
        long selfPid = SystemResourceUtils.getCurrentPid();

        Optional<SystemResourceUtils.ProcessInfo> instantOpt = SystemResourceUtils.getProcessInfo(selfPid);
        assertTrue(instantOpt.isPresent());
        assertEquals(selfPid, instantOpt.get().pid());
        assertTrue(instantOpt.get().alive());
        assertEquals(-1.0, instantOpt.get().cpuPercent());

        Optional<SystemResourceUtils.ProcessInfo> sampledOpt =
                SystemResourceUtils.sampleProcessInfo(selfPid, Duration.ofMillis(120));
        assertTrue(sampledOpt.isPresent());
        SystemResourceUtils.ProcessInfo proc = sampledOpt.get();
        assertTrue(proc.cpuPercent() == -1.0 || proc.cpuPercent() >= 0.0);
        assertTrue(proc.cpuSystemPercent() == -1.0
                || (proc.cpuSystemPercent() >= 0.0 && proc.cpuSystemPercent() <= 100.0));
        if (!SystemResourceUtils.isWindows()) {
            assertTrue(proc.rssBytes() > 0L, "Unix/macOS/Linux 应能采集到当前进程 RSS 物理内存");
        }

        // 非法或不存在 PID 安全返回 empty
        assertTrue(SystemResourceUtils.getProcessInfo(0L).isEmpty());
        assertTrue(SystemResourceUtils.getProcessInfo(-5L).isEmpty());
        assertTrue(SystemResourceUtils.sampleProcessInfo(999_999_999L, Duration.ofMillis(100)).isEmpty());

        // 按关键字检索应能命中当前 java 进程，空关键字返回空列表
        assertTrue(SystemResourceUtils.findProcessesByKeyword(" ").isEmpty());
        List<SystemResourceUtils.ProcessInfo> javaProcs = SystemResourceUtils.findProcessesByKeyword("java");
        assertTrue(javaProcs.stream().anyMatch(p -> p.pid() == selfPid));
    }

    @Test
    void shouldInspectDiskInfoAndValidateThresholds() {
        Path futureUploadDir = tempDir.resolve("2026/12/nested-upload");
        SystemResourceUtils.DiskInfo disk = SystemResourceUtils.getDiskInfo(futureUploadDir);
        assertTrue(disk.totalBytes() > 0L);
        assertTrue(disk.usableBytes() >= 0L);
        assertTrue(disk.usableBytes() <= disk.totalBytes());
        assertEquals(disk.totalBytes() - disk.usableBytes(), disk.usedBytes());
        assertTrue(disk.usagePercent() >= 0.0 && disk.usagePercent() <= 100.0);

        assertTrue(SystemResourceUtils.getDiskInfo(null).totalBytes() > 0L);
        assertTrue(SystemResourceUtils.hasEnoughDiskSpace(futureUploadDir, 0L));
        assertTrue(SystemResourceUtils.hasEnoughDiskSpace(futureUploadDir, 1L));
        assertFalse(SystemResourceUtils.hasEnoughDiskSpace(futureUploadDir, Long.MAX_VALUE));

        assertTrue(SystemResourceUtils.isDiskUsageAbove(futureUploadDir, 0.0));
        assertThrows(IllegalArgumentException.class,
                () -> SystemResourceUtils.isDiskUsageAbove(futureUploadDir, Double.NaN));
        assertThrows(IllegalArgumentException.class,
                () -> SystemResourceUtils.isDiskUsageAbove(futureUploadDir, -1.0));
        assertThrows(IllegalArgumentException.class,
                () -> SystemResourceUtils.isDiskUsageAbove(futureUploadDir, 101.0));

        List<SystemResourceUtils.DiskInfo> disks = SystemResourceUtils.listDiskInfos();
        assertFalse(disks.isEmpty());
        assertTrue(SystemResourceUtils.listDiskInfos(true).size() >= disks.size());
        assertThrows(UnsupportedOperationException.class, () -> disks.add(disk));
    }

    @Test
    void shouldParseLinuxProcNetDiskTempCpuAndHardwareFixturesAccurately() {
        // 1. /proc/net/dev 解析与带宽速率计算（模拟 1 秒内接收 +2MB、发送 +512KB，过滤 lo）
        String net1 = """
                Inter-|   Receive                                                |  Transmit
                 face |bytes    packets errs drop fifo frame compressed multicast|bytes    packets errs drop fifo colls carrier compressed
                    lo: 1000000 100 0 0 0 0 0 0 1000000 100 0 0 0 0 0 0
                  eth0: 1048576 1000 0 0 0 0 0 0 2097152 1500 0 0 0 0 0 0
                """;
        String net2 = """
                Inter-|   Receive                                                |  Transmit
                 face |bytes    packets errs drop fifo frame compressed multicast|bytes    packets errs drop fifo colls carrier compressed
                    lo: 2000000 200 0 0 0 0 0 0 2000000 200 0 0 0 0 0 0
                  eth0: 3145728 3000 0 0 0 0 0 0 2621440 2000 0 0 0 0 0 0
                """;
        Map<String, long[]> n1 = SystemResourceUtils.parseLinuxNetDev(net1, false);
        Map<String, long[]> n2 = SystemResourceUtils.parseLinuxNetDev(net2, false);
        assertFalse(n1.containsKey("lo"));
        List<SystemResourceUtils.NetworkTrafficInfo> traffic =
                SystemResourceUtils.computeNetworkTraffic(n1, n2, 1_000_000_000L);
        assertEquals(1, traffic.size());
        assertEquals("eth0", traffic.get(0).interfaceName());
        assertEquals(2_097_152L, traffic.get(0).rxBytesPerSec());
        assertEquals(524_288L, traffic.get(0).txBytesPerSec());
        assertTrue(traffic.get(0).rxRateReadable().endsWith("/s"));

        // 2. /proc/diskstats 解析与 IOPS / 读写速率计算（忽略 loop0，统计 nvme0n1：读+200次/2048扇区=1MB，写+100次/1024扇区=512KB）
        String disk1 = """
                   7 0 loop0 100 0 200 10 0 0 0 0 0 10 10
                 259 0 nvme0n1 1000 0 10000 500 500 0 20000 300 0 600 800
                """;
        String disk2 = """
                   7 0 loop0 200 0 400 20 0 0 0 0 0 20 20
                 259 0 nvme0n1 1200 0 12048 600 600 0 21024 350 0 700 950
                """;
        Map<String, long[]> d1 = SystemResourceUtils.parseLinuxDiskStats(disk1);
        Map<String, long[]> d2 = SystemResourceUtils.parseLinuxDiskStats(disk2);
        assertFalse(d1.containsKey("loop0"));
        List<SystemResourceUtils.DiskIoInfo> ios =
                SystemResourceUtils.computeDiskIo(d1, d2, 1_000_000_000L);
        assertEquals(1, ios.size());
        assertEquals("nvme0n1", ios.get(0).deviceName());
        assertEquals(200.0, ios.get(0).readIops());
        assertEquals(100.0, ios.get(0).writeIops());
        assertEquals(300.0, ios.get(0).totalIops());
        assertEquals(1_048_576L, ios.get(0).readBytesPerSec());
        assertEquals(524_288L, ios.get(0).writeBytesPerSec());

        // 3. 温度、CPU 型号与进程 VmRSS 解析
        assertEquals(46.5, SystemResourceUtils.parseMillidegreeCelsius("46500\n"));
        assertEquals(52.0, SystemResourceUtils.parseMillidegreeCelsius("52"));
        assertEquals(0.5, SystemResourceUtils.parseMillidegreeCelsius("500"));
        assertEquals(-0.5, SystemResourceUtils.parseMillidegreeCelsius("-500"));
        assertNull(SystemResourceUtils.parseMillidegreeCelsius("999000"));
        assertNull(SystemResourceUtils.parseMillidegreeCelsius("not-a-number"));

        String cpuInfo = "processor\t: 0\nvendor_id\t: GenuineIntel\nmodel\t\t: 106\nmodel name\t: Intel(R) Xeon(R) Gold 6330\n";
        assertEquals("Intel(R) Xeon(R) Gold 6330", SystemResourceUtils.parseLinuxCpuModel(cpuInfo));
        assertEquals("Phytium FT-2000+/64",
                SystemResourceUtils.parseLinuxCpuModel("processor\t: 0\nHardware\t: Phytium FT-2000+/64\n"));
        assertEquals("Loongson-3A5000",
                SystemResourceUtils.parseLinuxCpuModel("processor\t: 0\ncpu model\t: Loongson-3A5000\n"));

        assertEquals(131_072L * 1024L,
                SystemResourceUtils.parseLinuxProcVmRssBytes("Name:\tjava\nVmRSS:\t  131072 kB\nThreads:\t42\n"));

        // 4. Linux /proc/meminfo、/proc/loadavg、/proc/stat 细分 CPU（含 iowait）解析校验
        String memInfoText = """
                MemTotal:       16384000 kB
                MemFree:         1024000 kB
                MemAvailable:   12288000 kB
                Buffers:          512000 kB
                Cached:         10752000 kB
                """;
        long[] parsedMem = SystemResourceUtils.parseLinuxMemInfo(memInfoText);
        assertNotNull(parsedMem);
        assertEquals(16384000L * 1024L, parsedMem[0]);
        assertEquals(12288000L * 1024L, parsedMem[1]);

        SystemResourceUtils.LoadAverageInfo loadAvg =
                SystemResourceUtils.parseLinuxLoadAvg("0.42 0.35 0.28 2/315 12345\n");
        assertNotNull(loadAvg);
        assertEquals(0.42, loadAvg.load1m());
        assertEquals(0.35, loadAvg.load5m());
        assertEquals(0.28, loadAvg.load15m());
        assertEquals(2, loadAvg.runningThreads());
        assertEquals(315, loadAvg.totalThreads());

        long[] cpu1 = SystemResourceUtils.parseLinuxCpuStat("cpu  1000 100 500 8000 400 0 0 0 0 0\n");
        long[] cpu2 = SystemResourceUtils.parseLinuxCpuStat("cpu  1250 150 600 8500 500 0 0 0 0 0\n");
        // 增量：user=300, sys=100, idle=500, iowait=100 -> total=1000 => user=30%, sys=10%, iowait=10%, idle=50%, totalUsage=40%
        SystemResourceUtils.LinuxCpuStatInfo cpuStat = SystemResourceUtils.computeLinuxCpuStat(cpu1, cpu2);
        assertNotNull(cpuStat);
        assertEquals(30.0, cpuStat.userPercent());
        assertEquals(10.0, cpuStat.systemPercent());
        assertEquals(10.0, cpuStat.iowaitPercent());
        assertEquals(50.0, cpuStat.idlePercent());
        assertEquals(40.0, cpuStat.totalUsagePercent());

        // 5. 单次采样窗口全景快照 + 非 Linux 平台安全降级校验
        SystemResourceUtils.LinuxFullSnapshot fullSnap =
                SystemResourceUtils.sampleLinuxFullSnapshot(Duration.ofMillis(120));
        assertNotNull(fullSnap);
        assertTrue(JsonUtils.isValidJson(JsonUtils.toJson(fullSnap)));
        if (!SystemResourceUtils.isLinux()) {
            assertTrue(SystemResourceUtils.sampleLinuxNetworkTraffic(Duration.ofMillis(100), false).isEmpty());
            assertTrue(SystemResourceUtils.sampleLinuxDiskIo(Duration.ofMillis(100)).isEmpty());
            assertTrue(SystemResourceUtils.getLinuxCpuTemperatures().isEmpty());
            assertTrue(SystemResourceUtils.sampleLinuxCpuStat(Duration.ofMillis(100)).isEmpty());
            assertEquals(-1.0, SystemResourceUtils.getLinuxCpuTemperatureCelsius());
            assertEquals("N/A", SystemResourceUtils.getLinuxHardwareInfo().productSerial());
        }
    }
}
