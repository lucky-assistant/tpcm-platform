package com.acjs.tpcm.framework.netty;

import com.acjs.tpcm.common.utils.JsonUtils;
import com.acjs.tpcm.framework.config.TpcmProperties;
import com.acjs.tpcm.framework.config.ThreadPoolConfig;
import io.netty.bootstrap.ServerBootstrap;
import io.netty.channel.Channel;
import io.netty.channel.ChannelFuture;
import io.netty.channel.ChannelFutureListener;
import io.netty.channel.ChannelHandler;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelInitializer;
import io.netty.channel.ChannelOption;
import io.netty.channel.ChannelPipeline;
import io.netty.channel.EventLoopGroup;
import io.netty.channel.MultiThreadIoEventLoopGroup;
import io.netty.channel.SimpleChannelInboundHandler;
import io.netty.channel.WriteBufferWaterMark;
import io.netty.channel.nio.NioIoHandler;
import io.netty.channel.socket.SocketChannel;
import io.netty.channel.socket.nio.NioServerSocketChannel;
import io.netty.handler.codec.LengthFieldBasedFrameDecoder;
import io.netty.handler.codec.LengthFieldPrepender;
import io.netty.handler.codec.string.StringDecoder;
import io.netty.handler.codec.string.StringEncoder;
import io.netty.handler.timeout.IdleState;
import io.netty.handler.timeout.IdleStateEvent;
import io.netty.handler.timeout.IdleStateHandler;
import io.netty.util.AttributeKey;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;

/**
 * 内置可插拔 Netty TCP 终端长连接通信服务（端口 9010，默认关闭）
 * <p>
 * 架构说明：
 * 1. 受 {@code @ConditionalOnProperty(prefix = "tpcm.netty", name = "enabled", havingValue = "true")} 控制，
 *    默认关闭状态下 Spring 不加载此 Bean，不创建 Netty 线程也不监听端口；
 * 2. 开启后默认装配 4 字节定长帧头编解码器、单调时钟 {@link IdleStateHandler} 读空闲心跳检测与在线 {@code Channel} 路由注册表；
 * 3. 预留两处轻量级扩展接缝（无需修改底座源码即可迭代）：
 *    - {@link TerminalMessageHandler}：业务模块实现后可接管注册鉴权、上线/断线回调与上行业务帧处理；
 *      若注入了业务线程池，上述回调（含 {@link TerminalMessageHandler#authenticate}）均投递至业务线程池执行，避免阻塞 Netty IO 线程；
 *    - {@link NettyPipelineCustomizer}：支持向 {@link ChannelPipeline} 插入 IP 过滤、TLS、日志或自定义协议编解码器；
 * 4. 应用停机时通过 {@link #shutdown()} 优雅关闭 BossGroup 与 WorkerGroup 并清理在线连接表。
 * </p>
 */
@Component
@ConditionalOnProperty(prefix = "tpcm.netty", name = "enabled", havingValue = "true")
public class NettyTcpServer {

    private static final Logger log = LoggerFactory.getLogger(NettyTcpServer.class);
    private static final AttributeKey<String> ATTR_TERMINAL_ID = AttributeKey.valueOf("terminalId");

    /** 写缓冲区高低水位线（低 64KB / 高 256KB），配合 isWritable() 防止慢消费或假死终端导致堆外内存堆积 */
    private static final WriteBufferWaterMark DEFAULT_WRITE_WATER_MARK = new WriteBufferWaterMark(64 * 1024, 256 * 1024);

    /** 无状态 @Sharable 编解码 Handler 单例复用，避免高并发建连时重复分配对象 */
    private static final LengthFieldPrepender SHARED_FRAME_PREPENDER = new LengthFieldPrepender(4);
    private static final StringDecoder SHARED_STRING_DECODER = new StringDecoder(StandardCharsets.UTF_8);
    private static final StringEncoder SHARED_STRING_ENCODER = new StringEncoder(StandardCharsets.UTF_8);

    /** 内置 Pipeline 默认 Handler 名称常量，便于 {@link NettyPipelineCustomizer} 精准插拔或替换 */
    public static final String HANDLER_FRAME_DECODER = "frameDecoder";
    public static final String HANDLER_FRAME_PREPENDER = "framePrepender";
    public static final String HANDLER_STRING_DECODER = "stringDecoder";
    public static final String HANDLER_STRING_ENCODER = "stringEncoder";
    public static final String HANDLER_IDLE_STATE = "idleStateHandler";
    public static final String HANDLER_TERMINAL_INBOUND = "terminalInboundHandler";

