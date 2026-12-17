"""内部 AI 服务：监听配置与路由边界测试。"""

from __future__ import annotations

import inspect
import unittest

from backend.internal_api.app import (
    DEFAULT_HOST,
    DEFAULT_PORT,
    app,
    create_app,
    run,
)


class ListenConfigTest(unittest.TestCase):
    """服务只监听本机回环地址，且默认端口固定为 8001。"""

    def test_default_host_is_loopback(self) -> None:
        self.assertEqual(DEFAULT_HOST, "127.0.0.1")
        self.assertNotEqual(DEFAULT_HOST, "0.0.0.0")

    def test_default_port(self) -> None:
        self.assertEqual(DEFAULT_PORT, 8001)

    def test_run_defaults(self) -> None:
        signature = inspect.signature(run)
        self.assertEqual(signature.parameters["host"].default, "127.0.0.1")
        self.assertEqual(signature.parameters["port"].default, 8001)


class RouteBoundaryTest(unittest.TestCase):
    """本阶段只暴露 /internal/health，不提供面向浏览器的 /api/* 公开接口。"""

    def _route_paths(self, application) -> set[str]:
        return {getattr(route, "path", "") for route in application.routes}

    def test_internal_health_route_exists(self) -> None:
        self.assertIn("/internal/health", self._route_paths(app))

    def test_no_public_api_routes(self) -> None:
        paths = self._route_paths(app)
        for banned in ("/api/health", "/api/documents", "/api/ask", "/health"):
            self.assertNotIn(banned, paths)

    def test_factory_returns_fresh_app_with_service(self) -> None:
        created = create_app()
        self.assertEqual(created.title, "localrag-internal-ai")
        self.assertIsNotNone(created.state.service)
        self.assertIsNot(created.state.service, app.state.service)


if __name__ == "__main__":
    unittest.main()
