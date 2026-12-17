package com.acjs.tpcm.system.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.acjs.tpcm.common.exception.BizException;
import com.acjs.tpcm.common.utils.RegexUtils;
import com.acjs.tpcm.framework.cache.RedisUtils;
import com.acjs.tpcm.framework.orm.TransactionUtils;
import com.acjs.tpcm.system.domain.dto.ConfigParamSaveDTO;
import com.acjs.tpcm.system.domain.dto.SecurityPolicyDTO;
import com.acjs.tpcm.system.domain.entity.SysConfig;
import com.acjs.tpcm.system.mapper.SysConfigMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.util.List;
import java.util.Locale;

/**
 * 系统安全策略与全局参数动态配置服务
 * <p>
 * 读取优先走 Redis 缓存（12 小时 TTL），写操作在事务提交后通过 {@link TransactionUtils#afterCommit}
 * 清理对应缓存键，避免事务回滚导致脏缓存。
 * </p>
 */
@Service
public class SysConfigService {

    public static final String KEY_PWD_CYCLE_DAYS = "security.password.cycle_days";
    public static final String KEY_PWD_WARN_DAYS = "security.password.warn_days";
    public static final String KEY_PWD_MAX_RETRY = "security.password.max_retry_count";
    public static final String KEY_PWD_LOCK_MINUTES = "security.password.lock_minutes";
    public static final String KEY_TOKEN_EXPIRE_MIN = "security.token.expire_minutes";
    public static final String KEY_TOKEN_ABSOLUTE_EXPIRE_MIN = "security.token.absolute_expire_minutes";
    public static final String KEY_TOKEN_IDLE_RENEWAL = "security.token.idle_renewal";
    public static final String KEY_TOKEN_SINGLE_LOGIN = "security.token.single_login";
    public static final String KEY_SITE_NAME = "system.site.name";
    public static final String KEY_PWD_DEFAULT_INIT = "security.password.default_init";
    public static final String KEY_APP_VERSION = "system.app.version";

    public static final int DEFAULT_TOKEN_EXPIRE_MINUTES = 30;
    public static final int DEFAULT_TOKEN_ABSOLUTE_EXPIRE_MINUTES = 720;

    private static final String CACHE_PREFIX = "tpcm:config:";

    private final SysConfigMapper configMapper;
    private final RedisUtils redisUtils;

    public SysConfigService(SysConfigMapper configMapper, RedisUtils redisUtils) {
        this.configMapper = configMapper;
        this.redisUtils = redisUtils;
    }

    /**
     * 按键名读取系统参数字符串值（先查 Redis 缓存，未命中回源数据库并回填缓存）。
     */
    public String getValue(String configKey, String defaultValue) {
        if (configKey == null || configKey.isBlank()) {
            return defaultValue;
        }
        String normalizedKey = configKey.trim().toLowerCase(Locale.ROOT);
        String cached = redisUtils.getString(CACHE_PREFIX + normalizedKey);
        if (cached != null) {
            return cached;
        }
        SysConfig entity = findByConfigKey(normalizedKey);
        if (entity == null || entity.getConfigValue() == null) {
            return defaultValue;
        }
        redisUtils.set(CACHE_PREFIX + normalizedKey, entity.getConfigValue(), Duration.ofHours(12));
        return entity.getConfigValue();
    }

    /**
     * 按键名读取整型参数值（缺失或格式非法时回退默认值）。
     */
    public int getIntValue(String configKey, int defaultValue) {
        try {
            return Integer.parseInt(getValue(configKey, String.valueOf(defaultValue)).trim());
        } catch (Exception e) {
            return defaultValue;
        }
    }

    /**
     * 按键名读取布尔参数值（识别 true / 1）。
     */
    public boolean getBooleanValue(String configKey, boolean defaultValue) {
        String val = getValue(configKey, String.valueOf(defaultValue));
        return "true".equalsIgnoreCase(val.trim()) || "1".equals(val.trim());
    }

