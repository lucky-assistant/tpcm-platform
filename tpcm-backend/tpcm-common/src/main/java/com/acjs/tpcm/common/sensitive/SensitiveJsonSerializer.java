package com.acjs.tpcm.common.sensitive;

import tools.jackson.core.JsonGenerator;
import tools.jackson.databind.BeanProperty;
import tools.jackson.databind.SerializationContext;
import tools.jackson.databind.ValueSerializer;

import java.util.Objects;

/**
 * Jackson 字段上下文感知脱敏序列化器
 * <p>
 * 自动识别字段上的 {@link Sensitive} 注解并调用对应 {@link SensitiveStrategy} 输出脱敏结果。
 * </p>
 */
public class SensitiveJsonSerializer extends ValueSerializer<String> {

    private final SensitiveStrategy strategy;

    public SensitiveJsonSerializer() {
        this(null);
    }

    public SensitiveJsonSerializer(SensitiveStrategy strategy) {
        this.strategy = strategy;
    }

    @Override
    public void serialize(String value, JsonGenerator gen, SerializationContext ctxt) {
        if (strategy != null && value != null) {
            gen.writeString(strategy.apply(value));
        } else {
            gen.writeString(value);
        }
    }

    @Override
    public ValueSerializer<?> createContextual(SerializationContext ctxt, BeanProperty property) {
        if (property == null) {
            return ctxt.getDefaultNullValueSerializer();
        }
        if (Objects.equals(property.getType().getRawClass(), String.class)) {
            Sensitive annotation = property.getAnnotation(Sensitive.class);
            if (annotation == null) {
                annotation = property.getContextAnnotation(Sensitive.class);
            }
            if (annotation != null) {
                return new SensitiveJsonSerializer(annotation.value());
            }
        }
        return ctxt.findValueSerializer(property.getType());
    }
}
