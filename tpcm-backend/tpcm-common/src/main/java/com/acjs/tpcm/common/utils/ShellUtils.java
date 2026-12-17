package com.acjs.tpcm.common.utils;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermission;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

/**
 * 操作系统命令与 Shell 脚本安全执行工具类（并发流防死锁 + 原生进程树清理）
 * <p>
 * 核心工程特性（规避传统 ProcessBuilder 四大常见生产事故）：
 * <ol>
 *     <li><b>杜绝管道死锁与线程池饥饿</b>：使用虚拟线程并发抽干 {@code stdout} 与 {@code stderr}，
 *         彻底规避固定线程池 + {@code CallerRunsPolicy} 下的并发死锁；</li>
 *     <li><b>防大输出 OOM 且不卡死子进程</b>：默认单流上限 4MB，超限后截断内存缓存但继续读取丢弃残余流，
 *         避免子进程写满 OS 管道缓冲区假死；</li>
 *     <li><b>超时强杀整棵进程树</b>：基于原生 {@link ProcessHandle#descendants()} 先杀后代子进程再杀主进程，
 *         杜绝孤儿进程残留；</li>
 *     <li><b>防命令注入优先设计</b>：优先提供参数数组 {@link #exec(String...)} 与脚本文件直传参数 {@link #execScriptFile(Path, String...)}，
 *         跳过二次 Shell 解析；Linux/macOS 自动兼容 {@code /bin/bash} 与精简镜像 {@code /bin/sh}，Windows 自动适配 {@code cmd.exe /c}。</li>
 * </ol>
 * </p>
 */
public final class ShellUtils {

    /** 默认命令执行超时：30 秒 */
    public static final Duration DEFAULT_TIMEOUT = Duration.ofSeconds(30);
    /** 默认单输出流最大内存缓冲：4 MB */
    public static final int DEFAULT_MAX_OUTPUT_BYTES = 4 * 1024 * 1024;

    private static final Pattern SAFE_COMMAND_NAME = Pattern.compile("^[a-zA-Z0-9._-]+$");

    private ShellUtils() {
    }

    /**
     * 命令执行结果快照（不可变 Record）
     *
     * @param exitCode   进程退出码（0 代表成功；超时强杀返回 -1）
     * @param stdout     标准输出内容（UTF-8）
     * @param stderr     标准错误内容（UTF-8）
     * @param timedOut   是否因超时被强杀
     * @param costMillis 实际耗时毫秒（基于 {@link System#nanoTime()} 单调计时）
     */
    public record CommandResult(
            int exitCode,
            String stdout,
            String stderr,
            boolean timedOut,
            long costMillis
    ) {
        /** 判断命令是否执行成功（未超时且退出码为 0） */
        public boolean isSuccess() {
            return !timedOut && exitCode == 0;
        }

        /** 按行切分标准输出（去除每行首尾空白并过滤空行） */
        public List<String> stdoutLines() {
            if (stdout == null || stdout.isEmpty()) {
                return Collections.emptyList();
            }
            return Arrays.stream(stdout.split("\\R"))
                    .map(String::trim)
                    .filter(s -> !s.isEmpty())
                    .toList();
        }

        /** 断言执行成功，否则抛出携带退出码与错误摘要的异常 */
        public CommandResult requireSuccess() {
            if (!isSuccess()) {
                String reason = timedOut ? "执行超时" : ("退出码=" + exitCode);
                String detail = (stderr != null && !stderr.isBlank()) ? stderr.trim() : stdout;
                throw new IllegalStateException("命令执行失败（" + reason + "）: " + detail);
            }
            return this;
        }
    }

    /**
     * 执行可选参数配置（不可变构造器）
     */
    public static final class ExecOptions {
        private final Path workingDirectory;
        private final Map<String, String> envVars;
        private final Duration timeout;
        private final String stdin;
        private final int maxOutputBytes;

        private ExecOptions(Builder builder) {
            this.workingDirectory = builder.workingDirectory;
            this.envVars = builder.envVars.isEmpty()
                    ? Collections.emptyMap()
                    : Collections.unmodifiableMap(new LinkedHashMap<>(builder.envVars));
            this.timeout = builder.timeout != null ? builder.timeout : DEFAULT_TIMEOUT;
            this.stdin = builder.stdin;
            this.maxOutputBytes = builder.maxOutputBytes > 0 ? builder.maxOutputBytes : DEFAULT_MAX_OUTPUT_BYTES;
        }

