package com.learninge.server.common.notify;

import java.util.Locale;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Tin cho nhóm dev (tiền tố {@code learninge.notify}). Không đặt URL nào thì không gửi gì.
 *
 * @param alertUrl           {@code ALERT_WEBHOOK_URL}: lỗi, bảo mật
 * @param notifyUrl          {@code NOTIFY_WEBHOOK_URL}: bản tin, đăng ký, nội dung; trống thì dùng {@code alertUrl}
 * @param label              chữ sau "LearningE" ở đầu mỗi tin, mặc định là {@code APP_ENV}
 * @param signups            {@code NOTIFY_SIGNUPS=on}: báo tài khoản mới (gộp 30 phút), chỉ bật khi UAT, demo; giá trị
 *                           lạ coi như tắt, không làm hỏng khởi động
 * @param loginFailures      sai mật khẩu quá số này trong 10 phút (cả hệ thống) thì báo
 * @param adminLoginFailures đăng nhập trang admin sai quá số này trong 10 phút thì báo
 */
@ConfigurationProperties("learninge.notify")
public record NotifyProperties(
        String alertUrl,
        String notifyUrl,
        String label,
        @DefaultValue("off") String signups,
        @DefaultValue("20") int loginFailures,
        @DefaultValue("10") int adminLoginFailures) {

    public boolean signupsOn() {
        return signups != null && switch (signups.strip().toLowerCase(Locale.ROOT)) {
            case "on", "true", "yes", "1" -> true;
            default -> false;
        };
    }
}
