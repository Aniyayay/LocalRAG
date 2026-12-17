package com.localrag.service.exception;

/**
 * 索引重建数据不合法（数据库中的文档/Chunk 数据无法无损转换为 rebuild 请求）。
 *
 * <p>用于表达"数据本身有问题"而不是"通信失败"：例如 embedding BLOB 为空、
 * 长度不是 2048 字节、chunk_id 与 document_id 前缀不匹配、metadata 不是合法
 * JSON 对象、chunk_id 在请求内重复等。上层（启动恢复器）应据此把相关文档
 * 标记为降级并记录原因，而不是静默跳过或修正数据。</p>
 */
public class IndexRebuildDataException extends RuntimeException {

    public IndexRebuildDataException(String message) {
        super(message);
    }

    public IndexRebuildDataException(String message, Throwable cause) {
        super(message, cause);
    }
}
