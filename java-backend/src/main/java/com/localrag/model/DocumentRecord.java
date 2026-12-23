package com.localrag.model;

/**
 * documents 表记录：文档元数据与处理状态。
 *
 * <p>status 目前仅约定简单状态值（见 {@link DocumentStatus}），
 * 本阶段不实现完整状态流转。</p>
 */
public record DocumentRecord(
        String id,
        String fileName,
        String fileType,
        long fileSize,
        String filePath,
        String status,
        String createdAt,
        String updatedAt,
        String errorMessage
) {
}
