package com.acjs.tpcm.framework.config;

import com.acjs.tpcm.framework.web.annotation.IgnoreXss;
import com.acjs.tpcm.framework.web.utils.XssCleanerUtils;
import org.springframework.boot.jackson.autoconfigure.JsonMapperBuilderCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import tools.jackson.core.JsonParser;
import tools.jackson.databind.BeanProperty;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.SerializationFeature;
import tools.jackson.databind.ValueDeserializer;
import tools.jackson.databind.cfg.DateTimeFeature;
import tools.jackson.databind.deser.jdk.StringDeserializer;
import tools.jackson.databind.ext.javatime.deser.LocalDateDeserializer;
import tools.jackson.databind.ext.javatime.deser.LocalDateTimeDeserializer;
import tools.jackson.databind.ext.javatime.deser.LocalTimeDeserializer;
import tools.jackson.databind.ext.javatime.ser.LocalDateSerializer;
import tools.jackson.databind.ext.javatime.ser.LocalDateTimeSerializer;
import tools.jackson.databind.ext.javatime.ser.LocalTimeSerializer;
import tools.jackson.databind.module.SimpleModule;
import tools.jackson.databind.ser.std.ToStringSerializer;

import java.math.BigInteger;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.TimeZone;

/**
 * Web 层全局 JSON 序列化规范与字段级 XSS 反序列化配置
 * <p>
 * 按能力语义命名（不与特定序列化库名强绑定），核心职责：
 * 1. 将 {@code Long} 与 {@code BigInteger} 全局序列化为字符串，解决 19 位雪花主键传到前端 JS 精度丢失问题；
 * 2. 统一 {@code LocalDateTime} / {@code LocalDate} / {@code LocalTime} 序列化与反序列化格式及东八区时区；
 * 3. 对前端传入的 JSON 字符串属性自动执行精准 XSS 清洗（若字段标注 {@link IgnoreXss} 则原样放行）。
 * </p>
 */
@Configuration
public class WebSerializationConfig {

    private static final DateTimeFormatter DT_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static final DateTimeFormatter D_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd");
    private static final DateTimeFormatter T_FMT = DateTimeFormatter.ofPattern("HH:mm:ss");

    @Bean
    public JsonMapperBuilderCustomizer tpcmWebSerializationCustomizer() {
        return builder -> {
            SimpleModule tpcmWebModule = new SimpleModule("TpcmWebSerializationModule");

            // Long / BigInteger 转 String 防前端 16 位最大安全整数精度截断
            tpcmWebModule.addSerializer(Long.class, ToStringSerializer.instance);
            tpcmWebModule.addSerializer(Long.TYPE, ToStringSerializer.instance);
            tpcmWebModule.addSerializer(BigInteger.class, ToStringSerializer.instance);

            // JavaTime 标准日期时间格式化
            tpcmWebModule.addSerializer(LocalDateTime.class, new LocalDateTimeSerializer(DT_FMT));
            tpcmWebModule.addDeserializer(LocalDateTime.class, new LocalDateTimeDeserializer(DT_FMT));
            tpcmWebModule.addSerializer(LocalDate.class, new LocalDateSerializer(D_FMT));
            tpcmWebModule.addDeserializer(LocalDate.class, new LocalDateDeserializer(D_FMT));
            tpcmWebModule.addSerializer(LocalTime.class, new LocalTimeSerializer(T_FMT));
            tpcmWebModule.addDeserializer(LocalTime.class, new LocalTimeDeserializer(T_FMT));

            // JSON 字符串字段级精准 XSS 清洗
            tpcmWebModule.addDeserializer(String.class, new XssJsonStringDeserializer(false));

            builder.defaultTimeZone(TimeZone.getTimeZone("GMT+8"))
                    .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)
                    .configure(SerializationFeature.FAIL_ON_EMPTY_BEANS, false)
                    .configure(DateTimeFeature.WRITE_DATES_AS_TIMESTAMPS, false)
                    .addModule(tpcmWebModule);
        };
    }

    /**
     * 支持识别 {@link IgnoreXss} 注解的上下文感知 JSON 字符串防 XSS 反序列化器
     */
    public static class XssJsonStringDeserializer extends ValueDeserializer<String> {

        private final boolean skipXss;

        public XssJsonStringDeserializer(boolean skipXss) {
            this.skipXss = skipXss;
        }

        @Override
        public String deserialize(JsonParser p, DeserializationContext ctxt) {
            String raw = StringDeserializer.instance.deserialize(p, ctxt);
            if (raw == null || skipXss) {
                return raw;
            }
            return XssCleanerUtils.clean(raw);
        }

        @Override
        public ValueDeserializer<?> createContextual(DeserializationContext ctxt, BeanProperty property) {
            if (property != null) {
                IgnoreXss ignore = property.getAnnotation(IgnoreXss.class);
                if (ignore != null) {
                    return new XssJsonStringDeserializer(true);
                }
            }
            return this;
        }
    }
}
