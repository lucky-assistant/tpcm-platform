package com.acjs.tpcm.system.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.acjs.tpcm.common.crypto.DigestUtils;
import com.acjs.tpcm.common.exception.BizException;
import com.acjs.tpcm.common.utils.StringUtils;
import com.acjs.tpcm.framework.audit.AuditContext;
import com.acjs.tpcm.framework.cache.RedisUtils;
import com.acjs.tpcm.framework.orm.TransactionUtils;
import com.acjs.tpcm.framework.security.annotation.OpenApiAuth;
import com.acjs.tpcm.framework.security.manager.OpenApiAppVerifier;
import com.acjs.tpcm.framework.security.manager.ServerCryptoService;
import com.acjs.tpcm.system.domain.entity.SysOpenApp;
import com.acjs.tpcm.system.domain.vo.OpenApiScopeVO;
import com.acjs.tpcm.system.domain.vo.OpenAppCredentialResultVO;
import com.acjs.tpcm.system.domain.dto.OpenAppSaveDTO;
import com.acjs.tpcm.system.domain.vo.OpenAppVO;
import com.acjs.tpcm.system.mapper.SysOpenAppMapper;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * 第三方系统接入凭证（OpenAPI）管理服务（同时实现 {@link OpenApiAppVerifier} 供安全过滤器高效核验）
 * <p>
 * 极简易用设计：
 * 管理员新建时仅需填写【应用名称】即可一键生成 {@code AppKey} 与 {@code AppSecret}（库内国密 SM4 加密存储）；
 * IP/CIDR 白名单、接口权限范围 Scope、专属 QPS、过期时间全部为可空选填项，按需灵活收紧！
 * </p>
 */
@Service
public class SysOpenAppService implements OpenApiAppVerifier {

    private static final String OPEN_APP_CACHE_PREFIX = "tpcm:openapp:";

    private final SysOpenAppMapper openAppMapper;
    private final ServerCryptoService serverCryptoService;
    private final RedisUtils redisUtils;
    private final RequestMappingHandlerMapping handlerMapping;

    public SysOpenAppService(
            SysOpenAppMapper openAppMapper,
            ServerCryptoService serverCryptoService,
            RedisUtils redisUtils,
            @Qualifier("requestMappingHandlerMapping") RequestMappingHandlerMapping handlerMapping) {
        this.openAppMapper = openAppMapper;
        this.serverCryptoService = serverCryptoService;
        this.redisUtils = redisUtils;
        this.handlerMapping = handlerMapping;
    }

    /**
     * 自动扫描后端全部声明了 {@link OpenApiAuth} 的开放接口目录，供前端可视化勾选
     */
    public List<OpenApiScopeVO> listAvailableScopes() {
        List<OpenApiScopeVO> result = new ArrayList<>();
        for (Map.Entry<RequestMappingInfo, HandlerMethod> entry : handlerMapping.getHandlerMethods().entrySet()) {
            HandlerMethod hm = entry.getValue();
            OpenApiAuth auth = AnnotatedElementUtils.findMergedAnnotation(hm.getMethod(), OpenApiAuth.class);
            if (auth == null) {
                auth = AnnotatedElementUtils.findMergedAnnotation(hm.getBeanType(), OpenApiAuth.class);
            }
            if (auth == null) {
                continue;
            }
            RequestMappingInfo info = entry.getKey();
            String methods = info.getMethodsCondition().getMethods().stream()
                    .map(Enum::name)
                    .sorted()
                    .collect(Collectors.joining(","));
            if (methods.isEmpty()) {
                methods = "ANY";
            }
            String paths = info.getPatternValues().stream()
                    .sorted()
                    .map(p -> "/tpcm" + (p.startsWith("/") ? p : "/" + p))
                    .collect(Collectors.joining(", "));
            result.add(new OpenApiScopeVO(
                    auth.value() == null ? "" : auth.value().trim(),
                    methods,
                    paths,
                    auth.desc() == null ? "" : auth.desc().trim()
            ));
        }
        result.sort(Comparator.comparing(OpenApiScopeVO::permCode).thenComparing(OpenApiScopeVO::path));
        return result;
    }

