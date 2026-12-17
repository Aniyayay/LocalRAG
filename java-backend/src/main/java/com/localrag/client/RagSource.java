package com.localrag.client;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * Python 问答响应中的一条来源记录（对应 Chunk 元数据）。
 *
 * <p>字段名与 Python 侧 snake_case 一一映射。可空性严格按 PHASE 4.1-A S1 冻结契约：</p>
 * <ul>
 *   <li>{@code chunkId / sourceFile / sourceType} 为契约内必填（Python 侧始终提供）；</li>
 *   <li>{@code documentId / pageNumber / chunkIndex / startOffset / endOffset / score / snippet}
 *       允许为 {@code null}——PHASE 4.2 之前 Python 的 {@code SourceCitation} 尚未提供
 *       部分字段；</li>
 *   <li><b>禁止</b>用基本类型 {@code int}/{@code double}：缺失字段必须保持 {@code null}，
 *       不能被反序列化成 {@code 0}，否则会向用户呈现"来源定位完整"的虚假信息；</li>
 *   <li>不使用默认值、不使用自定义反序列化器，缺失即 {@code null}。</li>
 * </ul>
 *
 * @param chunkId     Chunk 唯一 ID（格式 {@code <document_id>:<5 位序号>}）
 * @param documentId  所属文档 ID（可能为 null）
 * @param sourceFile  来源文件名
 * @param sourceType  来源类型（pdf/docx/txt）
 * @param pageNumber  页码（可能为 null）
 * @param chunkIndex  文档内 Chunk 序号（可能为 null）
 * @param startOffset 全局字符起始偏移（可能为 null）
 * @param endOffset   全局字符结束偏移（可能为 null）
 * @param score       RRF 融合分（可能为 null；<b>仅诊断用途，不可解释为答案置信度</b>）
 * @param snippet     来源文本预览（可能为 null）
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record RagSource(
        @JsonProperty("chunk_id") String chunkId,
        @JsonProperty("document_id") String documentId,
        @JsonProperty("source_file") String sourceFile,
        @JsonProperty("source_type") String sourceType,
        @JsonProperty("page_number") Integer pageNumber,
        @JsonProperty("chunk_index") Integer chunkIndex,
        @JsonProperty("start_offset") Integer startOffset,
        @JsonProperty("end_offset") Integer endOffset,
        @JsonProperty("score") Double score,
        @JsonProperty("snippet") String snippet
) {
}
