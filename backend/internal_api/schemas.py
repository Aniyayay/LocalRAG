"""内部 AI 服务的请求/响应数据模型（Pydantic v2）。

仅用于 FastAPI 路由层的数据契约；字段与 PHASE 2 的 Chunk 结构保持一一对应，
不引入算法层依赖，不改变 Embedding 的既定格式（Base64 传输，2048 字节小端）。

PHASE 4.2-D 起包含问答接口（`POST /internal/rag/answer`）的请求/响应模型，
字段与 `docs/PHASE-4/PHASE-4.1-A-S1-API-CONTRACT-FREEZE.md` 冻结契约一致：
请求 `question / top_k / candidate_k`；响应 `answer / refused / model / sources / retrieval`，
来源十字段、检索聚合三字段。
"""

from __future__ import annotations

from pydantic import BaseModel, ConfigDict, Field, field_validator, model_validator

# ---------- 问答参数（与 PHASE 4.1-A 冻结契约一致，不得改动） ----------

QUESTION_MAX_LENGTH = 1000
DEFAULT_TOP_K = 5
TOP_K_MIN = 1
TOP_K_MAX = 20
DEFAULT_CANDIDATE_K = 20
CANDIDATE_K_MIN = 1
CANDIDATE_K_MAX = 100


class ChunkPayload(BaseModel):
    """单条 Chunk 的上传载荷（与既有 Chunk 字段对应，另带 embedding_base64）。

    允许忽略额外字段：process 接口响应中的 chunk 自带 document_id（与请求级
    document_id 一致），Java 可直接把响应 chunk 原样回传给 upsert/rebuild。
    """

    model_config = ConfigDict(extra="ignore")

    chunk_id: str = Field(min_length=1)
    chunk_index: int = Field(ge=0)
    text: str
    source_file: str
    source_type: str
    page_number: int = Field(ge=1)
    start_offset: int = Field(ge=0)
    end_offset: int = Field(ge=0)
    metadata: dict | None = None
    embedding_base64: str = Field(min_length=1)


class IndexDocumentRequest(BaseModel):
    """单文档索引 upsert 请求：以 document_id 为单位替换索引数据。"""

    model_config = ConfigDict(extra="forbid")

    document_id: str = Field(min_length=1)
    chunks: list[ChunkPayload] = Field(default_factory=list)


class IndexRebuildRequest(BaseModel):
    """全量索引重建请求：Java 从 SQLite 导出全部 READY 文档后推送。"""

    model_config = ConfigDict(extra="forbid")

    documents: list[IndexDocumentRequest] = Field(default_factory=list)


# ---------- 问答接口（PHASE 4.2-D） ----------


class RAGAnswerRequest(BaseModel):
    """`POST /internal/rag/answer` 请求体（对应 Java `RagAnswerRequest`）。

    校验规则与 PHASE 4.1-A 冻结契约 §2 一致：

    - `question`：非空，`strip()` 后长度 1～1000（超长不截断，直接拒绝）；
    - `top_k`：默认 5，范围 1～20（严格整数，`true/false` 不合法）；
    - `candidate_k`：默认 20，范围 1～100，且必须 ≥ `top_k`；
    - 不接受契约外的额外字段。

    注意：`question` 在这里会返回 `strip()` 后的文本，与实际送进 Embedding 的文本一致
    （与 Java 侧 "校验/传输/存储同一份文本" 的决策保持一致）。Java 侧已先 strip，
    因此正常链路不会因该规范化改变内容。
    """

    model_config = ConfigDict(extra="forbid")

    question: str
    top_k: int = Field(default=DEFAULT_TOP_K, ge=TOP_K_MIN, le=TOP_K_MAX, strict=True)
    candidate_k: int = Field(
        default=DEFAULT_CANDIDATE_K, ge=CANDIDATE_K_MIN, le=CANDIDATE_K_MAX, strict=True
    )

    @field_validator("question")
    @classmethod
    def _validate_question(cls, value: str) -> str:
        stripped = value.strip()
        if not stripped:
            raise ValueError("question 不能为空")
        if len(stripped) > QUESTION_MAX_LENGTH:
            raise ValueError(f"question 不能超过 {QUESTION_MAX_LENGTH} 个字符")
        return stripped

    @model_validator(mode="after")
    def _validate_candidate_k(self) -> "RAGAnswerRequest":
        if self.candidate_k < self.top_k:
            raise ValueError("candidate_k 必须大于或等于 top_k")
        return self


class RAGSourceResponse(BaseModel):
    """问答响应中的一条来源（十个字段，全部来自同一个检索结果中的 Chunk）。

    字段与冻结契约 §4.3 一致；这里全部为必填——PHASE 4.2-B 起 Python 侧必定能提供
    真实值（Java 侧的"可空"设计是防御性容错，不要求 Python 返回 null）。
    """

    model_config = ConfigDict(extra="forbid")

    chunk_id: str
    document_id: str
    source_file: str
    source_type: str
    page_number: int
    chunk_index: int
    start_offset: int
    end_offset: int
    score: float
    snippet: str


class RAGRetrievalResponse(BaseModel):
    """检索聚合统计：只允许三个字段（契约 §4.4 / 决策 D5）。

    - `top_k` / `candidate_k`：本次请求实际使用的参数；
    - `hits`：本次检索真实返回的 `HybridSearchResult` 数量（不是来源数量的推测值）。
    """

    model_config = ConfigDict(extra="forbid")

    top_k: int
    candidate_k: int
    hits: int


class RAGAnswerResponse(BaseModel):
    """`POST /internal/rag/answer` 成功响应体（对应 Java `RagAnswerResponse`）。

    只承载对外契约字段，**不**暴露 `HybridSearchResult` / `Chunk` 等内部对象。
    `model` 取实际 LLM 客户端的模型标识（拒答时同样返回，表示"本应由该模型回答"，
    不伪造模型调用）。
    """

    model_config = ConfigDict(extra="forbid")

    answer: str
    refused: bool
    model: str
    sources: list[RAGSourceResponse]
    retrieval: RAGRetrievalResponse


# ---------- Ollama 运行时模型切换（PHASE 6-D-1） ----------

OLLAMA_MODEL_NAME_MAX_LENGTH = 200


class OllamaModelSwitchRequest(BaseModel):
    """`PUT /internal/ollama/model` 请求体。

    只承载"目标模型名"一个字段（`extra="forbid"`）：

    - `model`：非空、不含空白字符、长度上限 200；实际是否已安装由服务层
      通过 `/api/tags` 校验（**不在本层做网络判断**）；
    - **不接受** `base_url` 等地址字段：地址变更需要重启应用才生效，
      由后续 Java 配置管理负责，不在本接口范围内。
    """

    model_config = ConfigDict(extra="forbid")

    model: str

    @field_validator("model")
    @classmethod
    def _validate_model(cls, value: str) -> str:
        candidate = value.strip() if isinstance(value, str) else ""
        if not candidate:
            raise ValueError("model 不能为空")
        if any(ch.isspace() for ch in candidate):
            raise ValueError("model 不能包含空白字符")
        if len(candidate) > OLLAMA_MODEL_NAME_MAX_LENGTH:
            raise ValueError(f"model 长度不能超过 {OLLAMA_MODEL_NAME_MAX_LENGTH} 个字符")
        return candidate