    /**
     * Redis 缓存对象：仅保存 SM4 密文密钥，绝不在 Redis 存放明文 AppSecret
     */
    private record CachedOpenApp(
            Long id,
            String appKey,
            String appName,
            String appSecretCipher,
            String ipWhitelist,
            Set<String> allowedScopes,
            Integer rateLimitQps,
            LocalDateTime expireTime,
            boolean enabled) {
    }

    @Override
    public OpenAppSnapshot loadByAppKey(String appKey) {
        if (appKey == null || appKey.isBlank()) {
            return null;
        }
        // 统一归一化为小写，防止 MariaDB 大小写不敏感查询下通过大写 AppKey 构造缓存旁路绕过吊销/轮换
        String normalizedKey = appKey.trim().toLowerCase(Locale.ROOT);
        CachedOpenApp cached = redisUtils.get(OPEN_APP_CACHE_PREFIX + normalizedKey, CachedOpenApp.class);
        if (cached != null) {
            return toSnapshot(cached);
        }
        SysOpenApp entity = openAppMapper.selectOne(new LambdaQueryWrapper<SysOpenApp>()
                .eq(SysOpenApp::getAppKey, normalizedKey));
        if (entity == null) {
            return null;
        }

        CachedOpenApp cacheObj = new CachedOpenApp(
                entity.getId(),
                entity.getAppKey(),
                entity.getAppName(),
                entity.getAppSecretCipher(),
                entity.getIpWhitelist(),
                parseScopeSet(entity.getPermCodes()),
                entity.getRateLimitQps(),
                entity.getExpireTime(),
                entity.getStatusFlag() != null && entity.getStatusFlag() == 1);
        redisUtils.set(OPEN_APP_CACHE_PREFIX + entity.getAppKey().toLowerCase(Locale.ROOT), cacheObj, Duration.ofMinutes(30));
        return toSnapshot(cacheObj);
    }

    private OpenAppSnapshot toSnapshot(CachedOpenApp c) {
        String plainSecret = serverCryptoService.decryptStorageSecret(c.appSecretCipher());
        return new OpenAppSnapshot(
                c.id(), c.appKey(), c.appName(), plainSecret,
                c.ipWhitelist(), c.allowedScopes(), c.rateLimitQps(), c.expireTime(), c.enabled());
    }

    public List<OpenAppVO> listAllOpenApps() {
        return listAllOpenApps(null, null);
    }

    public List<OpenAppVO> listAllOpenApps(String keyword, Integer statusFlag) {
        LambdaQueryWrapper<SysOpenApp> wrapper = new LambdaQueryWrapper<SysOpenApp>()
                .orderByDesc(SysOpenApp::getId);
        if (statusFlag != null) {
            wrapper.eq(SysOpenApp::getStatusFlag, statusFlag);
        }
        if (keyword != null && !keyword.isBlank()) {
            String kw = keyword.trim();
            wrapper.and(w -> w.like(SysOpenApp::getAppName, kw).or().like(SysOpenApp::getAppKey, kw));
        }
        List<SysOpenApp> list = openAppMapper.selectList(wrapper);

        return list.stream().map(entity -> {
            OpenAppVO vo = new OpenAppVO();
            vo.setId(entity.getId());
            vo.setAppKey(entity.getAppKey());
            vo.setAppName(entity.getAppName());
            try {
                vo.setAppSecretPreview(serverCryptoService.decryptStorageSecret(entity.getAppSecretCipher()));
            } catch (Exception e) {
                vo.setAppSecretPreview("******");
            }
            vo.setIpWhitelist(entity.getIpWhitelist());
            vo.setPermCodes(entity.getPermCodes());
            vo.setRateLimitQps(entity.getRateLimitQps());
            vo.setExpireTime(entity.getExpireTime());
            vo.setStatusFlag(entity.getStatusFlag());
            vo.setRemarkText(entity.getRemarkText());
            vo.setCreateTime(entity.getCreateTime());
            return vo;
        }).toList();
    }

