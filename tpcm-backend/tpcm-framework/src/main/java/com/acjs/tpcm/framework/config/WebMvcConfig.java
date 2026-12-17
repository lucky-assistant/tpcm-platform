package com.acjs.tpcm.framework.config;

import com.acjs.tpcm.common.utils.DateTimeUtils;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.convert.converter.Converter;
import org.springframework.format.FormatterRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;

/**
 * Spring WebMVC 全局参数绑定与日期时间转换配置
 * <p>
 * 弥补 JSON 序列化配置仅覆盖 {@code @RequestBody} 的盲区：
 * 为所有 GET Query 参数与 Form 表单参数中的 {@link LocalDateTime}、{@link LocalDate}、{@link LocalTime}
 * 提供全局统一解析转换（复用 {@link DateTimeUtils}，自动兼容标准格式、ISO-8601、斜杠格式与纯日期），
 * 彻底消除各 Controller 重复手写 {@code @InitBinder} 的繁琐样板代码。
 * </p>
 */
@Configuration
public class WebMvcConfig implements WebMvcConfigurer {

    @Override
    public void addFormatters(FormatterRegistry registry) {
        registry.addConverter(stringToLocalDateTimeConverter());
        registry.addConverter(stringToLocalDateConverter());
        registry.addConverter(stringToLocalTimeConverter());
    }

    public Converter<String, LocalDateTime> stringToLocalDateTimeConverter() {
        return new Converter<>() {
            @Override
            public LocalDateTime convert(String source) {
                return DateTimeUtils.parseSmart(source);
            }
        };
    }

    public Converter<String, LocalDate> stringToLocalDateConverter() {
        return new Converter<>() {
            @Override
            public LocalDate convert(String source) {
                return DateTimeUtils.parseDate(source);
            }
        };
    }

    public Converter<String, LocalTime> stringToLocalTimeConverter() {
        return new Converter<>() {
            @Override
            public LocalTime convert(String source) {
                return DateTimeUtils.parseTime(source);
            }
        };
    }
}
