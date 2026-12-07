package com.learninge.server.admin;

import com.learninge.server.common.notify.DevNotifier;
import com.learninge.server.common.notify.NotifyConfiguration;
import com.learninge.server.common.notify.NotifyProperties;

import java.nio.file.Path;
import java.time.Clock;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;

/**
 * Dây nối của trang admin.
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(AdminProperties.class)
@Import(NotifyConfiguration.class)
public class AdminConfig {

    @Bean
    GitHubClient gitHubClient(AdminProperties properties) {
        return new GitHubClient(properties.githubApi(), properties.repo(), properties.githubToken());
    }

    @Bean
    ContentWorkspace contentWorkspace(GitHubClient github, AdminProperties properties) {
        return new ContentWorkspace(github, properties);
    }

    @Bean
    AdminAlerts adminAlerts(DevNotifier notifier, NotifyProperties notify) {
        return new AdminAlerts(notifier, Clock.systemUTC(), notify.adminLoginFailures());
    }

    @Bean
    AdminAuth adminAuth(AdminProperties properties, AdminAlerts alerts) {
        return new AdminAuth(Path.of(properties.usersFile()), properties.proxyToken(), Clock.systemUTC(),
                alerts::loginFailed);
    }

    @Bean
    AdminGuard adminGuard(AdminProperties properties, AdminAuth auth) {
        return new AdminGuard(properties.proxyToken(), auth);
    }

    @Bean
    AdminController adminController(ContentWorkspace workspace, AdminAuth auth, GitHubClient github,
                                    AdminProperties properties, AdminAlerts alerts) {
        return new AdminController(workspace, auth, github, properties, alerts);
    }
}
