package com.acjs.tpcm.framework.security.manager;

import com.acjs.tpcm.common.crypto.DigestUtils;
import com.acjs.tpcm.common.crypto.Sm2Utils;
import com.acjs.tpcm.common.crypto.Sm4Utils;
import com.acjs.tpcm.common.enums.ResultCode;
import com.acjs.tpcm.common.exception.BizException;
import com.acjs.tpcm.framework.cache.RedisUtils;
import com.acjs.tpcm.framework.config.TpcmProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 服务端国密密钥管理与敏感口令安全解密服务
 * <p>
 * 核心用途与集群一致性保障：
 * 1. SM2 密钥对按三级优先级初始化：
 *    (a) 优先读取显式配置的 {@code tpcm.security.sm2-public-key / sm2-private-key}；
 *    (b) 未显式配置时，通过 Redis 原子写入并共享 SM4 加密后的密钥对（{@code tpcm:security:sm2:keypair}），
 *        彻底解决多节点集群“Node-1 下发公钥、Node-2 收到登录密文无法解密”以及单机重启旧登录页失效问题；
 *    (c) 若启动瞬间 Redis 暂不可达，降级为本机内存临时密钥对并输出告警。
 * 2. 口令载荷格式约定为 {@code "毫秒时间戳|明文密码"}，强校验 5 分钟窗口防抓包重放攻击；
 * 3. 提供基于系统主密钥的国密 SM4 对称加解密方法，用于安全加密存储数据库中的第三方 {@code AppSecret}。
 * </p>
 */
@Service
public class ServerCryptoService {

    private static final Logger log = LoggerFactory.getLogger(ServerCryptoService.class);

    /**
     * Redis 集群共享 SM2 密钥对键名（存储 SM4 加密后的 "publicKeyHex|privateKeyHex"）
     */
    public static final String REDIS_SM2_KEYPAIR_KEY = "tpcm:security:sm2:keypair";

    /**
     * 口令加密时间戳防重放允许最大偏差：5 分钟（300,000 毫秒），总接受窗口为 ±5 分钟（10 分钟）
     */
    private static final long PASSWORD_TIMESTAMP_WINDOW_MS = 300_000L;
    /**
     * 口令密文防重放 Redis 保留时长：12 分钟（必须严格大于 2 倍时间偏差窗口，杜绝前置时间偏移重放）
     */
    private static final Duration PASSWORD_REPLAY_TTL = Duration.ofMinutes(12);
    /**
     * 解密异常时从 Redis 重新同步共享 SM2 密钥对的最小冷却间隔（防止错误密文触发高频 Redis 读取）
     */
    private static final long SM2_RESYNC_COOLDOWN_MS = 5_000L;
    private static final String DEFAULT_DEV_SM4_KEY = "3c8f9a2b4d6e105789ab0cdef1234567";
    private static final String SM2_ROTATE_LOCK_KEY = "tpcm:lock:security:sm2-keypair";
    private static final String PASSWORD_REPLAY_PREFIX = "tpcm:auth:pwd-replay:";

    private volatile Sm2Utils.Sm2KeyPair serverSm2KeyPair;
    private final boolean explicitStaticKeyPair;
    private final AtomicLong lastSm2ResyncMillis = new AtomicLong(0L);
    private final String sm4MasterKeyHex;
    private final RedisUtils redisUtils;

    public ServerCryptoService(TpcmProperties properties, RedisUtils redisUtils) {
        this.redisUtils = redisUtils;
        String configuredKey = properties.getSecurity().getSm4MasterKey();
        this.sm4MasterKeyHex = (configuredKey == null || configuredKey.isBlank())
                ? DEFAULT_DEV_SM4_KEY
                : configuredKey.trim();
        if (DEFAULT_DEV_SM4_KEY.equalsIgnoreCase(this.sm4MasterKeyHex)) {
            log.warn("当前正在使用内置默认 tpcm.security.sm4-master-key，正式上线建议在配置文件中替换为项目专属 32 位 Hex 密钥");
        }
        String cfgPub = properties.getSecurity().getSm2PublicKey();
        String cfgPriv = properties.getSecurity().getSm2PrivateKey();
        this.explicitStaticKeyPair = (cfgPub != null && !cfgPub.isBlank() && cfgPriv != null && !cfgPriv.isBlank());
        this.serverSm2KeyPair = resolveOrBootstrapSm2KeyPair(properties, redisUtils);
        log.info("服务端国密 SM2 密钥对已就绪，公钥前16位={}...",
                serverSm2KeyPair.publicKeyHex().substring(0, 16));
    }

