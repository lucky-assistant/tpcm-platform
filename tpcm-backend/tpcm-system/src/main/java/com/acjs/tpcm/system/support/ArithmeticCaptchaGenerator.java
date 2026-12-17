package com.acjs.tpcm.system.support;

import org.springframework.stereotype.Component;

import javax.imageio.ImageIO;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.security.SecureRandom;
import java.util.Base64;

/**
 * 纯 Java2D 算术计算图形验证码生成器（兼容 Linux / 银河麒麟 / 统信 UOS 无界面 Headless 环境）
 * <p>
 * 选型理由：
 * 1. 算术形式（如 {@code 16 + 7 = ?}、{@code 25 - 8 = ?}）无字母 0/O/1/l 辨识混淆问题；
 * 2. 使用 JVM 跨平台逻辑字体 {@link Font#SANS_SERIF} 配合干扰线/噪点绘制（精简 Linux 容器环境仍需安装基础 fontconfig/字体包）；
 * 3. 输出轻量级 PNG Base64 数据流，不在磁盘产生临时文件。
 * </p>
 */
@Component
public class ArithmeticCaptchaGenerator {

    private static final int WIDTH = 136;
    private static final int HEIGHT = 42;
    private static final SecureRandom RANDOM = new SecureRandom();

    public record GeneratedCaptcha(String expressionText, String expectedAnswer, String imageBase64) {
    }

    public GeneratedCaptcha generate() {
        int a = RANDOM.nextInt(25) + 5;
        int b = RANDOM.nextInt(15) + 2;
        boolean addition = RANDOM.nextBoolean();

        String expr;
        int answer;
        if (addition) {
            expr = a + " + " + b + " = ?";
            answer = a + b;
        } else {
            int max = Math.max(a, b);
            int min = Math.min(a, b);
            expr = max + " - " + min + " = ?";
            answer = max - min;
        }

        BufferedImage image = new BufferedImage(WIDTH, HEIGHT, BufferedImage.TYPE_INT_RGB);
        Graphics2D g2d = image.createGraphics();
        try {
            g2d.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g2d.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);

            g2d.setColor(new Color(244, 247, 252));
            g2d.fillRect(0, 0, WIDTH, HEIGHT);

            g2d.setStroke(new BasicStroke(1.3f));
            for (int i = 0; i < 4; i++) {
                g2d.setColor(new Color(180 + RANDOM.nextInt(50), 190 + RANDOM.nextInt(50), 215 + RANDOM.nextInt(35)));
                g2d.drawLine(RANDOM.nextInt(WIDTH / 3), RANDOM.nextInt(HEIGHT),
                        WIDTH / 2 + RANDOM.nextInt(WIDTH / 2), RANDOM.nextInt(HEIGHT));
            }
            for (int i = 0; i < 22; i++) {
                g2d.setColor(new Color(150 + RANDOM.nextInt(80), 160 + RANDOM.nextInt(80), 180 + RANDOM.nextInt(70)));
                g2d.fillOval(RANDOM.nextInt(WIDTH), RANDOM.nextInt(HEIGHT), 2, 2);
            }

            g2d.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 20));
            char[] chars = expr.toCharArray();
            int x = 12;
            for (char c : chars) {
                if (c == ' ') {
                    x += 5;
                    continue;
                }
                g2d.setColor(new Color(25 + RANDOM.nextInt(60), 55 + RANDOM.nextInt(85), 130 + RANDOM.nextInt(85)));
                double angle = (RANDOM.nextDouble() - 0.5) * 0.16;
                g2d.rotate(angle, x, 27);
                g2d.drawString(String.valueOf(c), x, 28);
                g2d.rotate(-angle, x, 27);
                x += 13;
            }

            ByteArrayOutputStream out = new ByteArrayOutputStream();
            ImageIO.write(image, "png", out);
            String b64 = "data:image/png;base64," + Base64.getEncoder().encodeToString(out.toByteArray());
            return new GeneratedCaptcha(expr, String.valueOf(answer), b64);
        } catch (Exception e) {
            throw new IllegalStateException("生成算术验证码图像失败", e);
        } finally {
            g2d.dispose();
        }
    }
}