        /** 返回默认执行选项（30 秒超时、4MB 单流上限） */
        public static ExecOptions defaults() {
            return builder().build();
        }

        /** 创建执行选项构建器 */
        public static Builder builder() {
            return new Builder();
        }

        public static final class Builder {
            private Path workingDirectory;
            private final Map<String, String> envVars = new LinkedHashMap<>();
            private Duration timeout = DEFAULT_TIMEOUT;
            private String stdin;
            private int maxOutputBytes = DEFAULT_MAX_OUTPUT_BYTES;

            /** 指定子进程工作目录 */
            public Builder workingDirectory(Path workingDirectory) {
                this.workingDirectory = workingDirectory;
                return this;
            }

            /** 追加单条环境变量 */
            public Builder env(String key, String value) {
                if (key != null && value != null) {
                    this.envVars.put(key, value);
                }
                return this;
            }

            /** 批量追加环境变量（自动跳过 null 键或 null 值） */
            public Builder envVars(Map<String, String> envVars) {
                if (envVars != null) {
                    envVars.forEach((k, v) -> {
                        if (k != null && v != null) {
                            this.envVars.put(k, v);
                        }
                    });
                }
                return this;
            }

            /** 设置执行超时时间（必须大于 0） */
            public Builder timeout(Duration timeout) {
                this.timeout = timeout;
                return this;
            }

            /** 设置传递给子进程的标准输入内容（UTF-8） */
            public Builder stdin(String stdin) {
                this.stdin = stdin;
                return this;
            }

            /** 设置单输出流（stdout/stderr）最大缓存字节数（<=0 回退默认值 4MB） */
            public Builder maxOutputBytes(int maxOutputBytes) {
                this.maxOutputBytes = maxOutputBytes;
                return this;
            }

            /** 构建不可变执行选项实例 */
            public ExecOptions build() {
                return new ExecOptions(this);
            }
        }
    }

    // ========================================================================
    // 一、 安全参数数组执行（推荐：天然免疫 Shell 命令注入）
    // ========================================================================

    /**
     * 以参数数组方式直接执行可执行程序（不经过 Shell 解析，安全防注入）
     */
    public static CommandResult exec(String... command) {
        if (command == null || command.length == 0) {
            throw new IllegalArgumentException("命令参数数组不能为空");
        }
        return exec(Arrays.asList(command), ExecOptions.defaults());
    }

    /**
     * 以参数数组 + 完整选项执行外部程序
     */
    public static CommandResult exec(List<String> command, ExecOptions options) {
        validateCommand(command);
        ExecOptions opts = (options == null) ? ExecOptions.defaults() : options;
        if (opts.timeout.isZero() || opts.timeout.isNegative()) {
            throw new IllegalArgumentException("超时时间必须大于 0");
        }

        long startNano = DateTimeUtils.startTimer();
        ProcessBuilder pb = new ProcessBuilder(command);
        applyBuilderOptions(pb, opts);
        pb.redirectErrorStream(false);

        Process process = null;
        ExecutorService vte = Executors.newVirtualThreadPerTaskExecutor();
        try {
            process = pb.start();
            final Process proc = process;
            Future<String> outFuture = vte.submit(() -> readBoundedStream(proc.getInputStream(), opts.maxOutputBytes));
            Future<String> errFuture = vte.submit(() -> readBoundedStream(proc.getErrorStream(), opts.maxOutputBytes));

            // 有标准输入时异步写入并关闭 stdin，避免大载荷（>OS 管道缓冲）在 waitFor 前同步阻塞忽略超时；无输入时立即关闭发送 EOF
            if (opts.stdin != null && !opts.stdin.isEmpty()) {
                byte[] stdinBytes = opts.stdin.getBytes(StandardCharsets.UTF_8);
                vte.submit(() -> {
                    try (OutputStream os = proc.getOutputStream()) {
                        os.write(stdinBytes);
                        os.flush();
                    } catch (IOException ignored) {
                        // 子进程提前退出或超时强杀可能触发 Broken Pipe，属正常现象
                    }
                });
            } else {
                try {
                    proc.getOutputStream().close();
                } catch (IOException ignored) {
                }
            }

            boolean completed = proc.waitFor(opts.timeout.toMillis(), TimeUnit.MILLISECONDS);
            if (!completed) {
                killProcessTree(proc);
                closeProcessStreamsQuietly(proc);
                String partialOut = awaitStreamQuietly(outFuture, 500);
                String partialErr = awaitStreamQuietly(errFuture, 500);
                return new CommandResult(-1, partialOut, partialErr, true, DateTimeUtils.elapsedMillis(startNano));
            }

            String stdout = awaitStreamQuietly(outFuture, 3000);
            String stderr = awaitStreamQuietly(errFuture, 3000);
            return new CommandResult(proc.exitValue(), stdout, stderr, false, DateTimeUtils.elapsedMillis(startNano));
        } catch (InterruptedException e) {
            // 先完成进程树清理再恢复线程中断标记，防止 killProcessTree 内部 waitFor 立即抛中断跳过强杀
            if (process != null) {
                killProcessTree(process);
                closeProcessStreamsQuietly(process);
            }
            Thread.currentThread().interrupt();
            throw new IllegalStateException("命令执行线程被中断", e);
        } catch (IOException e) {
            if (process != null) {
                killProcessTree(process);
                closeProcessStreamsQuietly(process);
            }
            throw new IllegalStateException("启动系统命令失败: " + e.getMessage(), e);
        } finally {
            // 仅触发中断释放而非调用阻塞式 vte.close()，防止极端场景下子孙进程继承 FD 导致超时方法永久挂起
            vte.shutdownNow();
        }
    }

