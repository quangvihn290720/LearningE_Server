package com.learninge.server.common.notify;

/**
 * Gửi một tin tới webhook. Ném lỗi khi không gửi được; {@link DevNotifier} ghi log và bỏ qua.
 */
@FunctionalInterface
public interface WebhookSender {
    void send(String url, String text) throws Exception;
}
