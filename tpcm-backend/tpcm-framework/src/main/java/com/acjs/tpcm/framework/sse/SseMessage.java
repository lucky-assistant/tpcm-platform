package com.acjs.tpcm.framework.sse;

import java.io.Serializable;
import java.util.Map;

/**
 * 服务端 SSE 实时推送消息标准协议载荷
 * <p>
 * 对接前端两类核心实时交互：
 * 1. {@code FORCE_LOGOUT}：单 Token 空闲超时过期、管理员后台强制踢下线、密码重置或账号停用，通知前端弹窗并立即退回登录页；
 * 2. {@code CORNER_NOTIFY}：前端屏幕右下角通知弹窗队列（支持普通 info、成功 success、临期预警 warning、安全紧急告警 danger）。
 * </p>
 */
public class SseMessage implements Serializable {

    public static final String EVENT_CONNECTED = "CONNECTED";
    public static final String EVENT_HEARTBEAT = "HEARTBEAT";
    public static final String EVENT_FORCE_LOGOUT = "FORCE_LOGOUT";
    public static final String EVENT_CORNER_NOTIFY = "CORNER_NOTIFY";

    /**
     * 事件类型
     */
    private String eventType;

    /**
     * 弹窗消息级别：info / success / warning / danger
     */
    private String level;

    /**
     * 弹窗标题
     */
    private String title;

    /**
     * 消息正文内容
     */
    private String content;

    /**
     * 是否常驻不自动消失（重要告警如口令临期、篡改告警设为 true，需用户手动确认）
     */
    private boolean sticky;

    /**
     * 可选快捷跳转路由路径（例如点击“立即修改密码”跳转 "/profile"）
     */
    private String actionRoute;

    /**
     * 可选跳转按钮文案
     */
    private String actionText;

    private long timestamp;

    /**
     * 可选结构化扩展载荷（供业务事件按需携带上下文信息）
     */
    private Map<String, Object> payload;

    public SseMessage() {
        this.timestamp = System.currentTimeMillis();
    }

    public static SseMessage forceLogout(String reason) {
        SseMessage msg = new SseMessage();
        msg.setEventType(EVENT_FORCE_LOGOUT);
        msg.setLevel("warning");
        msg.setTitle("会话下线通知");
        msg.setContent(reason);
        msg.setSticky(true);
        return msg;
    }

    public static SseMessage cornerNotify(String level, String title, String content, boolean sticky, String actionRoute, String actionText) {
        SseMessage msg = new SseMessage();
        msg.setEventType(EVENT_CORNER_NOTIFY);
        msg.setLevel(level == null ? "info" : level);
        msg.setTitle(title);
        msg.setContent(content);
        msg.setSticky(sticky);
        msg.setActionRoute(actionRoute);
        msg.setActionText(actionText);
        return msg;
    }

    public String getEventType() {
        return eventType;
    }

    public void setEventType(String eventType) {
        this.eventType = eventType;
    }

    public String getLevel() {
        return level;
    }

    public void setLevel(String level) {
        this.level = level;
    }

    public String getTitle() {
        return title;
    }

    public void setTitle(String title) {
        this.title = title;
    }

    public String getContent() {
        return content;
    }

    public void setContent(String content) {
        this.content = content;
    }

    public boolean isSticky() {
        return sticky;
    }

    public void setSticky(boolean sticky) {
        this.sticky = sticky;
    }

    public String getActionRoute() {
        return actionRoute;
    }

    public void setActionRoute(String actionRoute) {
        this.actionRoute = actionRoute;
    }

    public String getActionText() {
        return actionText;
    }

    public void setActionText(String actionText) {
        this.actionText = actionText;
    }

    public long getTimestamp() {
        return timestamp;
    }

    public void setTimestamp(long timestamp) {
        this.timestamp = timestamp;
    }

    public Map<String, Object> getPayload() {
        return payload;
    }

    public void setPayload(Map<String, Object> payload) {
        this.payload = payload;
    }
}
