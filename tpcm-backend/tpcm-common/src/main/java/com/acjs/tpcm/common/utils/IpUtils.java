package com.acjs.tpcm.common.utils;

import java.math.BigInteger;
import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.util.Enumeration;
import java.util.function.Function;
import java.util.regex.Pattern;

/**
 * 全场景网络与 IP 工具类（纯 JDK 实现，零 Servlet 容器强耦合）
 * <p>
 * 覆盖能力：
 * 1. 多级反向代理（Nginx / 负载均衡）客户端真实 IP 安全提取（通过 {@link Function} 解耦 HttpServletRequest）；
 * 2. IPv4 与 IPv6 地址格式合法性校验；
 * 3. 内网私有保留地址（10.x、172.16~31.x、192.168.x、127.x、::1、fe80:: 等）识别；
 * 4. IPv4 字符串与无符号长整型（long）双向互转；
 * 5. CIDR 子网网段白名单精准匹配（同时支持单 IP、通配符 *、IPv4/IPv6 CIDR 如 192.168.1.0/24）；
 * 6. 获取宿主机真实非回环网卡局域网 IP。
 * </p>
 */
public final class IpUtils {

    private static final String UNKNOWN = "unknown";
    private static final String LOCALHOST_IPV4 = "127.0.0.1";
    private static final String LOCALHOST_IPV6 = "0:0:0:0:0:0:0:1";

    private static final Pattern IPV4_REGEX = Pattern.compile(
            "^((25[0-5]|2[0-4]\\d|1\\d{2}|[1-9]?\\d)\\.){3}(25[0-5]|2[0-4]\\d|1\\d{2}|[1-9]?\\d)$");

    /**
     * IPv6 字符集预过滤正则：仅允许十六进制、冒号和嵌入式 IPv4 点号，彻底阻止非法字符串触发 OS DNS 阻塞解析
     */
    private static final Pattern IPV6_ALLOWED_CHARS = Pattern.compile("^[0-9a-fA-F:.]{2,45}$");

    private IpUtils() {
    }

    /**
     * 从反向代理请求头安全提取客户端真实 IP
     * <p>
     * 防伪造策略：仅当直连来源 {@code remoteAddr} 为本机回环或内网代理地址时，才信任反代请求头；
     * 优先读取网关覆写的 {@code X-Real-IP}，其次从 {@code X-Forwarded-For} 右侧跳过内网代理取最右非代理地址，
     * 防止公网客户端通过伪造 {@code X-Forwarded-For: 127.0.0.1} 绕过白名单或限流。
     * </p>
     *
     * @param headerGetter 请求头读取函数（例如 {@code request::getHeader}）
     * @param remoteAddr   底层 Socket 直连地址（例如 {@code request.getRemoteAddr()}）
     * @return 净化后的真实客户端 IP
     */
    public static String extractClientIp(Function<String, String> headerGetter, String remoteAddr) {
        String normalizedRemote = normalizeLocalhost(remoteAddr == null ? LOCALHOST_IPV4 : remoteAddr.trim());
        // 直连来源为公网地址时，绝不信任客户端可控的代理请求头
        if (headerGetter == null || !isInternalIp(normalizedRemote)) {
            return normalizedRemote;
        }

        // 1. 优先读取 Nginx 强制覆写的 X-Real-IP（$remote_addr）
        String realIp = headerGetter.apply("X-Real-IP");
        if (isValidHeaderIp(realIp) && isValidIp(realIp.trim())) {
            return normalizeLocalhost(realIp.trim());
        }

        // 2. 解析 X-Forwarded-For：从右向左跳过可信内网代理，取最右合法客户端 IP
        String xff = headerGetter.apply("X-Forwarded-For");
        if (isValidHeaderIp(xff)) {
            String[] segments = xff.split(",");
            String fallbackValid = null;
            for (int i = segments.length - 1; i >= 0; i--) {
                String candidate = segments[i].trim();
                if (!isValidHeaderIp(candidate) || !isValidIp(candidate)) {
                    continue;
                }
                String normalized = normalizeLocalhost(candidate);
                if (fallbackValid == null) {
                    fallbackValid = normalized;
                }
                if (!isInternalIp(normalized)) {
                    return normalized;
                }
            }
            if (fallbackValid != null) {
                return fallbackValid;
            }
        }

        return normalizedRemote;
    }

    /**
     * 判断是否为合法的 IPv4 地址
     */
    public static boolean isValidIpv4(String ip) {
        return ip != null && IPV4_REGEX.matcher(ip.trim()).matches();
    }

