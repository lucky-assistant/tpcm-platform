package com.acjs.tpcm.common.utils;

import com.acjs.tpcm.common.utils.ShellUtils.CommandResult;
import com.acjs.tpcm.common.utils.ShellUtils.ExecOptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;

import static org.junit.jupiter.api.Assertions.*;

/**
 * {@link ShellUtils} 单元测试（参数数组、Shell 管道、脚本文件/内容、标准输入、超时杀进程树与截断防护）
 */
@DisabledOnOs(OS.WINDOWS)
class ShellUtilsTest {

    @Test
    void shouldExecuteCommandArrayAndShellWithStdinAndEnv() {
        CommandResult r1 = ShellUtils.exec("echo", "tpcm-ok");
        assertTrue(r1.isSuccess());
        assertEquals("tpcm-ok", r1.stdout().trim());

        CommandResult r2 = ShellUtils.execShell("echo \"$MY_TAG\" | tr a-z A-Z",
                ExecOptions.builder().env("MY_TAG", "hello_ks").build());
        assertTrue(r2.isSuccess());
        assertEquals("HELLO_KS", r2.stdout().trim());

        CommandResult r3 = ShellUtils.execShell("cat",
                ExecOptions.builder().stdin("line1\nline2\n").build());
        assertTrue(r3.isSuccess());
        assertEquals(2, r3.stdoutLines().size());
    }

    @Test
    void shouldExecuteScriptFileAndScriptContentSafelyWithoutInjection(@TempDir Path tempDir) throws Exception {
        Path script = tempDir.resolve("demo.sh");
        Files.writeString(script, "#!/bin/sh\necho \"A=$1|B=$2\"\n", StandardCharsets.UTF_8);

        // 含 Shell 元字符的参数以原生数组传给脚本，不应触发命令注入
        String trickyArg = "val;echo HACKED";
        CommandResult fileRes = ShellUtils.execScriptFile(script, trickyArg, "second");
        assertTrue(fileRes.isSuccess());
        assertEquals("A=val;echo HACKED|B=second", fileRes.stdout().trim());

        // 含 Windows CRLF 换行的脚本内容应自动归一化为 LF 正常执行
        CommandResult contentRes = ShellUtils.execScriptContent("echo \"hello-$1\"\r\necho \"world\"\r\n", "ks");
        assertTrue(contentRes.isSuccess());
        assertEquals("hello-ks", contentRes.stdoutLines().get(0));
        assertEquals("world", contentRes.stdoutLines().get(1));
    }

    @Test
    void shouldKillTimedOutProcessAndTruncateOversizedOutputWithoutHanging() {
        CommandResult timeoutRes = ShellUtils.execShell("sleep 10",
                ExecOptions.builder().timeout(Duration.ofMillis(300)).build());
        assertTrue(timeoutRes.timedOut());
        assertFalse(timeoutRes.isSuccess());
        assertThrows(IllegalStateException.class, timeoutRes::requireSuccess);

        // 超出 maxOutputBytes 后应截断但继续排空残余流，正常退出不卡死
        CommandResult truncRes = ShellUtils.execShell("head -c 8192 /dev/zero | tr '\\0' 'A'",
                ExecOptions.builder().maxOutputBytes(256).timeout(Duration.ofSeconds(5)).build());
        assertTrue(truncRes.isSuccess());
        assertTrue(truncRes.stdout().contains("已截断"));

        // 大体积 stdin（>64KB）写给不消费输入的阻塞进程时，不应在 waitFor 前死锁，必须按超时返回
        String bigStdin = "A".repeat(256 * 1024);
        CommandResult bigStdinTimeout = ShellUtils.execShell("sleep 10",
                ExecOptions.builder().stdin(bigStdin).timeout(Duration.ofMillis(300)).build());
        assertTrue(bigStdinTimeout.timedOut());

        // envVars 含 null 键值应安全过滤不抛 NPE
        java.util.Map<String, String> envWithNull = new java.util.HashMap<>();
        envWithNull.put("VALID_K", "ok");
        envWithNull.put("NULL_V", null);
        envWithNull.put(null, "ignored");
        CommandResult envRes = ShellUtils.execShell("echo \"$VALID_K\"",
                ExecOptions.builder().envVars(envWithNull).build());
        assertTrue(envRes.isSuccess());
        assertEquals("ok", envRes.stdout().trim());
    }

    @Test
    void shouldStartDetachedProcessAndCheckCommandAvailability(@TempDir Path tempDir) throws Exception {
        Path script = tempDir.resolve("bg.sh");
        Files.writeString(script, "#!/bin/sh\nsleep 0.1\n", StandardCharsets.UTF_8);
        long pid = ShellUtils.execScriptDetached(script, tempDir, null);
        assertTrue(pid > 0);

        assertTrue(ShellUtils.isCommandAvailable("echo"));
        assertFalse(ShellUtils.isCommandAvailable("echo;rm -rf /"));
        assertThrows(IllegalArgumentException.class, () -> ShellUtils.exec("echo", null));
        assertThrows(IllegalArgumentException.class, () -> ShellUtils.exec("   "));
    }
}
