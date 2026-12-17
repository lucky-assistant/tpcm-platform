package com.acjs.tpcm.framework.orm;

import com.baomidou.mybatisplus.core.handlers.MetaObjectHandler;
import com.acjs.tpcm.framework.security.manager.SecurityContextUtils;
import org.apache.ibatis.reflection.MetaObject;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;

/**
 * MyBatis-Plus 实体审计字段纯 Java 自动填充处理器
 * <p>
 * 严格落实“禁用数据库内置函数（如 NOW()、CURRENT_TIMESTAMP）”规范：
 * 所有表的 create_time、update_time、create_by、update_by 均在此由应用层统一计算写入。
 * </p>
 */
@Component
public class AuditMetaObjectHandler implements MetaObjectHandler {

    @Override
    public void insertFill(MetaObject metaObject) {
        LocalDateTime now = LocalDateTime.now();
        Long currentUserId = SecurityContextUtils.getCurrentUserId();

        this.strictInsertFill(metaObject, "createTime", LocalDateTime.class, now);
        this.strictInsertFill(metaObject, "updateTime", LocalDateTime.class, now);
        if (currentUserId != null) {
            this.strictInsertFill(metaObject, "createBy", Long.class, currentUserId);
            this.strictInsertFill(metaObject, "updateBy", Long.class, currentUserId);
        }
    }

    @Override
    public void updateFill(MetaObject metaObject) {
        // 每次更新强制刷新 updateTime 为最新应用时间
        this.setFieldValByName("updateTime", LocalDateTime.now(), metaObject);
        Long currentUserId = SecurityContextUtils.getCurrentUserId();
        if (currentUserId != null) {
            this.setFieldValByName("updateBy", currentUserId, metaObject);
        }
    }
}
