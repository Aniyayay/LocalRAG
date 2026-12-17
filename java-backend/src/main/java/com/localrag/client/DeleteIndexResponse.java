package com.localrag.client;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * Python DELETE /internal/index/documents/{id} 响应的最小视图（幂等删除）。
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record DeleteIndexResponse(Boolean deleted) {
}