    /**
     * 获取语义化安全策略表单对象（供【安全与系统参数】页面展示）。
     */
    public SecurityPolicyDTO getSecurityPolicy() {
        SecurityPolicyDTO dto = new SecurityPolicyDTO();
        dto.setPasswordCycleDays(getIntValue(KEY_PWD_CYCLE_DAYS, 90));
        dto.setPasswordWarnDays(getIntValue(KEY_PWD_WARN_DAYS, 7));
        dto.setPasswordMaxRetryCount(getIntValue(KEY_PWD_MAX_RETRY, 5));
        dto.setPasswordLockMinutes(getIntValue(KEY_PWD_LOCK_MINUTES, 15));
        dto.setTokenExpireMinutes(getIntValue(KEY_TOKEN_EXPIRE_MIN, DEFAULT_TOKEN_EXPIRE_MINUTES));
        dto.setTokenAbsoluteExpireMinutes(getIntValue(KEY_TOKEN_ABSOLUTE_EXPIRE_MIN, DEFAULT_TOKEN_ABSOLUTE_EXPIRE_MINUTES));
        dto.setTokenIdleRenewal(getBooleanValue(KEY_TOKEN_IDLE_RENEWAL, true));
        dto.setTokenSingleLogin(getBooleanValue(KEY_TOKEN_SINGLE_LOGIN, false));
        dto.setSiteName(getValue(KEY_SITE_NAME, "可信管理平台"));
        dto.setDefaultInitPassword(getValue(KEY_PWD_DEFAULT_INIT, "Trust@14723"));
        return dto;
    }

    /**
     * 保存语义化安全策略配置并在事务提交后刷新全量配置缓存。
     * <p>
     * 业务约束：
     * 1. 开启密码周期（&gt;0）时，临期预警天数必须小于密码有效周期；
     * 2. 开启绝对在线时长（&gt;0）时，绝对时长不得小于空闲有效时长；
     * 3. 默认初始密码须满足强口令复杂度策略。
     * </p>
     */
    @Transactional(rollbackFor = Exception.class)
    public void updateSecurityPolicy(SecurityPolicyDTO dto) {
        if (dto.getPasswordCycleDays() != null && dto.getPasswordCycleDays() > 0
                && dto.getPasswordWarnDays() != null
                && dto.getPasswordWarnDays() >= dto.getPasswordCycleDays()) {
            throw new BizException("密码临期预警天数必须小于密码有效周期天数");
        }
        int idleMin = dto.getTokenExpireMinutes();
        int absMin = dto.getTokenAbsoluteExpireMinutes() == null ? 0 : dto.getTokenAbsoluteExpireMinutes();
        if (absMin > 0 && absMin < idleMin) {
            throw new BizException("单Token绝对最大在线时长（非0时）不能小于空闲有效时长");
        }
        if (dto.getDefaultInitPassword() != null) {
            String pwdError = RegexUtils.checkStrongPassword(dto.getDefaultInitPassword().trim(), null);
            if (pwdError != null) {
                throw new BizException("系统默认初始" + pwdError);
            }
        }

        upsertBuiltinConfig(KEY_PWD_CYCLE_DAYS, "密码口令有效周期（天）", String.valueOf(dto.getPasswordCycleDays()), "SECURITY");
        upsertBuiltinConfig(KEY_PWD_WARN_DAYS, "密码临期提前预警天数", String.valueOf(dto.getPasswordWarnDays()), "SECURITY");
        upsertBuiltinConfig(KEY_PWD_MAX_RETRY, "密码连续输错锁定次数", String.valueOf(dto.getPasswordMaxRetryCount()), "SECURITY");
        upsertBuiltinConfig(KEY_PWD_LOCK_MINUTES, "密码错误锁定持续时间（分钟）", String.valueOf(dto.getPasswordLockMinutes()), "SECURITY");
        upsertBuiltinConfig(KEY_TOKEN_EXPIRE_MIN, "单Token空闲有效时长（分钟）", String.valueOf(idleMin), "SECURITY");
        upsertBuiltinConfig(KEY_TOKEN_ABSOLUTE_EXPIRE_MIN, "单Token绝对最大在线时长（分钟）", String.valueOf(absMin), "SECURITY");
        upsertBuiltinConfig(KEY_TOKEN_IDLE_RENEWAL, "活跃操作自动顺延Token开关", String.valueOf(dto.getTokenIdleRenewal()), "SECURITY");
        upsertBuiltinConfig(KEY_TOKEN_SINGLE_LOGIN, "同账号仅允许单处登录开关", String.valueOf(Boolean.TRUE.equals(dto.getTokenSingleLogin())), "SECURITY");
        upsertBuiltinConfig(KEY_SITE_NAME, "系统平台展示名称", dto.getSiteName().trim(), "SYSTEM");
        if (dto.getDefaultInitPassword() != null && !dto.getDefaultInitPassword().isBlank()) {
            upsertBuiltinConfig(KEY_PWD_DEFAULT_INIT, "新建用户默认初始密码", dto.getDefaultInitPassword().trim(), "SECURITY");
        }
        TransactionUtils.afterCommit(this::refreshCache);
    }

