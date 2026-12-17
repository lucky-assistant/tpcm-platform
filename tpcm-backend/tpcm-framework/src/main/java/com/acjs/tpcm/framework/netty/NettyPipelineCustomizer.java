package com.acjs.tpcm.framework.netty;

import io.netty.channel.ChannelPipeline;

/**
 * Netty {@link ChannelPipeline} 责任链扩展定制器（过滤器/拦截器链挂载入口）
 * <p>
 * 业务模块可通过声明一个或多个实现本接口的 Spring Bean（支持 {@code @Order} 控制顺序），
 * 在每个新连接建立时向 {@link ChannelPipeline} 中插入自定义 Handler（如 TLS 加密、IP 黑白名单过滤、
 * 流量限速、抓包日志或替换默认编解码器）。
 * </p>
 */
@FunctionalInterface
public interface NettyPipelineCustomizer {

    /**
     * 定制当前连接的 Netty ChannelPipeline
     *
     * @param pipeline 已装载默认帧编解码、空闲检测与终端路由 Handler 的流水线
     */
    void customize(ChannelPipeline pipeline);
}