    /**
     * 判断是否为合法的 IPv6 字面量地址（纯内存语法解析，绝不触发操作系统阻塞 DNS 解析）
     */
    public static boolean isValidIpv6(String ip) {
        if (ip == null) {
            return false;
        }
        String trimmed = ip.trim();
        if (!trimmed.contains(":") || !IPV6_ALLOWED_CHARS.matcher(trimmed).matches()) {
            return false;
        }
        if (trimmed.contains(":::")) {
            return false;
        }
        int doubleColonIdx = trimmed.indexOf("::");
        if (doubleColonIdx >= 0 && trimmed.indexOf("::", doubleColonIdx + 2) >= 0) {
            return false;
        }
        if ((trimmed.startsWith(":") && !trimmed.startsWith("::"))
                || (trimmed.endsWith(":") && !trimmed.endsWith("::"))) {
            return false;
        }
        return isStrictIpv6Literal(trimmed, doubleColonIdx);
    }

    private static boolean isStrictIpv6Literal(String addr, int doubleColonIdx) {
        if ("::".equals(addr)) {
            return true;
        }
        String left = doubleColonIdx >= 0 ? addr.substring(0, doubleColonIdx) : addr;
        String right = doubleColonIdx >= 0 ? addr.substring(doubleColonIdx + 2) : "";
        int leftGroups = countIpv6Groups(left, doubleColonIdx < 0);
        if (leftGroups < 0) {
            return false;
        }
        int rightGroups = countIpv6Groups(right, true);
        if (rightGroups < 0) {
            return false;
        }
        if (doubleColonIdx >= 0) {
            return leftGroups + rightGroups < 8;
        }
        return leftGroups == 8;
    }

    private static int countIpv6Groups(String part, boolean allowEmbeddedIpv4AtEnd) {
        if (part.isEmpty()) {
            return 0;
        }
        String[] tokens = part.split(":", -1);
        int groups = 0;
        for (int i = 0; i < tokens.length; i++) {
            String tok = tokens[i];
            if (tok.isEmpty()) {
                return -1;
            }
            if (tok.contains(".")) {
                if (!allowEmbeddedIpv4AtEnd || i != tokens.length - 1 || !isValidIpv4(tok)) {
                    return -1;
                }
                groups += 2;
            } else {
                if (tok.length() > 4) {
                    return -1;
                }
                for (int c = 0; c < tok.length(); c++) {
                    char ch = tok.charAt(c);
                    boolean hex = (ch >= '0' && ch <= '9') || (ch >= 'a' && ch <= 'f') || (ch >= 'A' && ch <= 'F');
                    if (!hex) {
                        return -1;
                    }
                }
                groups += 1;
            }
        }
        return groups;
    }

    /**
     * 判断是否为合法的 IPv4 或 IPv6 地址
     */
    public static boolean isValidIp(String ip) {
        return isValidIpv4(ip) || isValidIpv6(ip);
    }