    /**
     * 查询全量系统参数列表（内置参数排在前面，按参数键升序）。
     */
    public List<SysConfig> listAllParams() {
        return configMapper.selectList(new LambdaQueryWrapper<SysConfig>()
                .orderByDesc(SysConfig::getBuiltinFlag)
                .orderByAsc(SysConfig::getConfigKey));
    }

    /**
     * 新增或更新系统参数（对内置安全键执行与策略表单一致的范围校验，并在提交后清理缓存）。
     */
    @Transactional(rollbackFor = Exception.class)
    public void saveCustomParam(ConfigParamSaveDTO dto) {
        // 统一归一化为小写，保证 PostgreSQL 与 MariaDB 参数键唯一性口径一致
        String key = dto.getConfigKey().trim().toLowerCase(Locale.ROOT);
        String value = dto.getConfigValue().trim();
        validateBuiltinSecurityParamValue(key, value);

        SysConfig existing = findByConfigKey(key);
        String oldKeyToEvict = (dto.getId() == null)
                ? createCustomParam(dto, key, value, existing)
                : updateCustomParam(dto, key, value, existing);

        TransactionUtils.afterCommit(() -> {
            if (oldKeyToEvict != null) {
                redisUtils.delete(CACHE_PREFIX + oldKeyToEvict);
            }
            redisUtils.delete(CACHE_PREFIX + key);
        });
    }

    /**
     * 删除自定义参数（内置参数 builtinFlag=1 禁止删除，并在提交后清理对应缓存键）。
     */
    @Transactional(rollbackFor = Exception.class)
    public void deleteCustomParam(Long id) {
        SysConfig param = configMapper.selectById(id);
        if (param == null) {
            return;
        }
        if (param.getBuiltinFlag() != null && param.getBuiltinFlag() == 1) {
            throw new BizException("系统内置核心参数 [" + param.getConfigName() + "] 仅允许修改数值，不可删除");
        }
        configMapper.deleteById(id);
        String keyToEvict = param.getConfigKey();
        TransactionUtils.afterCommit(() -> redisUtils.delete(CACHE_PREFIX + keyToEvict));
    }

    /**
     * 清理全部系统参数 Redis 缓存。
     */
    public void refreshCache() {
        redisUtils.deleteByPrefix(CACHE_PREFIX);
    }

    /**
     * 更新系统当前运行版本号（供系统升级管理在升级/回退后同步调用）。
     */
    @Transactional(rollbackFor = Exception.class)
    public void updateAppVersion(String version) {
        if (version == null || version.isBlank()) {
            return;
        }
        upsertBuiltinConfig(KEY_APP_VERSION, "当前系统版本号", version.trim(), "SYSTEM");
        TransactionUtils.afterCommit(() -> redisUtils.delete(CACHE_PREFIX + KEY_APP_VERSION));
    }

    private String createCustomParam(ConfigParamSaveDTO dto, String key, String value, SysConfig existing) {
        if (existing != null) {
            throw new BizException("参数键名 [" + key + "] 已存在，请勿重复添加");
        }
        SysConfig entity = new SysConfig();
        entity.setConfigKey(key);
        entity.setConfigName(dto.getConfigName().trim());
        entity.setConfigValue(value);
        entity.setConfigGroup("CUSTOM");
        entity.setBuiltinFlag(0);
        entity.setRemarkText(dto.getRemarkText());
        configMapper.insert(entity);
        return null;
    }

    private String updateCustomParam(ConfigParamSaveDTO dto, String key, String value, SysConfig existing) {
        SysConfig current = configMapper.selectById(dto.getId());
        if (current == null) {
            throw new BizException("参数记录不存在");
        }
        if (!current.getConfigKey().equalsIgnoreCase(key)) {
            throw new BizException("参数键名创建后不允许修改");
        }
        if (existing != null && !existing.getId().equals(current.getId())) {
            throw new BizException("参数键名 [" + key + "] 已被其他参数占用");
        }
        String oldKey = current.getConfigKey();
        current.setConfigKey(key);
        current.setConfigName(dto.getConfigName().trim());
        current.setConfigValue(value);
        current.setRemarkText(dto.getRemarkText());
        configMapper.updateById(current);
        return oldKey.equals(key) ? null : oldKey;
    }

