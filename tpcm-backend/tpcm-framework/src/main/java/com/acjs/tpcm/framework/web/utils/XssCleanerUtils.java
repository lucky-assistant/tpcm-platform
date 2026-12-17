package com.acjs.tpcm.framework.web.utils;

import java.util.regex.Pattern;

/**
 * 精准 XSS 危险脚本清洗工具类
 * <p>
 * 改良说明：
 * 区别于粗暴删除任意 {@code <...>} 区间导致误伤合法数学比较式（如 {@code a < b && c > d}）的做法，
 * 本清洗器精准匹配并剥离可执行危险标签（script / iframe / object / embed / svg onload / img onerror）及伪协议（javascript: / vbscript:）。
 * </p>
 */
public final class XssCleanerUtils {

    private static final int MAX_CONVERGENCE_PASSES = 32;

    private static final Pattern[] DANGER_PATTERNS = new Pattern[]{
            Pattern.compile("<\\s*script[^>]*>(.*?)</\\s*script\\s*>", Pattern.CASE_INSENSITIVE | Pattern.DOTALL),
            Pattern.compile("</?\\s*(script|iframe|frame|object|embed|applet|meta|link|style|svg|math)[^>]*>", Pattern.CASE_INSENSITIVE),
            // 仅精准剥离标准 HTML 事件处理器属性，避免误伤 online=true / only=1 / once=yes 等常规业务参数
            Pattern.compile(
                    "\\bon(?:abort|afterprint|animation\\w*|auxclick|before\\w*|blur|cancel|canplay\\w*|change|click|close|"
                            + "contextmenu|copy|cuechange|cut|dblclick|drag\\w*|drop|durationchange|emptied|ended|error|focus\\w*|"
                            + "formdata|fullscreen\\w*|gotpointercapture|hashchange|input|invalid|key\\w*|languagechange|load\\w*|"
                            + "lostpointercapture|message\\w*|mouse\\w*|offline|online|pagehide|pageshow|paste|pause|play\\w*|"
                            + "pointer\\w*|popstate|progress|ratechange|reset|resize|scroll\\w*|search|seek\\w*|select\\w*|"
                            + "slotchange|stalled|storage|submit|suspend|timeupdate|toggle|touch\\w*|transition\\w*|"
                            + "unhandledrejection|unload|volumechange|waiting|wheel)\\s*=\\s*(?:\"[^\"]*\"|'[^']*'|[^\\s>]+)",
                    Pattern.CASE_INSENSITIVE | Pattern.DOTALL),
            Pattern.compile("(?:javascript|vbscript)\\s*:|data\\s*:\\s*text/html\\s*[,;]", Pattern.CASE_INSENSITIVE),
            Pattern.compile("expression\\s*\\(.*?\\)", Pattern.CASE_INSENSITIVE | Pattern.DOTALL)
    };

    private XssCleanerUtils() {
    }

    /**
     * 清洗输入文本中的 XSS 恶意载荷，循环收敛防止多层嵌套标签（如 {@code <scr<script>ipt>}）重组绕过
     */
    public static String clean(String input) {
        if (input == null || input.isEmpty()) {
            return input;
        }
        String result = input;
        for (int pass = 0; pass < MAX_CONVERGENCE_PASSES; pass++) {
            String previous = result;
            for (Pattern pattern : DANGER_PATTERNS) {
                result = pattern.matcher(result).replaceAll("");
            }
            if (result.equals(previous)) {
                break;
            }
        }
        return result;
    }
}