    // ========================================================================
    // 二、 Shell 命令行与脚本文件 / 脚本内容执行
    // ========================================================================

    /**
     * 通过系统 Shell（Linux/macOS 优先 {@code /bin/bash} 回退 {@code /bin/sh}，Windows 使用 {@code cmd.exe /c}）
     * 执行单条受控命令行（支持管道、重定向等）
     * <p>警告：仅用于受控运维指令，严禁直接拼接未校验的用户输入！</p>
     */
    public static CommandResult execShell(String shellCommand) {
        return execShell(shellCommand, ExecOptions.defaults());
    }

    /**
     * 通过系统 Shell 并携带完整选项执行单条受控命令行（支持工作目录、环境变量、标准输入与超时控制）
     */
    public static CommandResult execShell(String shellCommand, ExecOptions options) {
        if (shellCommand == null || shellCommand.isBlank()) {
            throw new IllegalArgumentException("Shell 命令不能为空");
        }
        return exec(buildShellCommand(shellCommand), options);
    }

    /**
     * 执行本地 Shell 脚本文件（参数以原生数组传递，严禁二次拼接 bash -c 防注入）
     */
    public static CommandResult execScriptFile(Path scriptPath, String... args) {
        return execScriptFile(scriptPath, ExecOptions.defaults(), args);
    }

    /**
     * 以完整选项执行本地 Shell 脚本文件（支持工作目录、环境变量、标准输入与超时控制）
     */
    public static CommandResult execScriptFile(Path scriptPath, ExecOptions options, String... args) {
        return exec(buildScriptCommand(scriptPath, args), options);
    }

    /**
     * 执行多行 Shell 脚本内容（自动落盘为仅属主可读写的临时脚本文件执行，规避超长 ARG_MAX 并在结束后彻底删除）
     */
    public static CommandResult execScriptContent(String scriptContent, String... args) {
        return execScriptContent(scriptContent, ExecOptions.defaults(), args);
    }

    /**
     * 以完整选项执行多行 Shell 脚本内容（支持工作目录、环境变量、标准输入与超时控制）
     */
    public static CommandResult execScriptContent(String scriptContent, ExecOptions options, String... args) {
        if (scriptContent == null || scriptContent.isBlank()) {
            throw new IllegalArgumentException("脚本内容不能为空");
        }
        Path tempScript = null;
        try {
            tempScript = createPrivateTempScript(scriptContent);
            return execScriptFile(tempScript, options, args);
        } catch (IOException e) {
            throw new IllegalStateException("创建临时脚本文件失败: " + e.getMessage(), e);
        } finally {
            if (tempScript != null) {
                try {
                    Files.deleteIfExists(tempScript);
                } catch (IOException ignored) {
                }
            }
        }
    }

    // ========================================================================
    // 三、 后台非阻塞执行（适合服务重启、守护脚本等场景）与实用探测
    // ========================================================================