    /**
     * 判断是否为内网私有保留地址或本地回环地址
     */
    public static boolean isInternalIp(String ip) {
        if (ip == null || ip.isBlank()) {
            return false;
        }
        String clean = normalizeLocalhost(ip.trim());
        if (LOCALHOST_IPV4.equals(clean) || "::1".equals(clean)) {
            return true;
        }
        if (!isValidIp(clean)) {
            return false;
        }
        try {
            InetAddress addr = InetAddress.getByName(clean);
            if (addr.isLoopbackAddress() || addr.isSiteLocalAddress() || addr.isLinkLocalAddress() || addr.isAnyLocalAddress()) {
                return true;
            }
            // RFC 4193 IPv6 ULA 私有保留段 fc00::/7（含 fd00::/8）
            if (addr instanceof Inet6Address) {
                byte[] bytes = addr.getAddress();
                return (bytes[0] & 0xFE) == 0xFC;
            }
            return false;
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * 将点分十进制 IPv4 转换为无符号长整型（0 ~ 4294967295L）
     */
    public static long ipv4ToLong(String ipv4) {
        if (!isValidIpv4(ipv4)) {
            throw new IllegalArgumentException("非法的 IPv4 地址: " + ipv4);
        }
        String[] parts = ipv4.trim().split("\\.");
        return (Long.parseLong(parts[0]) << 24)
                | (Long.parseLong(parts[1]) << 16)
                | (Long.parseLong(parts[2]) << 8)
                | Long.parseLong(parts[3]);
    }

    /**
     * 将无符号长整型还原为点分十进制 IPv4 字符串
     */
    public static String longToIpv4(long ipLong) {
        return ((ipLong >> 24) & 0xFF) + "."
                + ((ipLong >> 16) & 0xFF) + "."
                + ((ipLong >> 8) & 0xFF) + "."
                + (ipLong & 0xFF);
    }

    /**
     * 校验客户端 IP 是否命中逗号分隔的白名单规则（支持 * 通配、精确单 IP、CIDR 子网如 10.20.0.0/16）
     *
     * @param clientIp      待检测客户端 IP
     * @param whitelistRule 白名单配置串（例如 "127.0.0.1, 192.168.1.0/24, 10.10.0.5"；空或 "*" 代表不限制）
     * @return true 表示允许通行
     */
    public static boolean matchWhitelist(String clientIp, String whitelistRule) {
        if (whitelistRule == null || whitelistRule.isBlank() || "*".equals(whitelistRule.trim())) {
            return true;
        }
        if (clientIp == null || clientIp.isBlank()) {
            return false;
        }
        String rawClient = clientIp.trim();
        String normalizedClient = normalizeLocalhost(rawClient);
        String[] rules = whitelistRule.split(",");
        for (String rawRule : rules) {
            String rule = rawRule.trim();
            if (rule.isEmpty()) {
                continue;
            }
            if ("*".equals(rule) || normalizeLocalhost(rule).equalsIgnoreCase(normalizedClient)) {
                return true;
            }
            // CIDR 匹配同时尝试原始 IP 与回环归一化 IP，确保 ::1 既能命中 ::1/128 也能兼容 127.0.0.0/8
            if (rule.contains("/") && (matchSingleCidr(rawClient, rule)
                    || (!rawClient.equals(normalizedClient) && matchSingleCidr(normalizedClient, rule)))) {
                return true;
            }
        }
        return false;
    }

    /**
     * 判断单个 IP 是否落在指定 CIDR 子网段内（同时兼容 IPv4 与 IPv6 CIDR）
     */
    public static boolean matchSingleCidr(String ip, String cidr) {
        try {
            String[] parts = cidr.trim().split("/");
            if (parts.length != 2) {
                return false;
            }
            String targetIp = ip == null ? "" : ip.trim();
            String networkIp = parts[0].trim();
            if (!isValidIp(targetIp) || !isValidIp(networkIp)) {
                return false;
            }
            InetAddress targetAddr = InetAddress.getByName(targetIp);
            InetAddress networkAddr = InetAddress.getByName(networkIp);
            byte[] targetBytes = targetAddr.getAddress();
            byte[] networkBytes = networkAddr.getAddress();
            if (targetBytes.length != networkBytes.length) {
                return false;
            }
            int prefixLen = Integer.parseInt(parts[1].trim());
            int maxBits = targetBytes.length * 8;
            if (prefixLen < 0 || prefixLen > maxBits) {
                return false;
            }
            BigInteger targetInt = new BigInteger(1, targetBytes);
            BigInteger networkInt = new BigInteger(1, networkBytes);
            BigInteger mask = prefixLen == 0
                    ? BigInteger.ZERO
                    : BigInteger.ONE.shiftLeft(maxBits).subtract(BigInteger.ONE)
                            .shiftRight(prefixLen).not()
                            .and(BigInteger.ONE.shiftLeft(maxBits).subtract(BigInteger.ONE));
            return targetInt.and(mask).equals(networkInt.and(mask));
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * 获取本机第一块活跃非回环网卡的真实局域网 IPv4 地址
     */
    public static String getLocalHostIp() {
        try {
            Enumeration<NetworkInterface> interfaces = NetworkInterface.getNetworkInterfaces();
            while (interfaces.hasMoreElements()) {
                NetworkInterface ni = interfaces.nextElement();
                if (!ni.isUp() || ni.isLoopback() || ni.isVirtual()) {
                    continue;
                }
                Enumeration<InetAddress> addresses = ni.getInetAddresses();
                while (addresses.hasMoreElements()) {
                    InetAddress addr = addresses.nextElement();
                    if (addr instanceof Inet4Address && !addr.isLoopbackAddress()) {
                        return addr.getHostAddress();
                    }
                }
            }
        } catch (Exception ignored) {
        }
        return LOCALHOST_IPV4;
    }

    private static boolean isValidHeaderIp(String val) {
        return val != null && !val.isBlank() && !UNKNOWN.equalsIgnoreCase(val.trim());
    }

    private static String normalizeLocalhost(String ip) {
        if (LOCALHOST_IPV6.equals(ip) || "::1".equals(ip)) {
            return LOCALHOST_IPV4;
        }
        return ip;
    }

    public static void main(String[] args) {
        System.out.println("本机局域网IP: " + getLocalHostIp());
        System.out.println("192.168.1.55 是否为内网IP: " + isInternalIp("192.168.1.55"));
        System.out.println("CIDR 匹配 192.168.1.88 in 192.168.1.0/24: "
                + matchWhitelist("192.168.1.88", "127.0.0.1, 192.168.1.0/24"));
        System.out.println("CIDR 拦截 192.168.2.88 in 192.168.1.0/24: "
                + matchWhitelist("192.168.2.88", "127.0.0.1, 192.168.1.0/24"));
    }
}
