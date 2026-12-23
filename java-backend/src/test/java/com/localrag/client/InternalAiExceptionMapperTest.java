package com.localrag.client;

import com.localrag.client.exception.InternalAiConnectTimeoutException;
import com.localrag.client.exception.InternalAiConnectionException;
import com.localrag.client.exception.InternalAiException;
import com.localrag.client.exception.InternalAiReadTimeoutException;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.ResourceAccessException;

import java.io.IOException;
import java.net.ConnectException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.net.http.HttpConnectTimeoutException;
import java.net.http.HttpTimeoutException;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 底层通信异常到内部 AI 异常类型的映射测试（重点：连接失败 vs 超时）。
 */
class InternalAiExceptionMapperTest {

    @Test
    void connectRefusedMapsToConnectionException() {
        IOException cause = new ConnectException("Connection refused");
        InternalAiException mapped = InternalAiExceptionMapper.map(new ResourceAccessException("I/O error", cause));
        assertInstanceOf(InternalAiConnectionException.class, mapped);
    }

    @Test
    void unknownHostMapsToConnectionException() {
        IOException cause = new UnknownHostException("no such host");
        InternalAiException mapped = InternalAiExceptionMapper.map(new ResourceAccessException("I/O error", cause));
        assertInstanceOf(InternalAiConnectionException.class, mapped);
    }

    @Test
    void connectTimeoutMapsToConnectTimeoutException() {
        HttpConnectTimeoutException cause = new HttpConnectTimeoutException("connect timed out");
        InternalAiException mapped = InternalAiExceptionMapper.map(new ResourceAccessException("I/O error", cause));
        assertInstanceOf(InternalAiConnectTimeoutException.class, mapped);
    }

    @Test
    void httpTimeoutMapsToReadTimeoutException() {
        HttpTimeoutException cause = new HttpTimeoutException("request timed out");
        InternalAiException mapped = InternalAiExceptionMapper.map(new ResourceAccessException("I/O error", cause));
        assertInstanceOf(InternalAiReadTimeoutException.class, mapped);
    }

    @Test
    void socketTimeoutMapsToReadTimeoutException() {
        IOException cause = new SocketTimeoutException("Read timed out");
        InternalAiException mapped = InternalAiExceptionMapper.map(new ResourceAccessException("I/O error", cause));
        assertInstanceOf(InternalAiReadTimeoutException.class, mapped);
    }

    @Test
    void nestedCauseIsInspected() {
        IOException cause = new ConnectException("Connection refused");
        RuntimeException wrapper = new RuntimeException("wrapped", new IOException("outer", cause));
        InternalAiException mapped = InternalAiExceptionMapper.map(wrapper);
        assertInstanceOf(InternalAiConnectionException.class, mapped);
    }

    @Test
    void jdkStyleConnectionRefusedChainMapsToConnectionException() {
        // 模拟 JDK HttpClient 的真实异常链：ConnectException(null) -> ConnectException -> ClosedChannelException
        java.nio.channels.ClosedChannelException closed = new java.nio.channels.ClosedChannelException();
        ConnectException inner = new ConnectException(null);
        inner.initCause(closed);
        ConnectException outer = new ConnectException(null);
        outer.initCause(inner);
        InternalAiException mapped = InternalAiExceptionMapper.map(
                new ResourceAccessException("I/O error on GET request", outer));
        assertInstanceOf(InternalAiConnectionException.class, mapped);
    }

    @Test
    void messageDoesNotExposeStackTrace() {
        IOException cause = new ConnectException("Connection refused");
        InternalAiException mapped = InternalAiExceptionMapper.map(new ResourceAccessException("secret path /x", cause));
        assertTrue(mapped.getMessage().contains("内部 AI 服务"));
        assertTrue(mapped.getMessage().length() < 300);
        assertFalse(mapped.getMessage().contains("secret path /x"));
    }
}
