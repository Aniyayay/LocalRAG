"""内部 AI 服务（FastAPI），仅面向本机 Spring Boot 主后端。

边界：
- 只监听 127.0.0.1，不面向浏览器，不提供 /api/* 公开接口；
- 不读写 SQLite 业务数据库，不启动/停止 Ollama；
- 复用 PHASE 2 的解析、切片、Embedding、FAISS、BM25、RRF 与 RAG Pipeline 算法，
  不修改任何既有算法实现与参数。
"""

from backend.internal_api.app import DEFAULT_HOST, DEFAULT_PORT, app, create_app, run

__all__ = [
    "app",
    "create_app",
    "run",
    "DEFAULT_HOST",
    "DEFAULT_PORT",
]
