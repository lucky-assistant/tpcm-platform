package com.acjs.tpcm.framework.file;

import org.springframework.web.multipart.MultipartFile;

import java.io.InputStream;
import java.util.Set;

/**
 * 通用文件安全上传存储抽象接口（默认本地磁盘存储，未来切换 OSS / MinIO 仅需新增实现类，业务代码零改动）
 */
public interface FileStorageService {

    /**
     * 上传结果元数据
     *
     * @param relativePath     存储在根目录下的安全相对路径（如 2026/11/29/a8f9...png）
     * @param originalFilename 净化后的原始展示文件名
     * @param sizeBytes        字节大小
     * @param readableSize     人性化可读大小（如 1.25 MB）
     * @param sm3Digest        文件内容的国密 SM3 完整性摘要
     */
    record StoredFileMeta(
            String relativePath,
            String originalFilename,
            long sizeBytes,
            String readableSize,
            String sm3Digest
    ) {
    }

    /**
     * 安全校验并保存上传文件（校验扩展名白名单 + 文件头魔数 + 随机重命名落盘）
     */
    StoredFileMeta store(MultipartFile file, Set<String> customAllowedExts);

    /**
     * 按安全相对路径打开文件读取流（内部强制校验防 ../ 目录穿越）
     */
    InputStream openReadStream(String relativePath);

    /**
     * 安全删除指定相对路径文件
     */
    boolean delete(String relativePath);
}
