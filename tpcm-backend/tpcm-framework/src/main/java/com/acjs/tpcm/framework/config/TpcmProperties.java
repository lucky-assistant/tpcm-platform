package com.acjs.tpcm.framework.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * 全局统一配置属性绑定类（对应 application.yml 中的 tpcm.* 节点）
 * <p>
 * 将安全防护白名单与国密密钥、本地文件存储路径、慢 SQL 监控阈值、
 * 可选 9010 Netty 服务与防恶意篡改 NTP 校时配置统一收口，支持 IDE 自动代码补全提示。
 * </p>
 */
@Component
@ConfigurationProperties(prefix = "tpcm")
public class TpcmProperties {

    private SecurityProps security = new SecurityProps();
    private FileProps file = new FileProps();
    private SlowSqlProps slowSql = new SlowSqlProps();
    private NettyProps netty = new NettyProps();
    private NtpProps ntp = new NtpProps();

    /**
     * 安全与鉴权配置
     */
    public static class SecurityProps {
        /**
         * 配置文件级免登录白名单路径（与 @AnonymousAccess 注解自动扫描合并生效）
         */
        private List<String> ignoreUrls = new ArrayList<>();

        /**
         * 允许跨域访问（CORS）的受信任前端源白名单（留空则不注入跨域放行头，仅按同源策略或由 Nginx 反向代理同域承接）
         */
        private List<String> allowedOrigins = new ArrayList<>();

        /**
         * 服务端用于加密数据库敏感字段（如 sys_open_app.app_secret_cipher）的 128位国密 SM4 主密钥（32位Hex）
         * 生产部署时建议在环境变量或外部配置中替换为项目专属密钥！
         */
        private String sm4MasterKey = "3c8f9a2b4d6e105789ab0cdef1234567";

        /**
         * 可选：固定服务端国密 SM2 公钥（130位 04 开头 Hex）；留空时由集群首节点生成并经 SM4 加密存入 Redis 全集群共享
         */
        private String sm2PublicKey;

        /**
         * 可选：固定服务端国密 SM2 私钥（64位 Hex）；需与 sm2PublicKey 成对配置
         */
        private String sm2PrivateKey;

        public List<String> getIgnoreUrls() {
            return ignoreUrls;
        }

        public void setIgnoreUrls(List<String> ignoreUrls) {
            this.ignoreUrls = ignoreUrls;
        }

        public List<String> getAllowedOrigins() {
            return allowedOrigins;
        }

        public void setAllowedOrigins(List<String> allowedOrigins) {
            this.allowedOrigins = allowedOrigins;
        }

        public String getSm4MasterKey() {
            return sm4MasterKey;
        }

        public void setSm4MasterKey(String sm4MasterKey) {
            this.sm4MasterKey = sm4MasterKey;
        }

        public String getSm2PublicKey() {
            return sm2PublicKey;
        }

        public void setSm2PublicKey(String sm2PublicKey) {
            this.sm2PublicKey = sm2PublicKey;
        }

        public String getSm2PrivateKey() {
            return sm2PrivateKey;
        }

        public void setSm2PrivateKey(String sm2PrivateKey) {
            this.sm2PrivateKey = sm2PrivateKey;
        }
    }

    /**
     * 本地文件上传存储配置
     */
    public static class FileProps {
        /**
         * 本地文件存储根目录（相对工作目录或绝对路径）
         */
        private String uploadDir = "./uploads";

        public String getUploadDir() {
            return uploadDir;
        }

        public void setUploadDir(String uploadDir) {
            this.uploadDir = uploadDir;
        }
    }

    /**
     * 慢 SQL 监控配置
     */
    public static class SlowSqlProps {
        /**
         * 判定为慢 SQL 的执行耗时毫秒阈值（默认 500ms）
         */
        private long thresholdMs = 500L;

        /**
         * 内存定长环形缓冲保留最近慢 SQL 条数（供监控面板安全展示，默认 100 条）
         */
        private int maxRecentSize = 100;

        public long getThresholdMs() {
            return thresholdMs;
        }

        public void setThresholdMs(long thresholdMs) {
            this.thresholdMs = thresholdMs;
        }

        public int getMaxRecentSize() {
            return maxRecentSize;
        }

