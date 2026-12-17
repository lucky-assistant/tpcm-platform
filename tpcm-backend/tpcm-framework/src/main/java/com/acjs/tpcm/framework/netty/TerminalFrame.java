package com.acjs.tpcm.framework.netty;

/**
 * Netty TCP 终端上行/下行默认 JSON 协议帧模板
 * <p>
 * 默认格式：{@code {"type":"REGISTER|HEARTBEAT|DATA","terminalId":"DEV_001","payload":"..."}}。
 * 具体业务项目落地时，可根据终端协议按需扩展字段（如 {@code msgId}/{@code timestamp}/{@code sign}）
 * 或通过 {@link NettyPipelineCustomizer} 替换为自定义二进制编解码器。
 * </p>
 */
public record TerminalFrame(String type, String terminalId, String payload) {

    public static final String TYPE_REGISTER = "REGISTER";
    public static final String TYPE_REGISTER_ACK = "REGISTER_ACK";
    public static final String TYPE_REGISTER_REJECT = "REGISTER_REJECT";
    public static final String TYPE_HEARTBEAT = "HEARTBEAT";
    public static final String TYPE_HEARTBEAT_ACK = "HEARTBEAT_ACK";
    public static final String TYPE_DATA = "DATA";
    public static final String TYPE_ERROR = "ERROR";

    public static TerminalFrame of(String type, String terminalId, String payload) {
        return new TerminalFrame(type, terminalId, payload);
    }

    public static TerminalFrame registerAck(String terminalId) {
        return new TerminalFrame(TYPE_REGISTER_ACK, terminalId, "OK");
    }

    public static TerminalFrame registerReject(String terminalId, String reason) {
        return new TerminalFrame(TYPE_REGISTER_REJECT, terminalId, reason);
    }

    public static TerminalFrame heartbeatAck(String terminalId) {
        return new TerminalFrame(TYPE_HEARTBEAT_ACK, terminalId, "PONG");
    }

    public static TerminalFrame error(String terminalId, String message) {
        return new TerminalFrame(TYPE_ERROR, terminalId, message);
    }
}