    private Sm2Utils.Sm2KeyPair resolveOrBootstrapSm2KeyPair(TpcmProperties properties, RedisUtils redisUtils) {
        String cfgPub = properties.getSecurity().getSm2PublicKey();
        String cfgPriv = properties.getSecurity().getSm2PrivateKey();
        if (cfgPub != null && !cfgPub.isBlank() && cfgPriv != null && !cfgPriv.isBlank()) {
            log.info("使用配置文件显式指定的固定国密 SM2 密钥对");
            return new Sm2Utils.Sm2KeyPair(cfgPub.trim(), cfgPriv.trim());
        }

        // 未显式配置时，优先从 Redis 共享读取或原子初始化集群统一密钥对（经 SM4 主密钥加密落入 Redis）
        try {
            String existingCipher = redisUtils.getString(REDIS_SM2_KEYPAIR_KEY);
            Sm2Utils.Sm2KeyPair parsed = parseEncryptedKeyPair(existingCipher);
            if (parsed != null) {
                log.info("已从 Redis 加载集群共享国密 SM2 密钥对");
                return parsed;
            }

            // 若 Redis 中存在旧密钥加密且当前无法解密的脏数据（如 SM4 主密钥轮换后），加短锁原子覆盖；抢锁失败时短退避回读胜出节点密钥
            if (existingCipher != null && !existingCipher.isBlank()) {
                Sm2Utils.Sm2KeyPair refreshed = refreshUnreadableKeyPair(redisUtils);
                if (refreshed != null) {
                    return refreshed;
                }
            }

            Sm2Utils.Sm2KeyPair generated = Sm2Utils.generateKeyPair();
            String encrypted = Sm4Utils.encryptCbcAutoIv(
                    sm4MasterKeyHex, generated.publicKeyHex() + "|" + generated.privateKeyHex());
            // 原子抢注（持久存储不过期，避免系统运行满一年后自动失效引发集群脑裂）；若并发启动被其他节点抢先写入，则回读对端写入的共享密钥对
            boolean won = redisUtils.setIfAbsent(REDIS_SM2_KEYPAIR_KEY, encrypted, null);
            if (won) {
                log.info("已生成并向 Redis 写入集群共享国密 SM2 密钥对");
                return generated;
            }
            Sm2Utils.Sm2KeyPair winnerPair = parseEncryptedKeyPair(redisUtils.getString(REDIS_SM2_KEYPAIR_KEY));
            if (winnerPair != null) {
                return winnerPair;
            }
            return generated;
        } catch (Exception e) {
            log.warn("从 Redis 共享 SM2 密钥对失败（降级为本机临时密钥对，集群模式请检查 Redis 连接）: {}", e.getMessage());
            return Sm2Utils.generateKeyPair();
        }
    }

    private Sm2Utils.Sm2KeyPair refreshUnreadableKeyPair(RedisUtils redisUtils) {
        try {
            return redisUtils.executeWithLock(SM2_ROTATE_LOCK_KEY, Duration.ofSeconds(15), () -> {
                Sm2Utils.Sm2KeyPair doubleCheck = parseEncryptedKeyPair(redisUtils.getString(REDIS_SM2_KEYPAIR_KEY));
                if (doubleCheck != null) {
                    return doubleCheck;
                }
                Sm2Utils.Sm2KeyPair fresh = Sm2Utils.generateKeyPair();
                String freshCipher = Sm4Utils.encryptCbcAutoIv(
                        sm4MasterKeyHex, fresh.publicKeyHex() + "|" + fresh.privateKeyHex());
                redisUtils.setString(REDIS_SM2_KEYPAIR_KEY, freshCipher);
                log.warn("检测到 Redis 共享 SM2 密钥对无法解密，已持锁刷新为新集群密钥对");
                return fresh;
            });
        } catch (BizException lockBusy) {
            // 集群并发启动时其他节点正持锁刷新，短暂等待并回读胜出节点写入的集群共享密钥
            for (int attempt = 0; attempt < 6; attempt++) {
                try {
                    Thread.sleep(250L);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    break;
                }
                Sm2Utils.Sm2KeyPair synced = parseEncryptedKeyPair(redisUtils.getString(REDIS_SM2_KEYPAIR_KEY));
                if (synced != null) {
                    log.info("并发启动等待后已同步集群共享 SM2 密钥对");
                    return synced;
                }
            }
            return null;
        }
    }

    private Sm2Utils.Sm2KeyPair parseEncryptedKeyPair(String cipher) {
        if (cipher == null || cipher.isBlank()) {
            return null;
        }
        try {
            String plain = Sm4Utils.decryptCbcAutoIv(sm4MasterKeyHex, cipher);
            int idx = plain.indexOf('|');
            if (idx > 0 && idx < plain.length() - 1) {
                return new Sm2Utils.Sm2KeyPair(plain.substring(0, idx), plain.substring(idx + 1));
            }
        } catch (Exception e) {
            log.warn("解密 Redis 中的共享 SM2 密钥对失败（可能 SM4 主密钥已变更）: {}", e.getMessage());
        }
        return null;
    }

    /**
     * 获取下发给前端的 130 位十六进制 SM2 非压缩公钥（04 开头）
     */
    public String getSm2PublicKeyHex() {
        return serverSm2KeyPair.publicKeyHex();
    }

    public String getSm2PrivateKeyHex() {
        return serverSm2KeyPair.privateKeyHex();
    }

