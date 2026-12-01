package com.learninge.server.admin;

import com.learninge.server.common.ops.ServiceLauncher;

import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.context.annotation.Import;

/**
 * Trang admin nội dung học (cổng 8090, sau Caddy). Lưu = mở PR vào repo, không ghi thẳng MongoDB.
 */
@SpringBootConfiguration
@EnableAutoConfiguration
@Import(AdminConfig.class)
public class AdminApplication {
    public static final String NAME = "admin";

    public static void main(String[] args) {
        ServiceLauncher.main(AdminApplication.class, NAME, args);
    }
}