    /**
     * 后台非阻塞启动命令（丢弃输出流，不等待退出，返回子进程 PID）
     */
    public static long execDetached(List<String> command, Path workingDirectory, Map<String, String> envVars) {
        validateCommand(command);
        ProcessBuilder pb = new ProcessBuilder(command);
        if (workingDirectory != null) {
            if (!Files.isDirectory(workingDirectory)) {
                throw new IllegalArgumentException("工作目录不存在: " + workingDirectory);
            }
            pb.directory(workingDirectory.toFile());
        }
        if (envVars != null && !envVars.isEmpty()) {
            Map<String, String> targetEnv = pb.environment();
            envVars.forEach((k, v) -> {
                if (k != null && v != null) {
                    targetEnv.put(k, v);
                }
            });
        }
        pb.redirectInput(ProcessBuilder.Redirect.from(new java.io.File(isWindows() ? "NUL" : "/dev/null")));
        pb.redirectOutput(ProcessBuilder.Redirect.DISCARD);
        pb.redirectError(ProcessBuilder.Redirect.DISCARD);
        try {
            Process proc = pb.start();
            return proc.pid();
        } catch (IOException e) {
            throw new IllegalStateException("后台启动进程失败: " + e.getMessage(), e);
        }
    }

    /**
     * 后台非阻塞执行 Shell 脚本文件（返回子进程 PID）
     */
    public static long execScriptDetached(Path scriptPath, Path workingDirectory, Map<String, String> envVars, String... args) {
        return execDetached(buildScriptCommand(scriptPath, args), workingDirectory, envVars);
    }

    /**
     * 检测指定命令在当前系统 PATH 中是否可用（仅允许安全命令名，防止注入）
     */
    public static boolean isCommandAvailable(String commandName) {
        if (commandName == null || !SAFE_COMMAND_NAME.matcher(commandName).matches()) {
            return false;
        }
        try {
            ExecOptions opts = ExecOptions.builder().timeout(Duration.ofSeconds(5)).build();
            CommandResult r = isWindows()
                    ? exec(List.of("where", commandName), opts)
                    : execShell("command -v " + commandName, opts);
            return r.isSuccess();
        } catch (Exception e) {
            return false;
        }
    }

    // ========================================================================
    // 内部辅助方法
    // ========================================================================

    private static void validateCommand(List<String> command) {
        if (command == null || command.isEmpty()) {
            throw new IllegalArgumentException("命令参数列表不能为空");
        }
        for (int i = 0; i < command.size(); i++) {
            String token = command.get(i);
            if (token == null) {
                throw new IllegalArgumentException("命令参数不能包含 null（索引=" + i + "）");
            }
            if (i == 0 && token.isBlank()) {
                throw new IllegalArgumentException("可执行命令名不能为空白");
            }
        }
    }

    private static List<String> buildShellCommand(String shellCommand) {
        if (isWindows()) {
            return List.of("cmd.exe", "/c", shellCommand);
        }
        return List.of(detectPosixShell(), "-c", shellCommand);
    }

    private static List<String> buildScriptCommand(Path scriptPath, String... args) {
        if (scriptPath == null || !Files.isRegularFile(scriptPath)) {
            throw new IllegalArgumentException("脚本文件不存在: " + scriptPath);
        }
        List<String> cmd = new ArrayList<>(3 + (args == null ? 0 : args.length));
        if (isWindows()) {
            cmd.add("cmd.exe");
            cmd.add("/c");
        } else {
            cmd.add(detectPosixShell());
        }
        cmd.add(scriptPath.toAbsolutePath().normalize().toString());
        if (args != null) {
            for (int i = 0; i < args.length; i++) {
                if (args[i] == null) {
                    throw new IllegalArgumentException("脚本参数不能包含 null（索引=" + i + "）");
                }
                cmd.add(args[i]);
            }
        }
        return cmd;
    }

    private static void applyBuilderOptions(ProcessBuilder pb, ExecOptions opts) {
        if (opts.workingDirectory != null) {
            if (!Files.isDirectory(opts.workingDirectory)) {
                throw new IllegalArgumentException("工作目录不存在: " + opts.workingDirectory);
            }
            pb.directory(opts.workingDirectory.toFile());
        }
        if (!opts.envVars.isEmpty()) {
            pb.environment().putAll(opts.envVars);
        }
    }

    private static String detectPosixShell() {
        Path bash = Path.of("/bin/bash");
        if (Files.isExecutable(bash)) {
            return "/bin/bash";
        }
        return "/bin/sh";
    }