    /**
     * 解密前端通过 SM2 公钥加密传输的口令密文，并校验防重放时间戳
     * <p>
     * 前端加密明文约定格式：{@code timestampMillis + "|" + rawPassword}
     * </p>
     */
    public String decryptPasswordPayload(String cipherHex) {
        if (cipherHex == null || cipherHex.isBlank()) {
            throw new BizException("密码密文不能为空");
        }
        String decrypted;
        try {
            decrypted = Sm2Utils.decryptHex(serverSm2KeyPair.privateKeyHex(), cipherHex);
        } catch (Exception e) {
            // 若启动阶段曾偶发 Redis 抖动导致本地密钥偏离集群共享密钥，按冷却窗重拉一次 Redis 后重试解密
            if (tryResyncSm2KeyPairFromRedis()) {
                try {
                    decrypted = Sm2Utils.decryptHex(serverSm2KeyPair.privateKeyHex(), cipherHex);
                } catch (Exception retryEx) {
                    throw new BizException(ResultCode.CRYPTO_VERIFY_FAILED, "密码国密SM2解密失败，请刷新页面重试");
                }
            } else {
                throw new BizException(ResultCode.CRYPTO_VERIFY_FAILED, "密码国密SM2解密失败，请刷新页面重试");
            }
        }

        int sepIdx = decrypted.indexOf('|');
        if (sepIdx <= 0) {
            throw new BizException(ResultCode.CRYPTO_VERIFY_FAILED, "密码安全载荷缺少防重放时间戳");
        }
        String tsPart = decrypted.substring(0, sepIdx);
        String realPassword = decrypted.substring(sepIdx + 1);
        try {
            long clientTs = Long.parseLong(tsPart);
            if (Math.abs(System.currentTimeMillis() - clientTs) > PASSWORD_TIMESTAMP_WINDOW_MS) {
                throw new BizException(ResultCode.CRYPTO_VERIFY_FAILED, "登录请求时间戳已过期（请检查本机时间是否准确）");
            }
        } catch (NumberFormatException ex) {
            throw new BizException(ResultCode.CRYPTO_VERIFY_FAILED, "密码安全载荷时间戳格式非法");
        }

        // 12 分钟窗口内密文防重放（> 2 × ±5分钟偏差窗口）：先归一化密文再计算摘要，防止大小写/空白/前缀变体绕过
        String canonicalCipher = canonicalizeSm2CipherHex(cipherHex);
        String replayKey = PASSWORD_REPLAY_PREFIX + DigestUtils.sm3Hex(canonicalCipher);
        try {
            if (!redisUtils.setIfAbsent(replayKey, "1", PASSWORD_REPLAY_TTL)) {
                throw new BizException(ResultCode.CRYPTO_VERIFY_FAILED, "检测到重复提交的加密口令载荷，请重新输入并提交");
            }
        } catch (BizException ex) {
            throw ex;
        } catch (Exception e) {
            log.warn("口令密文防重放写入 Redis 跳过: {}", e.getMessage());
        }
        return realPassword;
    }

    private boolean tryResyncSm2KeyPairFromRedis() {
        if (explicitStaticKeyPair) {
            return false;
        }
        long now = System.currentTimeMillis();
        long prev = lastSm2ResyncMillis.get();
        if (now - prev < SM2_RESYNC_COOLDOWN_MS || !lastSm2ResyncMillis.compareAndSet(prev, now)) {
            return false;
        }
        try {
            Sm2Utils.Sm2KeyPair synced = parseEncryptedKeyPair(redisUtils.getString(REDIS_SM2_KEYPAIR_KEY));
            if (synced != null && !synced.publicKeyHex().equals(serverSm2KeyPair.publicKeyHex())) {
                this.serverSm2KeyPair = synced;
                log.info("已从 Redis 重新同步集群共享国密 SM2 密钥对，公钥前16位={}...",
                        synced.publicKeyHex().substring(0, 16));
                return true;
            }
        } catch (Exception e) {
            log.debug("重拉 Redis 共享 SM2 密钥对跳过: {}", e.getMessage());
        }
        return false;
    }

    private String canonicalizeSm2CipherHex(String rawHex) {
        String compact = rawHex.replaceAll("\\s+", "").toLowerCase();
        // 统一去除单次 04 非压缩点前缀差异（前端 sm-crypto 无 04，Java 端带 04），确保同一密文始终映射到同一防重放键
        if (compact.length() > 194 && compact.startsWith("04")) {
            return compact.substring(2);
        }
        return compact;
    }

    /**
     * 使用服务端国密 SM4 主密钥加密敏感凭证（带随机 IV，用于落库存储 AppSecret 等）
     */
    public String encryptStorageSecret(String plainSecret) {
        return Sm4Utils.encryptCbcAutoIv(sm4MasterKeyHex, plainSecret);
    }

    /**
     * 解密数据库中国密 SM4 加密存储的敏感凭证
     */
    public String decryptStorageSecret(String cipherSecret) {
        return Sm4Utils.decryptCbcAutoIv(sm4MasterKeyHex, cipherSecret);
    }
}
