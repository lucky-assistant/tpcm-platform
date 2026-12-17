package com.acjs.tpcm.admin;

import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.security.autoconfigure.UserDetailsServiceAutoConfiguration;

/**
 * Web 服务启动主入口（监听端口 9919，上下文前缀 /tpcm）
 * <p>
 * 说明：本系统采用无状态 Header Token 鉴权（{@code TokenAuthenticationFilter}）与自定义登录认证流程，
 * 显式排除 {@link UserDetailsServiceAutoConfiguration} 以避免启动时生成无用的内存默认随机密码告警。
 * </p>
 */
@SpringBootApplication(
        scanBasePackages = "com.acjs.tpcm",
        exclude = {UserDetailsServiceAutoConfiguration.class}
)
@MapperScan("com.acjs.tpcm.**.mapper")
public class TpcmAdminApplication {

    public static void main(String[] args) {
        // 强制启用 AWT Headless 无图形界面模式，确保信创无头服务器稳定绘制图形验证码
        System.setProperty("java.awt.headless", "true");
        SpringApplication.run(TpcmAdminApplication.class, args);
    }
}
