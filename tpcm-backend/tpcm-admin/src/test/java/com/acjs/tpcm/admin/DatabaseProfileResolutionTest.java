package com.acjs.tpcm.admin;

import org.junit.jupiter.api.Test;
import org.springframework.boot.context.config.ConfigDataEnvironmentPostProcessor;
import org.springframework.core.env.SimpleCommandLinePropertySource;
import org.springframework.core.env.StandardEnvironment;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 验证多环境 + 多数据库 Profile 组合加载优先级（零外部 DB/Redis 依赖）
 */
class DatabaseProfileResolutionTest {

    private StandardEnvironment loadEnv(String activeProfiles) {
        StandardEnvironment env = new StandardEnvironment();
        if (activeProfiles != null) {
            // 模拟真实命令行参数：--spring.profiles.active=...
            env.getPropertySources().addFirst(
                    new SimpleCommandLinePropertySource("--spring.profiles.active=" + activeProfiles));
        }
        ConfigDataEnvironmentPostProcessor.applyTo(env);
        return env;
    }

    @Test
    void shouldDefaultToPostgreSqlAndSwitchCleanlyToMariaDb() {
        // 1. 默认启动（application.yml active=dev -> 自动通过 group 加载 db-pg）
        StandardEnvironment defaultEnv = loadEnv(null);
        assertEquals("org.postgresql.Driver", defaultEnv.getProperty("spring.datasource.driver-class-name"));
        assertTrue(defaultEnv.getProperty("spring.datasource.url", "").contains("reWriteBatchedInserts=true"));
        assertEquals("TpcmHikariPool", defaultEnv.getProperty("spring.datasource.hikari.pool-name"));
        assertEquals("true", defaultEnv.getProperty("springdoc.swagger-ui.enabled"));

        // 2. dev + db-mariadb -> 保留 dev 连接池与 Swagger，数据库精准切换为 MariaDB
        StandardEnvironment devMaria = loadEnv("dev,db-mariadb");
        assertEquals("org.mariadb.jdbc.Driver", devMaria.getProperty("spring.datasource.driver-class-name"));
        String mariaUrl = devMaria.getProperty("spring.datasource.url", "");
        assertTrue(mariaUrl.startsWith("jdbc:mariadb://"));
        assertTrue(mariaUrl.contains("timezone=Asia/Shanghai"));
        assertTrue(mariaUrl.contains("rewriteBatchedStatements=true"));
        assertFalse(mariaUrl.contains("serverTimezone="));
        assertEquals("TpcmHikariPool", devMaria.getProperty("spring.datasource.hikari.pool-name"));
        assertEquals("true", devMaria.getProperty("springdoc.swagger-ui.enabled"));

        // 3. 单独 prod -> 自动通过 group 加载 db-pg，并关闭 Swagger
        StandardEnvironment prodDefault = loadEnv("prod");
        assertEquals("org.postgresql.Driver", prodDefault.getProperty("spring.datasource.driver-class-name"));
        assertEquals("TpcmProdPool", prodDefault.getProperty("spring.datasource.hikari.pool-name"));
        assertEquals("false", prodDefault.getProperty("springdoc.swagger-ui.enabled"));

        // 4. prod + db-mariadb -> 保留 prod 连接池与关闭 Swagger，数据库精准切换为 MariaDB
        StandardEnvironment prodMaria = loadEnv("prod,db-mariadb");
        assertEquals("org.mariadb.jdbc.Driver", prodMaria.getProperty("spring.datasource.driver-class-name"));
        assertTrue(prodMaria.getProperty("spring.datasource.url", "").startsWith("jdbc:mariadb://"));
        assertEquals("TpcmProdPool", prodMaria.getProperty("spring.datasource.hikari.pool-name"));
        assertEquals("false", prodMaria.getProperty("springdoc.swagger-ui.enabled"));
    }
}
