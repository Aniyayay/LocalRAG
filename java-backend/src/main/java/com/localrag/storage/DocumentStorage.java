package com.localrag.storage;

import com.localrag.config.DocumentStorageProperties;
import com.localrag.service.exception.DocumentPayloadTooLargeException;
import com.localrag.service.exception.DocumentValidationException;
import com.localrag.service.exception.FileStorageException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;

/**
 * 本地文档文件存储。
 *
 * <p>文件按 "文档 ID/原始文件名" 存放在可配置目录下；文件路径保存在
 * documents.file_path（相对路径），API 不向客户端暴露绝对路径。</p>
 */
@Component
public class DocumentStorage {

    private static final Logger log = LoggerFactory.getLogger(DocumentStorage.class);

    private final Path baseDir;
    private final long maxFileSizeBytes;

    public DocumentStorage(DocumentStorageProperties properties) {
        this.baseDir = Path.of(properties.storagePath()).toAbsolutePath().normalize();
        this.maxFileSizeBytes = properties.maxFileSizeBytes();
        try {
            Files.createDirectories(baseDir);
        } catch (IOException e) {
            throw new FileStorageException("无法创建文档存储目录: " + e.getMessage(), e);
        }
    }

    public Path baseDir() {
        return baseDir;
    }

    /**
     * 保存上传文件，返回相对路径（相对存储根目录）与绝对路径。
     */
    public StoredFile save(String originalName, byte[] content, String documentId) {
        if (content == null || content.length == 0) {
            throw new DocumentValidationException("文件内容不能为空");
        }
        if (content.length > maxFileSizeBytes) {
            throw new DocumentPayloadTooLargeException(
                    "文件超过大小限制（最大 " + maxFileSizeBytes + " 字节）");
        }
        String safeName = sanitizeFileName(originalName);
        Path directory = baseDir.resolve(documentId);
        Path target = directory.resolve(safeName).normalize();
        if (!target.startsWith(baseDir)) {
            throw new DocumentValidationException("文件名不合法");
        }
        try {
            Files.createDirectories(directory);
            Files.write(target, content, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
        } catch (IOException e) {
            throw new FileStorageException("保存文档文件失败: " + e.getMessage(), e);
        }
        String relativePath = documentId + "/" + safeName;
        return new StoredFile(relativePath, target);
    }

    /**
     * 删除相对路径对应的文件；文件不存在视为已清理，返回 true。
     */
    public boolean delete(String relativePath) {
        if (relativePath == null || relativePath.isBlank()) {
            return true;
        }
        try {
            Path target = baseDir.resolve(relativePath).normalize();
            if (!target.startsWith(baseDir)) {
                log.warn("拒绝删除存储目录之外的文件: {}", relativePath);
                return false;
            }
            return Files.deleteIfExists(target);
        } catch (IOException e) {
            log.warn("删除文档文件失败: {} ({})", relativePath, e.getMessage());
            return false;
        }
    }

    /**
     * 供测试断言使用的文件是否存在。
     */
    public boolean existsByRelativePath(String relativePath) {
        return relativePath != null && Files.exists(baseDir.resolve(relativePath).normalize());
    }

    private static String sanitizeFileName(String originalName) {
        if (originalName == null || originalName.isBlank()) {
            throw new DocumentValidationException("文件名不能为空");
        }
        String fileName = Path.of(originalName).getFileName().toString();
        if (fileName.isBlank() || ".".equals(fileName) || "..".equals(fileName)) {
            throw new DocumentValidationException("文件名不合法");
        }
        return fileName;
    }

    /**
     * 保存结果：相对路径（入库存 file_path）与绝对路径（供内部调用）。
     */
    public record StoredFile(String relativePath, Path absolutePath) {
    }
}
