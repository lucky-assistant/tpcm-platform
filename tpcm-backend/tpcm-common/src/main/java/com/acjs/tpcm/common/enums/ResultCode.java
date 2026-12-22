package com.acjs.tpcm.common.enums;

/**
 * 系统通用标准响应状态码枚举
 * <p>
 * 覆盖常规成功、客户端参数错误、认证失效、无操作权限、限流防重、第三方验签失败及服务端未知异常。
 * </p>
 */
public enum ResultCode implements IResultCode {

    SUCCESS(200, "操作成功"),
    BAD_REQUEST(400, "请求参数校验不通过"),
    UNAUTHORIZED(401, "登录状态已失效或尚未登录，请重新登录"),
    PASSWORD_EXPIRED(4011, "密码已超出有效周期或需首次强制修改，请先修改密码"),
    LICENSE_INVALID(4013, "系统授权无效或已过期，请导入有效授权文件"),
    LICENSE_READ_ONLY(4014, "当前处于授权宽限只读期，禁止执行写入或变更操作"),
    FORBIDDEN(403, "抱歉，您没有执行该操作的权限"),
    NOT_FOUND(404, "请求的资源或接口不存在"),
    METHOD_NOT_ALLOWED(405, "不支持当前HTTP请求方法"),
    CONFLICT_DUPLICATE(409, "数据已存在，请勿重复添加"),
    REPEAT_SUBMIT(4291, "请求正在处理中，请勿重复提交"),
    IDEMPOTENT_REJECT(4292, "幂等凭证无效或请求已被处理，请刷新重试"),
    TOO_MANY_REQUESTS(429, "访问过于频繁，请稍后再试"),
    OPENAPI_AUTH_FAILED(4012, "第三方应用凭证无效或签名校验失败"),
    CRYPTO_VERIFY_FAILED(4002, "安全加密报文解密或签名校验失败"),
    INTERNAL_ERROR(500, "系统内部繁忙，请稍后重试");

    private final int code;
    private final String message;

    ResultCode(int code, String message) {
        this.code = code;
        this.message = message;
    }

    @Override
    public int getCode() {
        return code;
    }

    @Override
    public String getMessage() {
        return message;
    }
}