    private final TpcmProperties properties;
    private final TerminalMessageHandler messageHandler;
    private final List<NettyPipelineCustomizer> pipelineCustomizers;
    private final Executor bizExecutor;
    private final Map<String, Channel> terminalChannelRegistry = new ConcurrentHashMap<>();
    private final TerminalInboundHandler sharedInboundHandler = new TerminalInboundHandler();

    private EventLoopGroup bossGroup;
    private EventLoopGroup workerGroup;
    private Channel serverChannel;

    @Autowired
    public NettyTcpServer(
            TpcmProperties properties,
            ObjectProvider<TerminalMessageHandler> messageHandlerProvider,
            ObjectProvider<NettyPipelineCustomizer> pipelineCustomizersProvider,
            @Qualifier(ThreadPoolConfig.ASYNC_EXECUTOR_BEAN) ObjectProvider<Executor> bizExecutorProvider) {
        this.properties = Objects.requireNonNull(properties, "properties 不能为 null");
        this.messageHandler = resolveMessageHandler(messageHandlerProvider.getIfAvailable());
        this.pipelineCustomizers = pipelineCustomizersProvider.orderedStream()
                .filter(Objects::nonNull)
                .toList();
        this.bizExecutor = resolveBizExecutor(bizExecutorProvider.getIfAvailable());
    }

    /**
     * 便于单元测试与非 Spring 场景直接构造装配的构造函数
     */
    public NettyTcpServer(
            TpcmProperties properties,
            TerminalMessageHandler messageHandler,
            List<NettyPipelineCustomizer> pipelineCustomizers,
            Executor bizExecutor) {
        this.properties = Objects.requireNonNull(properties, "properties 不能为 null");
        this.messageHandler = resolveMessageHandler(messageHandler);
        this.pipelineCustomizers = (pipelineCustomizers == null)
                ? Collections.emptyList()
                : pipelineCustomizers.stream().filter(Objects::nonNull).toList();
        this.bizExecutor = resolveBizExecutor(bizExecutor);
    }

    private static TerminalMessageHandler resolveMessageHandler(TerminalMessageHandler candidate) {
        return (candidate != null) ? candidate : defaultLogHandler();
    }

    private static Executor resolveBizExecutor(Executor candidate) {
        if (candidate != null) {
            return candidate;
        }
        log.warn("未注入 Netty 业务线程池，终端鉴权与业务回调将退化为在当前 IO 线程同步执行，请勿在回调中执行阻塞操作");
        return Runnable::run;
    }

    private static TerminalMessageHandler defaultLogHandler() {
        return (terminalId, frame, channel) ->
                log.debug("收到终端上行数据 [terminalId={}, type={}]: {}", terminalId, frame.type(), frame.payload());
    }

    @PostConstruct
    public void startServer() {
        int port = properties.getNetty().getPort();
        int idleSec = Math.max(15, properties.getNetty().getReaderIdleSeconds());

        bossGroup = new MultiThreadIoEventLoopGroup(1, NioIoHandler.newFactory());
        workerGroup = new MultiThreadIoEventLoopGroup(NioIoHandler.newFactory());

        try {
            ServerBootstrap bootstrap = new ServerBootstrap();
            bootstrap.group(bossGroup, workerGroup)
                    .channel(NioServerSocketChannel.class)
                    .option(ChannelOption.SO_BACKLOG, 1024)
                    .option(ChannelOption.SO_REUSEADDR, true)
                    .childOption(ChannelOption.SO_KEEPALIVE, true)
                    .childOption(ChannelOption.TCP_NODELAY, true)
                    .childOption(ChannelOption.WRITE_BUFFER_WATER_MARK, DEFAULT_WRITE_WATER_MARK)
                    .childHandler(new ChannelInitializer<SocketChannel>() {
                        @Override
                        protected void initChannel(SocketChannel ch) {
                            ChannelPipeline pipeline = ch.pipeline();
                            // 4 字节长度前缀帧定界解码器（最大单帧 2MB，有状态不可共享），彻底解决 TCP 粘包与半包问题
                            pipeline.addLast(HANDLER_FRAME_DECODER, new LengthFieldBasedFrameDecoder(2 * 1024 * 1024, 0, 4, 0, 4));
                            pipeline.addLast(HANDLER_FRAME_PREPENDER, SHARED_FRAME_PREPENDER);
                            pipeline.addLast(HANDLER_STRING_DECODER, SHARED_STRING_DECODER);
                            pipeline.addLast(HANDLER_STRING_ENCODER, SHARED_STRING_ENCODER);
                            // 基于内部 System.nanoTime() 的读空闲超时检测（有状态不可共享）
                            pipeline.addLast(HANDLER_IDLE_STATE, new IdleStateHandler(idleSec, 0, 0, TimeUnit.SECONDS));
                            pipeline.addLast(HANDLER_TERMINAL_INBOUND, sharedInboundHandler);

                            // 执行外部注册的 Pipeline 拦截/定制链
                            for (NettyPipelineCustomizer customizer : pipelineCustomizers) {
                                customizer.customize(pipeline);
                            }
                        }
                    });

            ChannelFuture future = bootstrap.bind(port).sync();
            this.serverChannel = future.channel();
            log.info("内置 Netty TCP 终端通信服务已启动成功，监听端口: {}", getBoundPort());
        } catch (Exception e) {
            shutdown();
            throw new IllegalStateException("启动内置 Netty 服务失败 [port=" + port + "]", e);
        }
    }

