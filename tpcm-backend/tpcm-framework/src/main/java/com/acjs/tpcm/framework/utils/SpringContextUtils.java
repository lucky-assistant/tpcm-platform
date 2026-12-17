package com.acjs.tpcm.framework.utils;

import org.springframework.beans.BeansException;
import org.springframework.context.ApplicationContext;
import org.springframework.context.ApplicationContextAware;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

import java.util.Arrays;

/**
 * Spring 容器上下文静态访问工具类
 * <p>
 * 用于在非 Spring 托管对象（如静态工具方法、实体回调、Netty Handler 等场景）中安全获取 Bean、
 * 读取配置项、判断当前运行环境（dev / prod）或发布容器事件。
 * </p>
 */
@Component
public class SpringContextUtils implements ApplicationContextAware {

    private static volatile ApplicationContext applicationContext;

    @Override
    public void setApplicationContext(ApplicationContext context) throws BeansException {
        applicationContext = context;
    }

    /**
     * 获取当前已初始化的 Spring ApplicationContext
     */
    public static ApplicationContext getApplicationContext() {
        ApplicationContext ctx = applicationContext;
        if (ctx == null) {
            throw new IllegalStateException("Spring ApplicationContext 尚未初始化，请确认容器已启动");
        }
        return ctx;
    }

    /**
     * 按类型获取 Spring Bean
     */
    public static <T> T getBean(Class<T> requiredType) {
        return getApplicationContext().getBean(requiredType);
    }

    /**
     * 按名称与类型获取 Spring Bean
     */
    public static <T> T getBean(String beanName, Class<T> requiredType) {
        return getApplicationContext().getBean(beanName, requiredType);
    }

    /**
     * 判断容器中是否包含指定名称的 Bean
     */
    public static boolean containsBean(String beanName) {
        return applicationContext != null && applicationContext.containsBean(beanName);
    }

    /**
     * 读取环境配置属性值（不存在时返回默认值）
     */
    public static String getProperty(String key, String defaultValue) {
        Environment env = getApplicationContext().getEnvironment();
        return env.getProperty(key, defaultValue);
    }

    /**
     * 获取当前激活的 Spring Profile 列表
     */
    public static String[] getActiveProfiles() {
        return getApplicationContext().getEnvironment().getActiveProfiles();
    }

    /**
     * 判断当前是否运行在生产环境（active profiles 包含 {@code prod}）
     */
    public static boolean isProdProfile() {
        return Arrays.stream(getActiveProfiles()).anyMatch("prod"::equalsIgnoreCase);
    }

    /**
     * 发布 Spring 容器应用事件
     */
    public static void publishEvent(Object event) {
        getApplicationContext().publishEvent(event);
    }
}
