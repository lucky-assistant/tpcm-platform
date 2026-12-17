package com.acjs.tpcm.system.controller;

import com.acjs.tpcm.common.model.ApiResult;
import com.acjs.tpcm.framework.audit.AuditLog;
import com.acjs.tpcm.framework.file.FileStorageService;
import com.acjs.tpcm.framework.file.FileStorageService.StoredFileMeta;
import com.acjs.tpcm.framework.file.WebFileDownloadUtils;
import com.acjs.tpcm.framework.security.annotation.AnonymousAccess;
import com.acjs.tpcm.framework.web.annotation.RateLimit;
import com.acjs.tpcm.framework.web.aspect.IdempotentAspect;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.Map;

/**
 * 公共基础设施接口控制器（健康存活探针、一次性幂等令牌签发与通用安全文件上传下载）
 */
@RestController
public class CommonInfraController {

    private final IdempotentAspect idempotentAspect;
    private final FileStorageService fileStorageService;

    public CommonInfraController(IdempotentAspect idempotentAspect, FileStorageService fileStorageService) {
        this.idempotentAspect = idempotentAspect;
        this.fileStorageService = fileStorageService;
    }

    @AnonymousAccess
    @GetMapping("/health/ping")
    public ApiResult<Map<String, Object>> ping() {
        return ApiResult.ok(Map.of(
                "status", "UP",
                "engine", "tpcm-platform",
                "ts", System.currentTimeMillis()));
    }

    @GetMapping("/common/idempotent-token")
    public ApiResult<String> issueIdempotentToken() {
        return ApiResult.ok(idempotentAspect.issueIdempotentToken());
    }

    @PreAuthorize("@perm.has('sys:config:update')")
    @RateLimit(limitType = RateLimit.LimitType.USER, maxRequests = 20, windowSeconds = 60)
    @AuditLog(module = "公共文件上传", action = "CREATE")
    @PostMapping("/common/file/upload")
    public ApiResult<StoredFileMeta> uploadFile(@RequestParam("file") MultipartFile file) {
        return ApiResult.ok(fileStorageService.store(file, null));
    }

    /**
     * 通用文件下载示例端点（实际业务落地时建议结合业务单据表做数据归属越权校验，严禁直接暴露未鉴权任意路径下载）
     */
    @PreAuthorize("@perm.has('sys:config:view')")
    @GetMapping("/common/file/download")
    public void downloadFile(
            @RequestParam("path") String path,
            @RequestParam(value = "name", required = false) String alias,
            HttpServletResponse response) throws IOException {
        String label = (alias != null && !alias.isBlank()) ? alias : path.substring(path.lastIndexOf('/') + 1);
        WebFileDownloadUtils.writeStream(response, fileStorageService.openReadStream(path), label);
    }
}