    /**
     * 获取当前实际监听端口（支持配置 port=0 由系统分配随机端口时查询）
     */
    public int getBoundPort() {
        if (serverChannel != null && serverChannel.localAddress() instanceof InetSocketAddress addr) {
            return addr.getPort();
        }
        return properties.getNetty().getPort();
    }

    /**
     * 服务端主动向已注册在线的指定硬件/桌面终端下发消息
     */
    public boolean sendToTerminal(String terminalId, TerminalFrame frame) {
        if (terminalId == null || frame == null) {
            return false;
        }
        Channel ch = terminalChannelRegistry.get(terminalId);
        if (ch == null || !ch.isActive()) {
            return false;
        }
        if (!ch.isWritable()) {
            log.warn("终端写缓冲区已达高水位，拒绝本次下发以防堆外内存堆积: terminalId={}, bytesBeforeWritable={}",
                    terminalId, ch.bytesBeforeWritable());
            return false;
        }
        ch.writeAndFlush(JsonUtils.toJson(frame));
        return true;
    }

    /**
     * 判断指定终端当前是否在线
     */
    public boolean isOnline(String terminalId) {
        if (terminalId == null) {
            return false;
        }
        Channel ch = terminalChannelRegistry.get(terminalId);
        return ch != null && ch.isActive();
    }

    /**
     * 获取当前所有在线终端 ID 的不可变视图
     */
    public Set<String> getOnlineTerminalIds() {
        return Collections.unmodifiableSet(terminalChannelRegistry.keySet());
    }

    private void dispatchBiz(Runnable task) {
        Runnable guarded = () -> {
            try {
                task.run();
            } catch (Exception e) {
                log.error("Netty 终端业务回调执行异常: {}", e.getMessage(), e);
            }
        };
        bizExecutor.execute(guarded);
    }

    @ChannelHandler.Sharable
    private class TerminalInboundHandler extends SimpleChannelInboundHandler<String> {

        @Override
        protected void channelRead0(ChannelHandlerContext ctx, String rawJson) {
            TerminalFrame frame;
            try {
                frame = JsonUtils.parseObject(rawJson, TerminalFrame.class);
            } catch (Exception e) {
                log.warn("忽略非法 JSON 终端报文 [remote={}]: {}", ctx.channel().remoteAddress(), e.getMessage());
                ctx.writeAndFlush(JsonUtils.toJson(TerminalFrame.error(null, "INVALID_JSON")));
                return;
            }
            if (frame == null || frame.type() == null || frame.type().isBlank()) {
                return;
            }
            String frameType = frame.type().trim().toUpperCase(Locale.ROOT);
            switch (frameType) {
                case TerminalFrame.TYPE_REGISTER -> handleRegister(ctx, frame);
                case TerminalFrame.TYPE_HEARTBEAT -> {
                    String tid = ctx.channel().attr(ATTR_TERMINAL_ID).get();
                    if (tid == null) {
                        ctx.writeAndFlush(JsonUtils.toJson(TerminalFrame.error(null, "UNREGISTERED")));
                        return;
                    }
                    ctx.writeAndFlush(JsonUtils.toJson(TerminalFrame.heartbeatAck(tid)));
                }
                default -> {
                    String boundTid = ctx.channel().attr(ATTR_TERMINAL_ID).get();
                    if (boundTid == null) {
                        log.warn("拦截未注册终端的上行数据帧 [remote={}, type={}]", ctx.channel().remoteAddress(), frameType);
                        ctx.writeAndFlush(JsonUtils.toJson(TerminalFrame.error(null, "UNREGISTERED")));
                        return;
                    }
                    Channel channel = ctx.channel();
                    dispatchBiz(() -> messageHandler.onMessage(boundTid, frame, channel));
                }
            }
        }

