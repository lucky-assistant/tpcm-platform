package com.acjs.tpcm.framework.security.manager;

import com.acjs.tpcm.common.crypto.DigestUtils;
import com.acjs.tpcm.framework.cache.RedisUtils;
import com.acjs.tpcm.framework.config.TpcmProperties;
import com.acjs.tpcm.framework.security.model.LoginUser;
import com.acjs.tpcm.framework.sse.SseSessionManager;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;

import java.security.SecureRandom;
import java.time.Duration;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.Iterator;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * 服务端受控单 Token 会话生命周期管理器
 * <p>
 * 核心机制：
 * 1. 会话双上限：支持“空闲超时（可滑动续期）+ 绝对最大在线时长（签发时固定，不受续期延长）”双控；
 * 2. 存储隔离：客户端持有 64 位 HMAC-SM3 原始访问令牌，服务端 Redis 与内存索引仅保存令牌的 SM3 单向摘要；
 * 3. 到期主动退登：Redis TTL 额外预留 5 秒缓冲，本地单调时钟每 2 秒巡检到期会话，先通过去重键协调集群单次通知，
 *    再经 SSE 推送退登提醒并发布 {@link SessionExpiredAuditEvent} 审计事件。
 * </p>
 */
@Component
public class TokenSessionManager {

    private static final Logger log = LoggerFactory.getLogger(TokenSessionManager.class);

    public static final String SESSION_KEY_PREFIX = "tpcm:auth:token:";
    private static final String USER_TOKENS_KEY_PREFIX = "tpcm:auth:user-tokens:";
    /** 防止集群多节点重复记录自然过期审计，或对已主动退登/踢出会话误记过期审计的去重键前缀 */
    private static final String EXPIRED_AUDIT_DEDUP_PREFIX = "tpcm:auth:expired-audit:";

    /** 滑动续期默认最小节流间隔（避免每次业务请求都刷新 Redis TTL） */
    private static final long RENEWAL_THROTTLE_NANOS = TimeUnit.SECONDS.toNanos(60);
    /** Redis 缓存比逻辑到期多保留 5 秒余量，便于巡检器在键消失前拿到元数据发送退登通知 */
    private static final long WATCHER_BUFFER_SECONDS = 5L;

    private static final String MSG_IDLE_EXPIRED = "您的登录凭证已空闲超时，系统已自动安全退出，请重新登录";
    private static final String MSG_ABSOLUTE_EXPIRED = "您的本次登录已达到最长有效时长，系统已自动安全退出，请重新登录";
    private static final String AUDIT_IDLE_EXPIRED = "单Token空闲超时自动退出";
    private static final String AUDIT_ABSOLUTE_EXPIRED = "单Token绝对时长到期自动退出";

    private static final SecureRandom SECURE_RANDOM = new SecureRandom();
    private static final HexFormat HEX_FORMAT = HexFormat.of();

    private final RedisUtils redisUtils;
    private final SseSessionManager sseSessionManager;
    private final ApplicationEventPublisher eventPublisher;
    /** 从主密钥派生的独立 HMAC-SM3 令牌签发密钥 */
    private final String tokenSignKey;

    /** 本节点活跃会话单调时钟跟踪表：tokenDigest -> 跟踪元数据 */
    private final Map<String, ActiveSessionTracker> trackerMap = new ConcurrentHashMap<>();
    private final ScheduledExecutorService expirationWatcher;

    /**
     * 会话自然到期事件（供审计模块异步落库登录安全日志）
     */
    public record SessionExpiredAuditEvent(Long userId, String userAccount, String loginIp, String reason) {
    }

    private static final class ActiveSessionTracker {
        final Long userId;
        final String userAccount;
        final String loginIp;
        final boolean idleRenewal;
        final long idleTtlNanos;
        /** 绝对过期截止单调时钟（0 表示未启用绝对时长限制） */
        final long absoluteExpireAtNano;
        volatile long expireAtNano;
        volatile long lastRenewedNano;

