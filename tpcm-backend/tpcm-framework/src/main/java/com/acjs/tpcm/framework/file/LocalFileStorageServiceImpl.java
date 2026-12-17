package com.acjs.tpcm.framework.file;

import com.acjs.tpcm.common.crypto.DigestUtils;
import com.acjs.tpcm.common.utils.FileSafeUtils;
import com.acjs.tpcm.common.utils.FileUtils;
import com.acjs.tpcm.common.exception.BizException;
import com.acjs.tpcm.framework.config.TpcmProperties;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Set;
import java.util.UUID;

/**
 * 本地磁盘安全文件存储默认实现类
 * <p>
 * 安全加固措施：
 * 1. 读取文件流前 512 字节调用 {@link FileSafeUtils#verifyExtensionAndMagic} 核验扩展名白名单与文件头魔数，阻断伪造后缀上传；
 * 2. 物理落盘一律采用 {@code yyyy/MM/dd/随机UUID.ext} 重命名，不拼接用户原始文件名，避免特殊字符与重名覆盖；
 * 3. 读取与删除均经过 {@link FileSafeUtils#resolveSafePath} 归一化边界校验，防止目录穿越。
 * </p>
 */
@Service
public class LocalFileStorageServiceImpl implements FileStorageService {

    private static final DateTimeFormatter DATE_DIR_FMT = DateTimeFormatter.ofPattern("yyyy/MM/dd");
    private final Path rootDir;

    public LocalFileStorageServiceImpl(TpcmProperties properties) {
        this.rootDir = Paths.get(properties.getFile().getUploadDir()).toAbsolutePath().normalize();
        try {
            Files.createDirectories(this.rootDir);
        } catch (IOException e) {
            throw new IllegalStateException("初始化本地文件上传根目录失败: " + this.rootDir, e);
        }
    }

    @Override
    public StoredFileMeta store(MultipartFile file, Set<String> customAllowedExts) {
        if (file == null || file.isEmpty()) {
            throw new BizException("上传文件不能为空");
        }
        String originalName = FileSafeUtils.sanitizeDisplayFilename(file.getOriginalFilename());
        String ext = FileUtils.getExtensionLower(originalName);

        try (BufferedInputStream bis = new BufferedInputStream(file.getInputStream())) {
            bis.mark(1024);
            byte[] headerBytes = FileSafeUtils.readHeaderBytes(bis, 512);
            bis.reset();

            // 校验白名单后缀与二进制文件魔数头
            FileSafeUtils.verifyExtensionAndMagic(originalName, headerBytes, customAllowedExts);

            String dateSubDir = LocalDate.now().format(DATE_DIR_FMT);
            String safeFileName = UUID.randomUUID().toString().replace("-", "") + "." + ext;
            String relativePath = dateSubDir + "/" + safeFileName;

            Path targetPath = FileSafeUtils.resolveSafePath(rootDir, relativePath);
            Files.createDirectories(targetPath.getParent());
            Files.copy(bis, targetPath, StandardCopyOption.REPLACE_EXISTING);

            String sm3;
            try (InputStream checkIn = Files.newInputStream(targetPath)) {
                sm3 = DigestUtils.sm3StreamHex(checkIn);
            }
            long size = Files.size(targetPath);
            return new StoredFileMeta(
                    relativePath, originalName, size, FileUtils.formatReadableSize(size), sm3);
        } catch (BizException ex) {
            throw ex;
        } catch (IOException e) {
            throw new BizException("保存上传文件失败: " + e.getMessage());
        }
    }

    @Override
    public InputStream openReadStream(String relativePath) {
        Path safeTarget = FileSafeUtils.resolveSafePath(rootDir, relativePath);
        if (!Files.exists(safeTarget) || !Files.isRegularFile(safeTarget)) {
            throw new BizException("请求下载的文件不存在或已被移除");
        }
        try {
            return Files.newInputStream(safeTarget);
        } catch (IOException e) {
            throw new BizException("打开文件流失败: " + e.getMessage());
        }
    }

    @Override
    public boolean delete(String relativePath) {
        Path safeTarget = FileSafeUtils.resolveSafePath(rootDir, relativePath);
        if (safeTarget.equals(rootDir) || !Files.isRegularFile(safeTarget)) {
            return false;
        }
        try {
            return Files.deleteIfExists(safeTarget);
        } catch (IOException e) {
            return false;
        }
    }
}