    /**
     * 新增第三方应用凭证：自动生成高熵 AppKey 与 AppSecret，明文密钥仅在创建成功时一次性展示给管理员复制
     */
    @Transactional(rollbackFor = Exception.class)
    public OpenAppCredentialResultVO createOpenApp(OpenAppSaveDTO dto) {
        String appKey = "ak_" + UUID.randomUUID().toString().replace("-", "").substring(0, 16);
        String plainSecret = "sk_" + DigestUtils.generateSaltHex();
        String cipherSecret = serverCryptoService.encryptStorageSecret(plainSecret);

        SysOpenApp entity = new SysOpenApp();
        entity.setAppKey(appKey);
        entity.setAppName(dto.getAppName().trim());
        entity.setAppSecretCipher(cipherSecret);
        entity.setIpWhitelist(StringUtils.trimToNull(dto.getIpWhitelist()));
        entity.setPermCodes(StringUtils.trimToNull(dto.getPermCodes()));
        entity.setRateLimitQps(dto.getRateLimitQps());
        entity.setExpireTime(dto.getExpireTime());
        entity.setStatusFlag(dto.getStatusFlag() == null ? 1 : dto.getStatusFlag());
        entity.setRemarkText(dto.getRemarkText());
        entity.setDeletedId(0L);
        openAppMapper.insert(entity);

        return new OpenAppCredentialResultVO(entity.getId(), entity.getAppName(), appKey, plainSecret);
    }

    /**
     * 修改第三方应用配置策略（IP白名单、范围、限流、状态等）并立即失效缓存生效
     */
    @Transactional(rollbackFor = Exception.class)
    public void updateOpenApp(OpenAppSaveDTO dto) {
        if (dto.getId() == null) {
            throw new BizException("凭证ID不能为空");
        }
        SysOpenApp current = openAppMapper.selectById(dto.getId());
        if (current == null) {
            throw new BizException("第三方应用凭证不存在");
        }
        current.setAppName(dto.getAppName().trim());
        current.setIpWhitelist(StringUtils.trimToNull(dto.getIpWhitelist()));
        current.setPermCodes(StringUtils.trimToNull(dto.getPermCodes()));
        current.setRateLimitQps(dto.getRateLimitQps());
        current.setExpireTime(dto.getExpireTime());
        current.setStatusFlag(dto.getStatusFlag());
        current.setRemarkText(StringUtils.trimToNull(dto.getRemarkText()));
        openAppMapper.updateById(current);

        String appKeyToEvict = current.getAppKey();
        evictAppCacheAfterCommit(appKeyToEvict);
    }

    /**
     * 重新轮换生成新的 AppSecret（旧密钥立即失效）
     */
    @Transactional(rollbackFor = Exception.class)
    public OpenAppCredentialResultVO rotateAppSecret(Long id) {
        SysOpenApp current = openAppMapper.selectById(id);
        if (current == null) {
            throw new BizException("第三方应用凭证不存在");
        }
        String newPlainSecret = "sk_" + DigestUtils.generateSaltHex();
        current.setAppSecretCipher(serverCryptoService.encryptStorageSecret(newPlainSecret));
        openAppMapper.updateById(current);
        AuditContext.setSummary("轮换第三方应用密钥「" + current.getAppName() + "」（AppKey=" + current.getAppKey() + "）");
        evictAppCacheAfterCommit(current.getAppKey());
        return new OpenAppCredentialResultVO(current.getId(), current.getAppName(), current.getAppKey(), newPlainSecret);
    }

    @Transactional(rollbackFor = Exception.class)
    public void deleteOpenApp(Long id) {
        SysOpenApp current = openAppMapper.selectById(id);
        if (current == null) {
            return;
        }
        AuditContext.setSummary("删除第三方应用凭证「" + current.getAppName() + "」（AppKey=" + current.getAppKey() + "）");
        openAppMapper.deleteById(id);
        evictAppCacheAfterCommit(current.getAppKey());
    }

    private void evictAppCacheAfterCommit(String appKey) {
        if (appKey == null || appKey.isBlank()) {
            return;
        }
        // 与 loadByAppKey 保持一致的小写归一化，防止历史大写 AppKey 驱逐不中
        String normalizedKey = appKey.trim().toLowerCase(Locale.ROOT);
        TransactionUtils.afterCommit(() -> redisUtils.delete(OPEN_APP_CACHE_PREFIX + normalizedKey));
    }

    private Set<String> parseScopeSet(String permCodes) {
        if (permCodes == null || permCodes.isBlank()) {
            return Collections.emptySet();
        }
        return Arrays.stream(permCodes.split(","))
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .collect(Collectors.toSet());
    }
}
