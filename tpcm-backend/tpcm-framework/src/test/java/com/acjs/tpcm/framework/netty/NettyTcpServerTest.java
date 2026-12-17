package com.acjs.tpcm.framework.netty;

import com.acjs.tpcm.common.utils.JsonUtils;
import com.acjs.tpcm.framework.config.TpcmProperties;
import io.netty.bootstrap.Bootstrap;
import io.netty.channel.Channel;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelInboundHandlerAdapter;
import io.netty.channel.ChannelInitializer;
import io.netty.channel.ChannelPipeline;
import io.netty.channel.EventLoopGroup;
import io.netty.channel.MultiThreadIoEventLoopGroup;
import io.netty.channel.SimpleChannelInboundHandler;
import io.netty.channel.nio.NioIoHandler;
import io.netty.channel.socket.SocketChannel;
import io.netty.channel.socket.nio.NioSocketChannel;
import io.netty.handler.codec.LengthFieldBasedFrameDecoder;
import io.netty.handler.codec.LengthFieldPrepender;
import io.netty.handler.codec.string.StringDecoder;
import io.netty.handler.codec.string.StringEncoder;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

/**
 * {@link NettyTcpServer} 集成测试（验证注册鉴权、业务扩展回调、Pipeline 定制器与服务端主动下发）
 */
class NettyTcpServerTest {

    @Test
    void shouldSupportAuthBusinessHandlerAndPipelineCustomizer() throws Exception {
        TpcmProperties props = new TpcmProperties();
        props.getNetty().setEnabled(true);
        props.getNetty().setPort(0); // 系统分配空闲端口，杜绝端口冲突

        AtomicBoolean customizerInvoked = new AtomicBoolean(false);
        AtomicBoolean authRanOffEventLoop = new AtomicBoolean(false);
        AtomicReference<String> receivedTerminalId = new AtomicReference<>();
        AtomicReference<String> receivedPayload = new AtomicReference<>();
        CountDownLatch msgLatch = new CountDownLatch(1);
        CountDownLatch disconnectLatch = new CountDownLatch(1);

        TerminalMessageHandler bizHandler = new TerminalMessageHandler() {
            @Override
            public boolean authenticate(TerminalFrame registerFrame, Channel channel) {
                if (!channel.eventLoop().inEventLoop()) {
                    authRanOffEventLoop.set(true);
                }
                return "VALID_TOKEN".equals(registerFrame.payload());
            }

            @Override
            public void onMessage(String terminalId, TerminalFrame frame, Channel channel) {
                receivedTerminalId.set(terminalId);
                receivedPayload.set(frame.payload());
                msgLatch.countDown();
            }

            @Override
            public void onDisconnected(String terminalId, Channel channel) {
                if ("DEV_001".equals(terminalId)) {
                    disconnectLatch.countDown();
                }
            }
        };

        NettyPipelineCustomizer customizer = pipeline -> {
            customizerInvoked.set(true);
            pipeline.addBefore(
                    NettyTcpServer.HANDLER_TERMINAL_INBOUND,
                    "testMarkerHandler",
                    new ChannelInboundHandlerAdapter() {
                        @Override
                        public void channelRead(ChannelHandlerContext ctx, Object msg) throws Exception {
                            super.channelRead(ctx, msg);
                        }
                    }
            );
        };

        var bizPool = Executors.newVirtualThreadPerTaskExecutor();
        NettyTcpServer server = new NettyTcpServer(props, bizHandler, List.of(customizer), bizPool);
        EventLoopGroup clientGroup = new MultiThreadIoEventLoopGroup(1, NioIoHandler.newFactory());

        try {
            server.startServer();
            int port = server.getBoundPort();
            assertTrue(port > 0);

            // 1. 鉴权失败的终端必须收到 REGISTER_REJECT 并被服务端断开
            BlockingQueue<TerminalFrame> badQueue = new LinkedBlockingQueue<>();
            Channel badClient = connectTestClient(clientGroup, port, badQueue);
            badClient.writeAndFlush(JsonUtils.toJson(TerminalFrame.of(TerminalFrame.TYPE_REGISTER, "DEV_BAD", "WRONG")));
            TerminalFrame reject = badQueue.poll(3, TimeUnit.SECONDS);
            assertNotNull(reject);
            assertEquals(TerminalFrame.TYPE_REGISTER_REJECT, reject.type());
            assertTrue(badClient.closeFuture().await(3, TimeUnit.SECONDS));
            assertFalse(server.isOnline("DEV_BAD"));

            // 2. 合法终端先发未注册 DATA 应被拦截，再发合法 REGISTER 成功上线
            BlockingQueue<TerminalFrame> goodQueue = new LinkedBlockingQueue<>();
            Channel goodClient = connectTestClient(clientGroup, port, goodQueue);
            goodClient.writeAndFlush(JsonUtils.toJson(TerminalFrame.of(TerminalFrame.TYPE_DATA, "DEV_001", "before-reg")));
            TerminalFrame errResp = goodQueue.poll(3, TimeUnit.SECONDS);
            assertNotNull(errResp);
            assertEquals(TerminalFrame.TYPE_ERROR, errResp.type());
            assertEquals("UNREGISTERED", errResp.payload());

            goodClient.writeAndFlush(JsonUtils.toJson(TerminalFrame.of(TerminalFrame.TYPE_REGISTER, "DEV_001", "VALID_TOKEN")));
            TerminalFrame regAck = goodQueue.poll(3, TimeUnit.SECONDS);
            assertNotNull(regAck);
            assertEquals(TerminalFrame.TYPE_REGISTER_ACK, regAck.type());
            assertTrue(server.isOnline("DEV_001"));
            assertTrue(customizerInvoked.get());
            assertTrue(authRanOffEventLoop.get(), "注册鉴权必须在业务线程池异步执行，不得阻塞 Netty IO 线程");

            // 3. 上行 DATA 路由至业务处理器（使用服务端绑定的可信 terminalId，无视报文里伪造的 terminalId）
            goodClient.writeAndFlush(JsonUtils.toJson(TerminalFrame.of(TerminalFrame.TYPE_DATA, "SPOOFED_ID", "temp=26.5")));
            assertTrue(msgLatch.await(3, TimeUnit.SECONDS));
            assertEquals("DEV_001", receivedTerminalId.get());
            assertEquals("temp=26.5", receivedPayload.get());

            // 4. 服务端主动下发指令给在线终端
            assertTrue(server.sendToTerminal("DEV_001", TerminalFrame.of("CMD", "DEV_001", "REBOOT")));
            TerminalFrame downstream = goodQueue.poll(3, TimeUnit.SECONDS);
            assertNotNull(downstream);
            assertEquals("CMD", downstream.type());
            assertEquals("REBOOT", downstream.payload());

            // 5. 断开连接触发离线回调
            goodClient.close().sync();
            assertTrue(disconnectLatch.await(3, TimeUnit.SECONDS));
            assertFalse(server.isOnline("DEV_001"));
        } finally {
            clientGroup.shutdownGracefully(0, 1, TimeUnit.SECONDS).awaitUninterruptibly(2, TimeUnit.SECONDS);
            server.shutdown();
            bizPool.close();
        }
    }