        public void setMaxRecentSize(int maxRecentSize) {
            this.maxRecentSize = maxRecentSize;
        }
    }

    /**
     * 内置 Netty TCP 终端通信服务配置（默认关闭，端口 9010）
     */
    public static class NettyProps {
        private boolean enabled = false;
        private int port = 9010;
        private int readerIdleSeconds = 90;

        public boolean isEnabled() {
            return enabled;
        }

        public void setEnabled(boolean enabled) {
            this.enabled = enabled;
        }

        public int getPort() {
            return port;
        }

        public void setPort(int port) {
            this.port = port;
        }

        public int getReaderIdleSeconds() {
            return readerIdleSeconds;
        }

        public void setReaderIdleSeconds(int readerIdleSeconds) {
            this.readerIdleSeconds = readerIdleSeconds;
        }
    }

    /**
     * NTP 时钟同步与防恶意篡改哨兵配置（默认关闭）
     */
    public static class NtpProps {
        /**
         * 是否开启远程 NTP 授时服务器周期校时
         */
        private boolean enabled = false;
        /**
         * 是否开启本地宿主机时钟恶意篡改秒级侦测哨兵（独立开关，纯断网内网可单独开启）
         */
        private boolean tamperDetectEnabled = false;
        /**
         * 可信授时服务器白名单列表（主备顺序尝试）
         */
        private List<String> servers = new ArrayList<>(List.of("ntp.aliyun.com", "cn.pool.ntp.org"));
        /**
         * 定时巡检与同步周期（秒）
         */
        private int syncIntervalSeconds = 60;
        /**
         * 触发校时或篡改告警的最小时间偏差阈值（毫秒，默认 2000ms 过滤网络微抖动）
         */
        private long driftThresholdMs = 2000L;
        /**
         * 安全熔断保护上限：单次允许自动修改系统时间的最大跨度（默认 24 小时，防上游故障源吐出 1970 脏数据改崩系统）
         */
        private long maxAllowOffsetMs = 86_400_000L;
        /**
         * 是否真正调用操作系统命令（timedatectl / hwclock / date）修改宿主机时间
         */
        private boolean modifySystemClock = true;

        public boolean isEnabled() {
            return enabled;
        }

        public void setEnabled(boolean enabled) {
            this.enabled = enabled;
        }

        public boolean isTamperDetectEnabled() {
            return tamperDetectEnabled;
        }

        public void setTamperDetectEnabled(boolean tamperDetectEnabled) {
            this.tamperDetectEnabled = tamperDetectEnabled;
        }

        public List<String> getServers() {
            return servers;
        }

        public void setServers(List<String> servers) {
            this.servers = servers;
        }

        public int getSyncIntervalSeconds() {
            return syncIntervalSeconds;
        }

        public void setSyncIntervalSeconds(int syncIntervalSeconds) {
            this.syncIntervalSeconds = syncIntervalSeconds;
        }

        public long getDriftThresholdMs() {
            return driftThresholdMs;
        }

        public void setDriftThresholdMs(long driftThresholdMs) {
            this.driftThresholdMs = driftThresholdMs;
        }

        public long getMaxAllowOffsetMs() {
            return maxAllowOffsetMs;
        }

        public void setMaxAllowOffsetMs(long maxAllowOffsetMs) {
            this.maxAllowOffsetMs = maxAllowOffsetMs;
        }

        public boolean isModifySystemClock() {
            return modifySystemClock;
        }

        public void setModifySystemClock(boolean modifySystemClock) {
            this.modifySystemClock = modifySystemClock;
        }
    }

    public SecurityProps getSecurity() {
        return security;
    }

    public void setSecurity(SecurityProps security) {
        this.security = security;
    }

    public FileProps getFile() {
        return file;
    }

    public void setFile(FileProps file) {
        this.file = file;
    }

    public SlowSqlProps getSlowSql() {
        return slowSql;
    }

    public void setSlowSql(SlowSqlProps slowSql) {
        this.slowSql = slowSql;
    }

    public NettyProps getNetty() {
        return netty;
    }

    public void setNetty(NettyProps netty) {
        this.netty = netty;
    }

    public NtpProps getNtp() {
        return ntp;
    }

    public void setNtp(NtpProps ntp) {
        this.ntp = ntp;
    }
}
