package com.acjs.tpcm.admin;

import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.core.Filter;
import org.apache.logging.log4j.core.LoggerContext;
import org.apache.logging.log4j.core.appender.AbstractAppender;
import org.apache.logging.log4j.core.appender.RollingFileAppender;
import org.apache.logging.log4j.core.config.ConfigurationSource;
import org.apache.logging.log4j.core.config.xml.XmlConfiguration;
import org.apache.logging.log4j.core.impl.Log4jLogEvent;
import org.apache.logging.log4j.core.layout.AbstractStringLayout;
import org.apache.logging.log4j.message.SimpleMessage;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 校验 log4j2-spring.xml 可被 Log4j2 正常解析，UTF-8 编码、LOG_PATH 覆盖及 INFO / WARN / ERROR 三卷过滤口径符合预期
 */
class Log4j2ConfigLoadTest {

    @Test
    void shouldLoadLog4j2XmlAndFilterLevelsAccurately() throws Exception {
        String prevLogPath = System.getProperty("LOG_PATH");
        String prevConsoleLevel = System.getProperty("LOG_CONSOLE_LEVEL");
        try {
            System.clearProperty("LOG_PATH");
            System.clearProperty("LOG_CONSOLE_LEVEL");
            XmlConfiguration config = loadConfig();

            assertEquals(4, config.getAppenders().size(), "应精确包含 ConsoleOut / InfoFile / WarnFile / ErrorFile 四个 Appender");
            AbstractAppender consoleAppender = config.getAppender("ConsoleOut");
            RollingFileAppender infoAppender = config.getAppender("InfoFile");
            RollingFileAppender warnAppender = config.getAppender("WarnFile");
            RollingFileAppender errorAppender = config.getAppender("ErrorFile");
            assertNotNull(consoleAppender);
            assertNotNull(infoAppender);
            assertNotNull(warnAppender);
            assertNotNull(errorAppender);

            // 验证默认日志目录为 ./logs 且全部使用 UTF-8 编码
            assertEquals("./logs/app-info.log", infoAppender.getFileName());
            assertEquals("./logs/app-warn.log", warnAppender.getFileName());
            assertEquals("./logs/app-error.log", errorAppender.getFileName());
            assertEquals(StandardCharsets.UTF_8, ((AbstractStringLayout) consoleAppender.getLayout()).getCharset());
            assertEquals(StandardCharsets.UTF_8, ((AbstractStringLayout) infoAppender.getLayout()).getCharset());
            assertEquals(StandardCharsets.UTF_8, ((AbstractStringLayout) warnAppender.getLayout()).getCharset());
            assertEquals(StandardCharsets.UTF_8, ((AbstractStringLayout) errorAppender.getLayout()).getCharset());

            // 验证 Root 绑定全部 4 个 Appender
            assertEquals(4, config.getRootLogger().getAppenderRefs().size());

            // 验证 ConsoleOut 默认接收 INFO 及以上（便于本地开发控制台查看）
            assertEquals(Filter.Result.DENY, filter(consoleAppender, Level.DEBUG));
            assertEquals(Filter.Result.ACCEPT, filter(consoleAppender, Level.INFO));
            assertEquals(Filter.Result.ACCEPT, filter(consoleAppender, Level.ERROR));

            // 验证 InfoFile：接收 INFO/WARN/ERROR，拒绝 DEBUG
            assertEquals(Filter.Result.DENY, filter(infoAppender, Level.DEBUG));
            assertEquals(Filter.Result.ACCEPT, filter(infoAppender, Level.INFO));
            assertEquals(Filter.Result.ACCEPT, filter(infoAppender, Level.WARN));
            assertEquals(Filter.Result.ACCEPT, filter(infoAppender, Level.ERROR));

            // 验证 WarnFile：仅接收 WARN，拒绝 INFO 与 ERROR（避免与 ErrorFile 重复）
            assertEquals(Filter.Result.DENY, filter(warnAppender, Level.INFO));
            assertEquals(Filter.Result.ACCEPT, filter(warnAppender, Level.WARN));
            assertEquals(Filter.Result.DENY, filter(warnAppender, Level.ERROR));

            // 验证 ErrorFile：仅接收 ERROR/FATAL，拒绝 WARN
            assertEquals(Filter.Result.DENY, filter(errorAppender, Level.WARN));
            assertEquals(Filter.Result.ACCEPT, filter(errorAppender, Level.ERROR));
            assertEquals(Filter.Result.ACCEPT, filter(errorAppender, Level.FATAL));

            // 验证通过 LOG_PATH 与 LOG_CONSOLE_LEVEL=OFF（生产防 console.log 双写膨胀）可动态生效
            System.setProperty("LOG_PATH", "/var/log/tpcm-custom");
            System.setProperty("LOG_CONSOLE_LEVEL", "OFF");
            XmlConfiguration customConfig = loadConfig();
            RollingFileAppender customInfo = customConfig.getAppender("InfoFile");
            AbstractAppender silentConsole = customConfig.getAppender("ConsoleOut");
            assertEquals("/var/log/tpcm-custom/app-info.log", customInfo.getFileName());
            assertEquals(Filter.Result.DENY, filter(silentConsole, Level.INFO));
            assertEquals(Filter.Result.DENY, filter(silentConsole, Level.WARN));
            assertEquals(Filter.Result.DENY, filter(silentConsole, Level.ERROR));
        } finally {
            if (prevLogPath == null) {
                System.clearProperty("LOG_PATH");
            } else {
                System.setProperty("LOG_PATH", prevLogPath);
            }
            if (prevConsoleLevel == null) {
                System.clearProperty("LOG_CONSOLE_LEVEL");
            } else {
                System.setProperty("LOG_CONSOLE_LEVEL", prevConsoleLevel);
            }
        }
    }

    private XmlConfiguration loadConfig() throws Exception {
        try (InputStream is = getClass().getClassLoader().getResourceAsStream("log4j2-spring.xml")) {
            assertNotNull(is, "log4j2-spring.xml 应存在于类路径中");
            ConfigurationSource source = new ConfigurationSource(is);
            LoggerContext ctx = new LoggerContext("log4j2-config-test");
            XmlConfiguration config = new XmlConfiguration(ctx, source);
            config.initialize();
            return config;
        }
    }

    private Filter.Result filter(AbstractAppender appender, Level level) {
        Filter f = appender.getFilter();
        assertNotNull(f);
        Log4jLogEvent event = Log4jLogEvent.newBuilder()
                .setLoggerName("com.acjs.tpcm.test")
                .setLevel(level)
                .setMessage(new SimpleMessage("test"))
                .build();
        return f.filter(event);
    }
}