    private static boolean isWindows() {
        return System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win");
    }

    private static Path createPrivateTempScript(String content) throws IOException {
        Path tempFile;
        try {
            Set<PosixFilePermission> ownerOnly = PosixFilePermissions.fromString("rwx------");
            tempFile = Files.createTempFile("tpcm-script-", ".sh", PosixFilePermissions.asFileAttribute(ownerOnly));
        } catch (UnsupportedOperationException e) {
            tempFile = Files.createTempFile("tpcm-script-", ".sh");
            tempFile.toFile().setExecutable(true, true);
        }
        // 统一转为 LF 换行符，避免 Windows CRLF 脚本在 Linux bash 下报 $'\r': command not found
        String normalized = content.replace("\r\n", "\n");
        Files.writeString(tempFile, normalized, StandardCharsets.UTF_8);
        return tempFile;
    }

    /**
     * 有界读取输出流：超过 maxBytes 后截断内存缓冲，但继续消费残余字节防止子进程管道阻塞
     */
    private static String readBoundedStream(InputStream in, int maxBytes) {
        ByteArrayOutputStream out = new ByteArrayOutputStream(Math.min(maxBytes, 8192));
        byte[] buf = new byte[4096];
        int buffered = 0;
        boolean truncated = false;
        try (InputStream stream = in) {
            int n;
            while ((n = stream.read(buf)) != -1) {
                if (buffered < maxBytes) {
                    int toWrite = Math.min(n, maxBytes - buffered);
                    out.write(buf, 0, toWrite);
                    buffered += toWrite;
                    if (toWrite < n) {
                        truncated = true;
                    }
                } else {
                    truncated = true;
                }
            }
        } catch (IOException ignored) {
            // 进程被超时强杀时关闭流可能抛出 Stream closed
        }
        String text = out.toString(StandardCharsets.UTF_8);
        return truncated ? text + "\n...[输出超出上限已截断]" : text;
    }

    private static String awaitStreamQuietly(Future<String> future, long waitMillis) {
        try {
            return future.get(waitMillis, TimeUnit.MILLISECONDS);
        } catch (Exception e) {
            future.cancel(true);
            return "";
        }
    }

    private static void closeProcessStreamsQuietly(Process process) {
        try {
            process.getOutputStream().close();
        } catch (Exception ignored) {
        }
        try {
            process.getInputStream().close();
        } catch (Exception ignored) {
        }
        try {
            process.getErrorStream().close();
        } catch (Exception ignored) {
        }
    }

    /**
     * 基于原生 ProcessHandle 强杀整棵进程树（先清理全部后代子进程，再清理根进程）
     */
    private static void killProcessTree(Process process) {
        boolean interrupted = false;
        List<ProcessHandle> descendants = List.of();
        try {
            ProcessHandle root = process.toHandle();
            descendants = root.descendants().toList();
            for (int i = descendants.size() - 1; i >= 0; i--) {
                descendants.get(i).destroy();
            }
            root.destroy();
            boolean exited;
            try {
                exited = process.waitFor(300, TimeUnit.MILLISECONDS);
            } catch (InterruptedException ie) {
                interrupted = true;
                exited = false;
            }
            if (!exited) {
                for (int i = descendants.size() - 1; i >= 0; i--) {
                    descendants.get(i).destroyForcibly();
                }
                root.destroyForcibly();
            }
        } catch (Exception e) {
            for (int i = descendants.size() - 1; i >= 0; i--) {
                try {
                    descendants.get(i).destroyForcibly();
                } catch (Exception ignored) {
                }
            }
            process.destroyForcibly();
        } finally {
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        }
    }

    /**
     * 离线使用示例（macOS / Linux 均可直接运行）
     */
    public static void main(String[] args) {
        CommandResult r1 = exec("echo", "Hello TPCM ShellUtils");
        System.out.println("数组命令 => success=" + r1.isSuccess() + ", stdout=" + r1.stdout().trim() + ", cost=" + r1.costMillis() + "ms");

        CommandResult r2 = execScriptContent("echo \"arg1=$1, arg2=$2\"", "alpha", "beta");
        System.out.println("脚本内容 => " + r2.stdout().trim());

        CommandResult r3 = execShell("cat", ExecOptions.builder().stdin("hello-stdin\n").build());
        System.out.println("标准输入 => " + r3.stdout().trim());
    }
}
