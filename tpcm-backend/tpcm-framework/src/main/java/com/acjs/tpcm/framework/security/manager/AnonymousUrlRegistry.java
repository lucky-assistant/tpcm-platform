package com.acjs.tpcm.framework.security.manager;
import com.acjs.tpcm.framework.security.annotation.AnonymousAccess;

import com.acjs.tpcm.framework.config.TpcmProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.context.ApplicationContext;
import org.springframework.core.annotation.AnnotationUtils;
import org.springframework.stereotype.Component;
import org.springframework.util.AntPathMatcher;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

import java.util.Collections;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 免登录公开路由自动扫描与匹配注册表
 * <p>
 * 在所有单例 Bean 初始化完成后自动扫描全工程的 {@code RequestMappingHandlerMapping}，
 * 收集标注了 {@link AnonymousAccess} 的路由（含带路径变量如 {@code /dicts/{code}} 自动转为 {@code /dicts/*}），
 * 并合并 {@code application.yml} 中的 {@code tpcm.security.ignore-urls} 白名单。
 * </p>
 */
@Component
public class AnonymousUrlRegistry implements SmartInitializingSingleton {

    private static final Logger log = LoggerFactory.getLogger(AnonymousUrlRegistry.class);

    private final ApplicationContext applicationContext;
    private final TpcmProperties properties;
    private final AntPathMatcher pathMatcher = new AntPathMatcher();

    /**
     * HTTP 方法（或 ALL） -> Ant 路径集合
     */
    private final Map<String, Set<String>> methodPatterns = new ConcurrentHashMap<>();

    public AnonymousUrlRegistry(ApplicationContext applicationContext, TpcmProperties properties) {
        this.applicationContext = applicationContext;
        this.properties = properties;
    }

    @Override
    public void afterSingletonsInstantiated() {
        var configuredIgnoreUrls = properties.getSecurity().getIgnoreUrls();
        if (configuredIgnoreUrls != null && !configuredIgnoreUrls.isEmpty()) {
            Set<String> allSet = methodPatterns.computeIfAbsent("ALL", k -> ConcurrentHashMap.newKeySet());
            for (String url : configuredIgnoreUrls) {
                if (url != null && !url.isBlank()) {
                    allSet.add(url.trim());
                }
            }
        }

        Map<String, RequestMappingHandlerMapping> mappings =
                applicationContext.getBeansOfType(RequestMappingHandlerMapping.class);
        for (RequestMappingHandlerMapping mapping : mappings.values()) {
            Map<RequestMappingInfo, HandlerMethod> handlerMethods = mapping.getHandlerMethods();
            for (Map.Entry<RequestMappingInfo, HandlerMethod> entry : handlerMethods.entrySet()) {
                HandlerMethod handlerMethod = entry.getValue();
                boolean hasAnonOnMethod = AnnotationUtils.findAnnotation(handlerMethod.getMethod(), AnonymousAccess.class) != null;
                boolean hasAnonOnClass = AnnotationUtils.findAnnotation(handlerMethod.getBeanType(), AnonymousAccess.class) != null;
                if (!hasAnonOnMethod && !hasAnonOnClass) {
                    continue;
                }
                Set<String> rawPatterns = extractPatterns(entry.getKey());
                Set<RequestMethod> methods = entry.getKey().getMethodsCondition().getMethods();
                for (String rawPattern : rawPatterns) {
                    // 将 {id} 形式路径占位符转换为 Ant 通配符 *（非贪婪匹配避免吞并多段占位符）
                    String antPattern = rawPattern.replaceAll("\\{[^/}]+}", "*");
                    if (methods.isEmpty()) {
                        methodPatterns.computeIfAbsent("ALL", k -> ConcurrentHashMap.newKeySet()).add(antPattern);
                    } else {
                        for (RequestMethod m : methods) {
                            methodPatterns.computeIfAbsent(m.name(), k -> ConcurrentHashMap.newKeySet()).add(antPattern);
                        }
                    }
                }
            }
        }
        log.info("已完成 @AnonymousAccess 免登录路由自动扫描注册: {}", methodPatterns);
    }

    /**
     * 判断当前请求的 ServletPath 与 HTTP Method 是否命中免登录白名单
     */
    public boolean isAnonymousAllowed(String servletPath, String httpMethod) {
        if (servletPath == null) {
            return false;
        }
        if (matchAny(methodPatterns.get("ALL"), servletPath)) {
            return true;
        }
        if (httpMethod != null) {
            return matchAny(methodPatterns.get(httpMethod.toUpperCase()), servletPath);
        }
        return false;
    }

    private boolean matchAny(Set<String> patterns, String path) {
        if (patterns == null || patterns.isEmpty()) {
            return false;
        }
        for (String p : patterns) {
            if (pathMatcher.match(p, path)) {
                return true;
            }
        }
        return false;
    }

    private Set<String> extractPatterns(RequestMappingInfo info) {
        if (info.getPathPatternsCondition() != null) {
            return info.getPathPatternsCondition().getPatternValues();
        }
        return Collections.emptySet();
    }
}