        private void handleRegister(ChannelHandlerContext ctx, TerminalFrame frame) {
            if (frame.terminalId() == null || frame.terminalId().isBlank()) {
                ctx.writeAndFlush(JsonUtils.toJson(TerminalFrame.registerReject(null, "EMPTY_TERMINAL_ID")));
                return;
            }
            String tid = frame.terminalId().trim();
            Channel channel = ctx.channel();
            // 注册鉴权常涉及数据库/Redis 查询，投递至业务线程池执行，完成后切回当前 Channel 所属 EventLoop 完成注册或断连
            dispatchBiz(() -> {
                boolean authenticated;
                try {
                    authenticated = messageHandler.authenticate(frame, channel);
                } catch (Exception e) {
                    log.warn("终端注册鉴权异常 [terminalId={}, remote={}]: {}", tid, channel.remoteAddress(), e.getMessage());
                    authenticated = false;
                }
                final boolean authPassed = authenticated;
                if (channel.eventLoop().inEventLoop()) {
                    completeRegister(ctx, channel, tid, authPassed);
                } else if (!channel.eventLoop().isShuttingDown()) {
                    channel.eventLoop().execute(() -> completeRegister(ctx, channel, tid, authPassed));
                }
            });
        }

        /**
         * 必须在对应 Channel 的 EventLoop 线程中执行，确保与 {@link #channelInactive} 串行，避免异步鉴权期间断连导致僵尸连接残留
         */
        private void completeRegister(ChannelHandlerContext ctx, Channel channel, String tid, boolean authenticated) {
            if (!channel.isActive()) {
                log.debug("终端在异步鉴权完成前已断开连接，放弃注册: terminalId={}", tid);
                return;
            }
            if (!authenticated) {
                log.warn("终端注册鉴权被拒绝 [terminalId={}, remote={}]", tid, channel.remoteAddress());
                ctx.writeAndFlush(JsonUtils.toJson(TerminalFrame.registerReject(tid, "AUTH_FAILED")))
                        .addListener(ChannelFutureListener.CLOSE);
                return;
            }

            String prevTid = channel.attr(ATTR_TERMINAL_ID).getAndSet(tid);
            if (prevTid != null && !prevTid.equals(tid)) {
                terminalChannelRegistry.remove(prevTid, channel);
            }
            Channel displaced = terminalChannelRegistry.put(tid, channel);
            if (displaced != null && displaced != channel) {
                log.warn("同终端重复注册，关闭旧连接: terminalId={}, oldRemote={}", tid, displaced.remoteAddress());
                displaced.close();
            }
            ctx.writeAndFlush(JsonUtils.toJson(TerminalFrame.registerAck(tid)));
            log.info("终端设备已注册上线: terminalId={}, remote={}", tid, channel.remoteAddress());
            dispatchBiz(() -> messageHandler.onRegistered(tid, channel));
        }

        @Override
        public void userEventTriggered(ChannelHandlerContext ctx, Object evt) throws Exception {
            if (evt instanceof IdleStateEvent idleEvent && idleEvent.state() == IdleState.READER_IDLE) {
                String tid = ctx.channel().attr(ATTR_TERMINAL_ID).get();
                log.warn("终端心跳超时读空闲断开: terminalId={}, remote={}", tid, ctx.channel().remoteAddress());
                ctx.close();
            } else {
                super.userEventTriggered(ctx, evt);
            }
        }

        @Override
        public void channelInactive(ChannelHandlerContext ctx) throws Exception {
            Channel channel = ctx.channel();
            String tid = channel.attr(ATTR_TERMINAL_ID).get();
            if (tid != null) {
                boolean removed = terminalChannelRegistry.remove(tid, channel);
                log.info("终端设备已离线注销: terminalId={}", tid);
                if (removed) {
                    dispatchBiz(() -> messageHandler.onDisconnected(tid, channel));
                }
            }
            super.channelInactive(ctx);
        }

        @Override
        public void exceptionCaught(ChannelHandlerContext ctx, Throwable cause) {
            log.warn("Netty 终端通道异常 [remote={}]: {}", ctx.channel().remoteAddress(), cause.getMessage());
            ctx.close();
        }
    }

    @PreDestroy
    public void shutdown() {
        log.info("正在优雅关闭内置 Netty TCP 通信服务...");
        if (serverChannel != null) {
            serverChannel.close().awaitUninterruptibly(3, TimeUnit.SECONDS);
        }
        // 先停 bossGroup 彻底停止受理新连接，再优雅排空 workerGroup 的存量读写
        if (bossGroup != null) {
            bossGroup.shutdownGracefully(0, 3, TimeUnit.SECONDS).awaitUninterruptibly(5, TimeUnit.SECONDS);
        }
        if (workerGroup != null) {
            workerGroup.shutdownGracefully(0, 3, TimeUnit.SECONDS).awaitUninterruptibly(5, TimeUnit.SECONDS);
        }
        terminalChannelRegistry.clear();
    }
}