    /**
     * 对通过通用参数表编辑的内置安全策略键执行与 {@link SecurityPolicyDTO} 一致的边界校验。
     */
    private void validateBuiltinSecurityParamValue(String key, String value) {
        switch (key) {
            case KEY_PWD_CYCLE_DAYS -> {
                int cycle = parseIntInRange(value, 0, 3650, "密码有效周期必须为 0~3650 之间的整数");
                int warn = getIntValue(KEY_PWD_WARN_DAYS, 7);
                if (cycle > 0 && warn >= cycle) {
                    throw new BizException("密码有效周期必须大于当前临期预警天数(" + warn + "天)");
                }
            }
            case KEY_PWD_WARN_DAYS -> {
                int warn = parseIntInRange(value, 1, 90, "密码临期预警天数必须为 1~90 之间的整数");
                int cycle = getIntValue(KEY_PWD_CYCLE_DAYS, 90);
                if (cycle > 0 && warn >= cycle) {
                    throw new BizException("密码临期预警天数必须小于当前密码有效周期(" + cycle + "天)");
                }
            }
            case KEY_PWD_MAX_RETRY -> parseIntInRange(value, 2, 20, "密码连续输错锁定次数必须为 2~20 之间的整数");
            case KEY_PWD_LOCK_MINUTES -> parseIntInRange(value, 1, 1440, "密码锁定时长必须为 1~1440 分钟之间的整数");
            case KEY_TOKEN_EXPIRE_MIN -> {
                int idle = parseIntInRange(value, 5, 10080, "单Token空闲有效时长必须为 5~10080 分钟之间的整数");
                int abs = getIntValue(KEY_TOKEN_ABSOLUTE_EXPIRE_MIN, DEFAULT_TOKEN_ABSOLUTE_EXPIRE_MINUTES);
                if (abs > 0 && idle > abs) {
                    throw new BizException("单Token空闲有效时长不能大于当前绝对最大在线时长(" + abs + "分钟)");
                }
            }
            case KEY_TOKEN_ABSOLUTE_EXPIRE_MIN -> {
                int abs = parseIntInRange(value, 0, 43200, "单Token绝对最大在线时长必须为 0~43200 分钟之间的整数");
                int idle = getIntValue(KEY_TOKEN_EXPIRE_MIN, DEFAULT_TOKEN_EXPIRE_MINUTES);
                if (abs > 0 && abs < idle) {
                    throw new BizException("单Token绝对最大在线时长（非0时）不能小于当前空闲有效时长(" + idle + "分钟)");
                }
            }
            case KEY_TOKEN_IDLE_RENEWAL, KEY_TOKEN_SINGLE_LOGIN -> {
                if (!"true".equalsIgnoreCase(value) && !"false".equalsIgnoreCase(value)
                        && !"1".equals(value) && !"0".equals(value)) {
                    throw new BizException("布尔策略开关仅支持 true / false");
                }
            }
            case KEY_SITE_NAME -> {
                if (value.isBlank()) {
                    throw new BizException("系统平台名称不能为空");
                }
            }
            case KEY_PWD_DEFAULT_INIT -> {
                String pwdError = RegexUtils.checkStrongPassword(value, null);
                if (pwdError != null) {
                    throw new BizException("系统默认初始" + pwdError);
                }
            }
            case KEY_APP_VERSION -> {
                if (value.isBlank() || value.length() > 64) {
                    throw new BizException("系统版本号不能为空且长度不能超过64个字符");
                }
            }
            default -> {
                // 非内置安全键不限制业务值格式
            }
        }
    }

    private int parseIntInRange(String raw, int min, int max, String errMsg) {
        try {
            int n = Integer.parseInt(raw);
            if (n < min || n > max) {
                throw new BizException(errMsg);
            }
            return n;
        } catch (NumberFormatException e) {
            throw new BizException(errMsg);
        }
    }

    private void upsertBuiltinConfig(String key, String name, String value, String group) {
        SysConfig param = findByConfigKey(key);
        if (param == null) {
            param = new SysConfig();
            param.setConfigKey(key);
            param.setConfigName(name);
            param.setConfigValue(value);
            param.setConfigGroup(group);
            param.setBuiltinFlag(1);
            configMapper.insert(param);
        } else {
            param.setConfigValue(value);
            configMapper.updateById(param);
        }
    }

    /** 按唯一索引列 config_key 查询单条配置记录 */
    private SysConfig findByConfigKey(String normalizedKey) {
        return configMapper.selectOne(new LambdaQueryWrapper<SysConfig>()
                .eq(SysConfig::getConfigKey, normalizedKey));
    }
}
