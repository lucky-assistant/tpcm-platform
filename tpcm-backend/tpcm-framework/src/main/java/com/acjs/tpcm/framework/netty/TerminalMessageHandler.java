package com.acjs.tpcm.framework.netty;

import io.netty.channel.Channel;

/**
 * Netty TCP 终端业务扩展处理器（SPI 扩展接缝）
 * <p>
 * 架构解耦设计：业务模块（如 {@code tpcm-biz}）只需声明一个实现本接口的 Spring Bean，
 * 即可零侵入接管终端注册鉴权、上行数据消费与断线清理逻辑，无需修改 {@code tpcm-framework} 底座代码。
 * 若业务模块未提供实现，{@link NettyTcpServer} 将自动回退为内置默认日志处理器。
 * </p>
 */
@FunctionalInterface
public interface TerminalMessageHandler {

    /**
     * 终端发起 {@code REGISTER} 注册时的接入鉴权钩子（默认放行，生产项目建议校验设备白名单或签名令牌）
     *
     * @param registerFrame 终端发送的注册帧（可在 {@code payload} 中携带令牌或签名）
     * @param channel       当前 TCP 通道
     * @return {@code true} 允许注册上线；{@code false} 拒绝注册并主动断开连接
     */
    default boolean authenticate(TerminalFrame registerFrame, Channel channel) {
        return true;
    }

    /**
     * 终端注册上线成功回调（可用于同步更新设备在线状态或写入集群路由表）
     */
    default void onRegistered(String terminalId, Channel channel) {
    }

    /**
     * 处理已注册终端上报的业务数据帧（由业务线程池异步调度执行，不阻塞 Netty IO 线程）
     *
     * @param terminalId 经服务端通道绑定的可信终端标识（非报文中未校验的伪造值）
     * @param frame      解析后的上行帧
     * @param channel    当前 TCP 通道（可直接回写应答帧）
     */
    void onMessage(String terminalId, TerminalFrame frame, Channel channel);

    /**
     * 终端断线或心跳超时下线回调（可用于清理设备在线状态或集群路由表）
     */
    default void onDisconnected(String terminalId, Channel channel) {
    }
}