        ActiveSessionTracker(
                Long userId,
                String userAccount,
                String loginIp,
                boolean idleRenewal,
                int idleExpireMinutes,
                long nowNano,
                long initialRemainNanos,
                long absoluteExpireAtNano) {
            this.userId = userId;
            this.userAccount = userAccount;
            this.loginIp = loginIp;
            this.idleRenewal = idleRenewal;
            this.idleTtlNanos = TimeUnit.MINUTES.toNanos(Math.max(1, idleExpireMinutes));
            this.absoluteExpireAtNano = absoluteExpireAtNano;
            this.lastRenewedNano = nowNano;
            long clampedExpire = nowNano + Math.max(0L, initialRemainNanos);
            if (absoluteExpireAtNano > 0L && (clampedExpire - absoluteExpireAtNano > 0L)) {
                clampedExpire = absoluteExpireAtNano;
            }
            this.expireAtNano = clampedExpire;
        }

        boolean hasAbsoluteLimit() {
            return absoluteExpireAtNano > 0L;
        }

        boolean isAbsoluteExpired(long nowNano) {
            return absoluteExpireAtNano > 0L && (nowNano - absoluteExpireAtNano >= 0L);
        }
    }

    public TokenSessionManager(
            RedisUtils redisUtils,
            SseSessionManager sseSessionManager,
            ApplicationEventPublisher eventPublisher,
            TpcmProperties properties) {
        this.redisUtils = redisUtils;
        this.sseSessionManager = sseSessionManager;
        this.eventPublisher = eventPublisher;

        String configuredKey = (properties != null && properties.getSecurity() != null)
                ? properties.getSecurity().getSm4MasterKey()
                : null;
        String masterKey = (configuredKey != null && !configuredKey.isBlank())
                ? configuredKey.trim()
                : new TpcmProperties.SecurityProps().getSm4MasterKey();
        this.tokenSignKey = DigestUtils.sm3Hex("tpcm-token-sign|" + masterKey);

        this.expirationWatcher = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "tpcm-token-expiry-watcher");
            t.setDaemon(true);
            return t;
        });
        this.expirationWatcher.scheduleAtFixedRate(this::scanAndNotifyExpiredSessions, 2, 2, TimeUnit.SECONDS);
    }

    /**
     * 签发单 Token 会话并写入 Redis（仅存储令牌的 SM3 摘要，不落盘明文令牌）。
     * <p>
     * 副作用：更新 {@code loginUser.tokenId} 与 {@code loginUser.absoluteExpireAtMillis}，
     * 写入会话键与用户在线令牌索引，并注册本节点到期追踪项。
     * </p>
     *
     * @param loginUser 已通过认证的登录主体
     * @return 下发给前端的 64 位十六进制原始访问令牌
     */
    public String createSession(LoginUser loginUser) {
        String rawAccessToken = generateSm3AccessToken(loginUser.getUserId());
        String sessionId = digestTokenForStorage(rawAccessToken);
        loginUser.setTokenId(sessionId);

        int idleExpireMin = Math.max(1, loginUser.getExpireMinutes());
        int absoluteExpireMin = Math.max(0, loginUser.getAbsoluteExpireMinutes());
        long nowNano = System.nanoTime();
        long idleNanos = TimeUnit.MINUTES.toNanos(idleExpireMin);

        long absoluteExpireAtNano = 0L;
        long effectiveNanos = idleNanos;
        if (absoluteExpireMin > 0) {
            long absoluteMillis = TimeUnit.MINUTES.toMillis(absoluteExpireMin);
            loginUser.setAbsoluteExpireAtMillis(System.currentTimeMillis() + absoluteMillis);
            long absoluteNanos = TimeUnit.MINUTES.toNanos(absoluteExpireMin);
            absoluteExpireAtNano = nowNano + absoluteNanos;
            effectiveNanos = Math.min(idleNanos, absoluteNanos);
        } else {
            loginUser.setAbsoluteExpireAtMillis(0L);
        }

        Duration ttl = Duration.ofSeconds(Math.max(1L, TimeUnit.NANOSECONDS.toSeconds(effectiveNanos)));
        redisUtils.set(SESSION_KEY_PREFIX + sessionId, loginUser, ttl.plusSeconds(WATCHER_BUFFER_SECONDS));

        if (loginUser.getUserId() != null) {
            String userTokensKey = USER_TOKENS_KEY_PREFIX + loginUser.getUserId();
            redisUtils.sAdd(userTokensKey, sessionId);
            extendKeyTtlIfLonger(userTokensKey, ttl.plusMinutes(5));
        }

        trackerMap.put(sessionId, new ActiveSessionTracker(
                loginUser.getUserId(),
                loginUser.getUserAccount(),
                loginUser.getLoginIp(),
                loginUser.isIdleRenewalEnabled(),
                idleExpireMin,
                nowNano,
                effectiveNanos,
                absoluteExpireAtNano));
        return rawAccessToken;
    }

    /**
     * 校验访问令牌并返回当前登录用户；非心跳/非后台轮询的活跃请求在满足节流窗口时顺延空闲 TTL（不超过绝对上限）。
     *
     * @param rawAccessToken 请求头携带的原始 Bearer 令牌
     * @param isHeartbeat    是否为 SSE 心跳或后台自动轮询请求（为 {@code true} 时不触发滑动续期）
     * @return 有效会话对应的 {@link LoginUser}；令牌无效或已到期时返回 {@code null}
     */
    public LoginUser getAndRefreshSession(String rawAccessToken, boolean isHeartbeat) {
        if (rawAccessToken == null || rawAccessToken.isBlank()) {
            return null;
        }
        String tokenId = digestTokenForStorage(rawAccessToken.trim());
        long nowNano = System.nanoTime();
        ActiveSessionTracker tracker = trackerMap.get(tokenId);

        if (tracker != null) {
            if (tracker.isAbsoluteExpired(nowNano)) {
                finalizeExpiredSession(tokenId, tracker, MSG_ABSOLUTE_EXPIRED, AUDIT_ABSOLUTE_EXPIRED);
                return null;
            }
            if (nowNano - tracker.expireAtNano >= 0L) {
                // 多节点场景下复核 Redis 真实剩余 TTL，防止其他节点已续期却被本机误判过期
                long remainSec = redisUtils.getExpireSeconds(SESSION_KEY_PREFIX + tokenId);
                if (remainSec > WATCHER_BUFFER_SECONDS) {
                    long syncedExpire = nowNano + TimeUnit.SECONDS.toNanos(remainSec - WATCHER_BUFFER_SECONDS);
                    tracker.expireAtNano = tracker.hasAbsoluteLimit()
                            ? Math.min(syncedExpire, tracker.absoluteExpireAtNano)
                            : syncedExpire;
                } else {
                    finalizeExpiredSession(tokenId, tracker, MSG_IDLE_EXPIRED, AUDIT_IDLE_EXPIRED);
                    return null;
                }
            }
        }

        LoginUser user = redisUtils.get(SESSION_KEY_PREFIX + tokenId, LoginUser.class);
        if (user == null) {
            trackerMap.remove(tokenId);
            return null;
        }

        // 兜底核验墙钟绝对上限（防止多实例或重启后 Redis 残留未及时清理的已超绝对时长会话）
        long absMillis = user.getAbsoluteExpireAtMillis();
        if (absMillis > 0L && System.currentTimeMillis() >= absMillis) {
            ActiveSessionTracker expired = tracker != null
                    ? tracker
                    : new ActiveSessionTracker(user.getUserId(), user.getUserAccount(), user.getLoginIp(),
                            user.isIdleRenewalEnabled(), user.getExpireMinutes(), nowNano, 0L, nowNano);
            finalizeExpiredSession(tokenId, expired, MSG_ABSOLUTE_EXPIRED, AUDIT_ABSOLUTE_EXPIRED);
            return null;
        }

        if (tracker == null) {
            tracker = rebuildTrackerFromRedis(tokenId, user, nowNano);
            if (tracker == null) {
                return null;
            }
        }

        // 活跃业务操作且开启空闲续期时，按自适应节流窗口（不超过总空闲 TTL 一半）顺延有效期，并严格受绝对上限钳制
        long throttleNanos = Math.min(RENEWAL_THROTTLE_NANOS, Math.max(TimeUnit.SECONDS.toNanos(1), tracker.idleTtlNanos / 2L));
        if (!isHeartbeat && tracker.idleRenewal && (nowNano - tracker.lastRenewedNano >= throttleNanos)) {
            long renewNanos = tracker.idleTtlNanos;
            if (tracker.hasAbsoluteLimit()) {
                long remainAbsNanos = tracker.absoluteExpireAtNano - nowNano;
                if (remainAbsNanos <= 0L) {
                    finalizeExpiredSession(tokenId, tracker, MSG_ABSOLUTE_EXPIRED, AUDIT_ABSOLUTE_EXPIRED);
                    return null;
                }
                renewNanos = Math.min(renewNanos, remainAbsNanos);
            }
            tracker.lastRenewedNano = nowNano;
            tracker.expireAtNano = nowNano + renewNanos;
            Duration newTtl = Duration.ofSeconds(Math.max(1L, TimeUnit.NANOSECONDS.toSeconds(renewNanos)));
            redisUtils.expire(SESSION_KEY_PREFIX + tokenId, newTtl.plusSeconds(WATCHER_BUFFER_SECONDS));
            if (user.getUserId() != null) {
                extendKeyTtlIfLonger(USER_TOKENS_KEY_PREFIX + user.getUserId(), newTtl.plusMinutes(5));
            }
        }

        return user;
    }

    /**
     * 原子更新已在线会话的载荷数据（如个人改密解除受限标记、个人中心修改姓名同步审计显示名）。
     * <p>
     * 底层经 Redis Lua 原子判断 Key 存在且剩余 TTL 大于缓冲阈值后再覆盖并保留原 TTL，
     * 避免并发退登/踢出与更新竞态导致会话复活。
     * </p>
     */
    public void updateSessionUser(LoginUser updatedUser) {
        if (updatedUser == null || updatedUser.getTokenId() == null) {
            return;
        }
        String sessionKey = SESSION_KEY_PREFIX + updatedUser.getTokenId();
        redisUtils.setIfPresentKeepTtl(sessionKey, updatedUser, WATCHER_BUFFER_SECONDS);
    }

    /**
     * 供跨节点 Pub/Sub 消费端调用：同步移除本机活跃会话追踪记录，避免对端已退出/踢出的会话在本机误判自然过期。
     */
    public void evictLocalTracker(String tokenId) {
        if (tokenId != null && !tokenId.isBlank()) {
            trackerMap.remove(tokenId);
        }
    }

    /**
     * 用户主动退出登录（同时兼容传入会话摘要 tokenId 或原始 accessToken）。
     */
    public void removeSession(String tokenIdOrRaw) {
        if (tokenIdOrRaw == null || tokenIdOrRaw.isBlank()) {
            return;
        }
        String tokenId = resolveSessionId(tokenIdOrRaw.trim());
        ActiveSessionTracker removed = trackerMap.remove(tokenId);
        Long userId = removed != null ? removed.userId : null;
        if (userId == null) {
            LoginUser u = redisUtils.get(SESSION_KEY_PREFIX + tokenId, LoginUser.class);
            userId = (u != null) ? u.getUserId() : null;
        }
        redisUtils.delete(SESSION_KEY_PREFIX + tokenId);
        markSessionClosedQuietly(tokenId);
        if (userId != null) {
            cleanupUserTokenIndex(userId, tokenId);
        }
        sseSessionManager.closeByToken(tokenId);
    }

    /**
     * 按用户 ID 强制踢出其名下全部在线会话，并推送 SSE 退登提醒。
     *
     * @param userId 目标用户 ID
     * @param reason 推送给前端展示的下线原因
     * @return 实际踢出的会话数量
     */
    public int kickUserSessions(Long userId, String reason) {
        if (userId == null) {
            return 0;
        }
        int kicked = 0;
        String userTokensKey = USER_TOKENS_KEY_PREFIX + userId;
        Set<String> tokenIds = redisUtils.sMembers(userTokensKey);
        for (String tokenId : tokenIds) {
            trackerMap.remove(tokenId);
            boolean existed = redisUtils.delete(SESSION_KEY_PREFIX + tokenId);
            markSessionClosedQuietly(tokenId);
            sseSessionManager.sendForceLogoutAndClose(tokenId, reason);
            if (existed) {
                kicked++;
            }
        }
        redisUtils.delete(userTokensKey);
        return kicked;
    }

    /**
     * 踢出指定用户除保留会话外的其余全部在线会话（用于修改密码或单端登录互踢）。
     *
     * @param userId      目标用户 ID
     * @param keepTokenId 需保留的会话摘要或原始令牌（为 {@code null} 时等同踢出全部）
     * @param reason      推送给被踢终端的提示文案
     * @return 实际踢出的其他会话数
     */
    public int kickOtherSessions(Long userId, String keepTokenId, String reason) {
        if (userId == null) {
            return 0;
        }
        String keepDigest = (keepTokenId == null || keepTokenId.isBlank())
                ? null : digestTokenForStorage(keepTokenId.trim());
        int kicked = 0;
        String userTokensKey = USER_TOKENS_KEY_PREFIX + userId;
        Set<String> tokenIds = redisUtils.sMembers(userTokensKey);
        for (String tokenId : tokenIds) {
            if (tokenId.equals(keepTokenId) || tokenId.equals(keepDigest)) {
                continue;
            }
            trackerMap.remove(tokenId);
            boolean existed = redisUtils.delete(SESSION_KEY_PREFIX + tokenId);
            markSessionClosedQuietly(tokenId);
            redisUtils.sRemove(userTokensKey, tokenId);
            sseSessionManager.sendForceLogoutAndClose(tokenId, reason);
            if (existed) {
                kicked++;
            }
        }
        return kicked;
    }

    /**
     * 获取当前所有真实在线用户 ID 集合。
     * <p>
     * 扫描用户索引键时会核验其下令牌对应的会话键是否仍然存在，并顺手清理残余过期索引，
     * 避免因索引键 TTL 多留 5 分钟而将已自然过期的用户误报为在线。
     * </p>
     */
    public Set<Long> getOnlineUserIds() {
        Set<Long> onlineIds = new HashSet<>();
        long nowNano = System.nanoTime();
        for (ActiveSessionTracker tracker : trackerMap.values()) {
            if (tracker.userId != null
                    && !tracker.isAbsoluteExpired(nowNano)
                    && (nowNano - tracker.expireAtNano < 0L)) {
                onlineIds.add(tracker.userId);
            }
        }
        for (String key : redisUtils.scanKeysByPrefix(USER_TOKENS_KEY_PREFIX)) {
            String suffix = key.substring(USER_TOKENS_KEY_PREFIX.length());
            Long uid;
            try {
                uid = Long.parseLong(suffix);
            } catch (NumberFormatException ignored) {
                continue;
            }
            if (onlineIds.contains(uid)) {
                continue;
            }
            Set<String> tokenIds = redisUtils.sMembers(key);
            boolean hasActiveSession = false;
            for (String tokenId : tokenIds) {
                long remainSec = redisUtils.getExpireSeconds(SESSION_KEY_PREFIX + tokenId);
                if (remainSec > WATCHER_BUFFER_SECONDS || remainSec == -1L) {
                    hasActiveSession = true;
                } else if (remainSec == -2L) {
                    redisUtils.sRemove(key, tokenId);
                }
            }
            if (hasActiveSession) {
                onlineIds.add(uid);
            }
        }
        return onlineIds;
    }

    private ActiveSessionTracker rebuildTrackerFromRedis(String tokenId, LoginUser user, long nowNano) {
        long remainSec = redisUtils.getExpireSeconds(SESSION_KEY_PREFIX + tokenId);
        if (remainSec <= WATCHER_BUFFER_SECONDS && remainSec != -1L) {
            ActiveSessionTracker expiredTracker = new ActiveSessionTracker(
                    user.getUserId(), user.getUserAccount(), user.getLoginIp(),
                    user.isIdleRenewalEnabled(), user.getExpireMinutes(), nowNano, 0L, 0L);
            finalizeExpiredSession(tokenId, expiredTracker, MSG_IDLE_EXPIRED, AUDIT_IDLE_EXPIRED);
            return null;
        }
        long absExpireAtNano = 0L;
        if (user.getAbsoluteExpireAtMillis() > 0L) {
            long remainAbsMs = user.getAbsoluteExpireAtMillis() - System.currentTimeMillis();
            if (remainAbsMs <= 0L) {
                ActiveSessionTracker expiredTracker = new ActiveSessionTracker(
                        user.getUserId(), user.getUserAccount(), user.getLoginIp(),
                        user.isIdleRenewalEnabled(), user.getExpireMinutes(), nowNano, 0L, nowNano);
                finalizeExpiredSession(tokenId, expiredTracker, MSG_ABSOLUTE_EXPIRED, AUDIT_ABSOLUTE_EXPIRED);
                return null;
            }
            absExpireAtNano = nowNano + TimeUnit.MILLISECONDS.toNanos(remainAbsMs);
        }
        long remainIdleNanos = (remainSec > WATCHER_BUFFER_SECONDS)
                ? TimeUnit.SECONDS.toNanos(remainSec - WATCHER_BUFFER_SECONDS)
                : TimeUnit.MINUTES.toNanos(Math.max(1, user.getExpireMinutes()));
        ActiveSessionTracker rebuilt = new ActiveSessionTracker(
                user.getUserId(), user.getUserAccount(), user.getLoginIp(),
                user.isIdleRenewalEnabled(), user.getExpireMinutes(), nowNano, remainIdleNanos, absExpireAtNano);
        // 跨节点路由或重启后首次补建跟踪项，允许当前活跃请求立即触发一次空闲续期
        long initThrottle = Math.min(RENEWAL_THROTTLE_NANOS, Math.max(TimeUnit.SECONDS.toNanos(1), rebuilt.idleTtlNanos / 2L));
        rebuilt.lastRenewedNano = nowNano - initThrottle;
        trackerMap.put(tokenId, rebuilt);
        return rebuilt;
    }

    private void scanAndNotifyExpiredSessions() {
        if (trackerMap.isEmpty()) {
            return;
        }
        try {
            long nowNano = System.nanoTime();
            Iterator<Map.Entry<String, ActiveSessionTracker>> it = trackerMap.entrySet().iterator();
            while (it.hasNext()) {
                Map.Entry<String, ActiveSessionTracker> entry = it.next();
                ActiveSessionTracker tracker = entry.getValue();
                String tokenId = entry.getKey();

                if (tracker.isAbsoluteExpired(nowNano)) {
                    it.remove();
                    notifyAndCleanExpired(tokenId, tracker, MSG_ABSOLUTE_EXPIRED, AUDIT_ABSOLUTE_EXPIRED);
                    continue;
                }

                if (nowNano - tracker.expireAtNano >= 0L) {
                    // 集群复核：若其他节点已对该会话滑动续期，则同步更新本机截止时间，避免误踢活跃用户
                    long remainSec = redisUtils.getExpireSeconds(SESSION_KEY_PREFIX + tokenId);
                    if (remainSec > WATCHER_BUFFER_SECONDS) {
                        long synced = nowNano + TimeUnit.SECONDS.toNanos(remainSec - WATCHER_BUFFER_SECONDS);
                        tracker.expireAtNano = tracker.hasAbsoluteLimit()
                                ? Math.min(synced, tracker.absoluteExpireAtNano)
                                : synced;
                        continue;
                    }
                    it.remove();
                    notifyAndCleanExpired(tokenId, tracker, MSG_IDLE_EXPIRED, AUDIT_IDLE_EXPIRED);
                }
            }
        } catch (Exception ex) {
            log.warn("定时巡检过期会话时发生异常（不影响后续周期继续执行）: {}", ex.getMessage());
        }
    }

    /**
     * 统一收敛请求侧与定时巡检侧的过期清理逻辑：删缓存、清索引、集群原子去重后推送 SSE 退登并发布审计事件。
     */
    private void finalizeExpiredSession(String tokenId, ActiveSessionTracker tracker, String sseReason, String auditReason) {
        trackerMap.remove(tokenId);
        notifyAndCleanExpired(tokenId, tracker, sseReason, auditReason);
    }

    private void notifyAndCleanExpired(String tokenId, ActiveSessionTracker tracker, String sseReason, String auditReason) {
        redisUtils.delete(SESSION_KEY_PREFIX + tokenId);
        if (tracker != null && tracker.userId != null) {
            cleanupUserTokenIndex(tracker.userId, tokenId);
        }
        if (redisUtils.setIfAbsent(EXPIRED_AUDIT_DEDUP_PREFIX + tokenId, "expired", Duration.ofMinutes(2))) {
            sseSessionManager.sendForceLogoutAndClose(tokenId, sseReason);
            if (tracker != null) {
                log.info("单 Token 会话到期自动退出: userAccount={}, reason={}", tracker.userAccount, auditReason);
                eventPublisher.publishEvent(new SessionExpiredAuditEvent(
                        tracker.userId, tracker.userAccount, tracker.loginIp, auditReason));
            }
        }
    }

    private void markSessionClosedQuietly(String tokenId) {
        try {
            redisUtils.setString(EXPIRED_AUDIT_DEDUP_PREFIX + tokenId, "closed", Duration.ofMinutes(5));
        } catch (Exception ignored) {
        }
    }

    private void cleanupUserTokenIndex(Long userId, String tokenId) {
        redisUtils.sRemove(USER_TOKENS_KEY_PREFIX + userId, tokenId);
    }

    /**
     * 仅当目标 TTL 大于当前剩余 TTL（或当前无 TTL）时顺延索引键过期时间，避免新短会话缩短多端索引。
     */
    private void extendKeyTtlIfLonger(String key, Duration targetTtl) {
        long curSec = redisUtils.getExpireSeconds(key);
        long targetSec = targetTtl.toSeconds();
        if (curSec < 0L || curSec < targetSec) {
            redisUtils.expire(key, targetTtl);
        }
    }

    /**
     * 基于 256 位随机熵 + HMAC-SM3 签发 64 位十六进制高熵访问令牌。
     */
    private String generateSm3AccessToken(Long userId) {
        byte[] entropy = new byte[32];
        SECURE_RANDOM.nextBytes(entropy);
        String payload = HEX_FORMAT.formatHex(entropy) + "|" + (userId == null ? 0L : userId) + "|" + System.nanoTime();
        return DigestUtils.hmacSm3Hex(tokenSignKey, payload);
    }

    /**
     * 计算访问令牌用于服务端存储索引的 SM3 单向摘要。
     */
    static String digestTokenForStorage(String rawAccessToken) {
        return DigestUtils.sm3Hex(rawAccessToken);
    }

    private String resolveSessionId(String tokenIdOrRaw) {
        if (trackerMap.containsKey(tokenIdOrRaw) || redisUtils.hasKey(SESSION_KEY_PREFIX + tokenIdOrRaw)) {
            return tokenIdOrRaw;
        }
        return digestTokenForStorage(tokenIdOrRaw);
    }

    @PreDestroy
    public void shutdown() {
        expirationWatcher.shutdownNow();
    }
}
