package com.learninge.server.admin;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Cấu hình trang admin (tiền tố {@code learninge.admin}).
 *
 * @param repo        {@code chủ/tên} của repo chứa {@code content-data/}
 * @param githubToken token fine-grained: chỉ repo này, quyền Contents và Pull requests
 * @param githubApi   địa chỉ API GitHub; test trỏ sang máy giả
 * @param proxyToken  khóa Caddy gửi kèm; thiếu hoặc sai thì từ chối. Cũng là gốc của khóa ký cookie đăng nhập
 * @param usersFile   tệp {@code tên băm-bcrypt}, mỗi dòng một người (deploy/admin-user.sh tạo)
 * @param revision    commit server đang chạy, để biết nội dung đã lên app chưa; rỗng là không biết
 * @param baseBranch  nhánh nhận PR
 * @param branch      nhánh dồn mọi lần lưu của trang admin
 */
@ConfigurationProperties("learninge.admin")
public record AdminProperties(
        String repo,
        String githubToken,
        String githubApi,
        String proxyToken,
        String usersFile,
        String revision,
        String baseBranch,
        String branch) {

    public AdminProperties {
        require(repo, "LEARNINGE_ADMIN_REPO");
        require(githubToken, "LEARNINGE_ADMIN_GITHUB_TOKEN");
        require(proxyToken, "LEARNINGE_ADMIN_PROXY_TOKEN");
        if (proxyToken.length() < 32) {
            throw new IllegalArgumentException("LEARNINGE_ADMIN_PROXY_TOKEN cần ít nhất 32 ký tự");
        }
        require(usersFile, "LEARNINGE_ADMIN_USERS_FILE");
        revision = revision == null ? "" : revision.strip();
    }

    private static void require(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("Trang admin cần " + name);
        }
    }
}