    @Test
    void shouldHandleNullDependenciesAndNullCustomizersSafely() {
        TpcmProperties props = new TpcmProperties();
        props.getNetty().setEnabled(true);
        props.getNetty().setPort(0);

        java.util.List<NettyPipelineCustomizer> listWithNull = new java.util.ArrayList<>();
        listWithNull.add(null);
        NettyTcpServer server = new NettyTcpServer(props, null, listWithNull, null);
        assertThrows(NullPointerException.class, () -> new NettyTcpServer(
                null, (TerminalMessageHandler) null, (List<NettyPipelineCustomizer>) null, null));
        try {
            server.startServer();
            assertTrue(server.getBoundPort() > 0);
        } finally {
            server.shutdown();
        }
    }

    private static Channel connectTestClient(EventLoopGroup group, int port, BlockingQueue<TerminalFrame> inbox)
            throws InterruptedException {
        Bootstrap bootstrap = new Bootstrap();
        bootstrap.group(group)
                .channel(NioSocketChannel.class)
                .handler(new ChannelInitializer<SocketChannel>() {
                    @Override
                    protected void initChannel(SocketChannel ch) {
                        ChannelPipeline p = ch.pipeline();
                        p.addLast(new LengthFieldBasedFrameDecoder(2 * 1024 * 1024, 0, 4, 0, 4));
                        p.addLast(new LengthFieldPrepender(4));
                        p.addLast(new StringDecoder(StandardCharsets.UTF_8));
                        p.addLast(new StringEncoder(StandardCharsets.UTF_8));
                        p.addLast(new SimpleChannelInboundHandler<String>() {
                            @Override
                            protected void channelRead0(ChannelHandlerContext ctx, String msg) {
                                TerminalFrame frame = JsonUtils.parseObject(msg, TerminalFrame.class);
                                if (frame != null) {
                                    inbox.offer(frame);
                                }
                            }
                        });
                    }
                });
        return bootstrap.connect("127.0.0.1", port).sync().channel();
    }
}
