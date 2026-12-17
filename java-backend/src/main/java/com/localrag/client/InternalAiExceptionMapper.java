package com.localrag.client;

import com.localrag.client.exception.InternalAiConnectTimeoutException;
import com.localrag.client.exception.InternalAiConnectionException;
import com.localrag.client.exception.InternalAiException;
import com.localrag.client.exception.InternalAiReadTimeoutException;

import java.net.ConnectException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.net.http.HttpConnectTimeoutException;
import java.net.http.HttpTimeoutException;
import java.util.ArrayList;
import java.util.List;

/**
 * 把 Spring RestClient / JDK HttpClient 抛出的底层异常映射为内部 AI 服务的
 * 明确异常类型，便于上层区分"连接失败"与"读取超时"等不同故障。
 *
 * <p>注：JDK HttpClient 在连接被拒绝时抛出的异常链为
 * {@code ConnectException(null) -> ConnectException -> ClosedChannelException}，
 * 因此这里扫描整条异常链而不是只看最深根因。</p>
 */
public final class InternalAiExceptionMapper {

    private static final int MAX_SUMMARY_LENGTH = 200;

    private InternalAiExceptionMapper() {
    }

    public static InternalAiException map(Throwable throwable) {
        List<Throwable> chain = causeChain(throwable);
        String summary = summarize(chain);

        for (Throwable cause : chain) {
            if (cause instanceof HttpConnectTimeoutException) {
                return new InternalAiConnectTimeoutException("连接内部 AI 服务超时（" + summary + "）", throwable);
            }
        }
        for (Throwable cause : chain) {
            if (cause instanceof HttpTimeoutException) {
                String message = cause.getMessage() == null ? "" : cause.getMessage().toLowerCase();
                if (message.contains("connect")) {
                    return new InternalAiConnectTimeoutException("连接内部 AI 服务超时（" + summary + "）", throwable);
                }
                return new InternalAiReadTimeoutException("读取内部 AI 服务响应超时（" + summary + "）", throwable);
            }
        }
        for (Throwable cause : chain) {
            if (cause instanceof SocketTimeoutException) {
                return new InternalAiReadTimeoutException("读取内部 AI 服务响应超时（" + summary + "）", throwable);
            }
        }
        for (Throwable cause : chain) {
            if (cause instanceof ConnectException) {
                return new InternalAiConnectionException("无法连接内部 AI 服务，连接被拒绝或不可达（" + summary + "）", throwable);
            }
        }
        for (Throwable cause : chain) {
            if (cause instanceof UnknownHostException) {
                return new InternalAiConnectionException("无法解析内部 AI 服务主机地址（" + summary + "）", throwable);
            }
        }

        String combinedMessages = combinedMessages(chain);
        if (combinedMessages.contains("connection refused") || combinedMessages.contains("refused")) {
            return new InternalAiConnectionException("无法连接内部 AI 服务，连接被拒绝或不可达（" + summary + "）", throwable);
        }
        if (combinedMessages.contains("connect timed out")) {
            return new InternalAiConnectTimeoutException("连接内部 AI 服务超时（" + summary + "）", throwable);
        }
        if (combinedMessages.contains("timed out") || combinedMessages.contains("timeout")) {
            return new InternalAiReadTimeoutException("读取内部 AI 服务响应超时（" + summary + "）", throwable);
        }
        return new InternalAiConnectionException("内部 AI 服务通信失败（" + summary + "）", throwable);
    }

    private static List<Throwable> causeChain(Throwable throwable) {
        List<Throwable> chain = new ArrayList<>();
        Throwable current = throwable;
        while (current != null && !chain.contains(current)) {
            chain.add(current);
            current = current.getCause();
        }
        return chain;
    }

    /** 各层异常的类名摘要（不含原始消息，避免把内部细节/地址暴露给浏览器）。 */
    private static String summarize(List<Throwable> chain) {
        List<String> parts = new ArrayList<>();
        for (Throwable cause : chain) {
            parts.add(cause.getClass().getSimpleName());
        }
        String joined = String.join(" <- ", parts);
        if (joined.length() <= MAX_SUMMARY_LENGTH) {
            return joined;
        }
        return joined.substring(0, MAX_SUMMARY_LENGTH) + "...";
    }

    /** 用于故障分类判断的内部消息拼接（不会直接返回给调用方）。 */
    private static String combinedMessages(List<Throwable> chain) {
        StringBuilder builder = new StringBuilder();
        for (Throwable cause : chain) {
            String message = cause.getMessage();
            if (message != null && !message.isBlank()) {
                builder.append(message.toLowerCase()).append(" | ");
            }
        }
        return builder.toString();
    }
}
