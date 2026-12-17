package com.localrag.model;

/**
 * documents.status 的取值常量。
 *
 * <p>状态模型（PHASE 3-C-4-1 修订设计）：
 * PENDING（已接收、处理中）→ READY（业务数据已入库）/ FAILED（处理失败）；
 * READY → DELETING（删除中）→ 行删除。ACTIVE 为 PHASE 3-C-2 遗留取值，保留兼容。</p>
 */
public final class DocumentStatus {

    public static final String PENDING = "PENDING";
    public static final String READY = "READY";
    public static final String ACTIVE = "ACTIVE";
    public static final String FAILED = "FAILED";
    public static final String DELETING = "DELETING";

    private DocumentStatus() {
    }
}
