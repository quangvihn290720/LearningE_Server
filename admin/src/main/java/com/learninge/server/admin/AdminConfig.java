package com.learninge.server.admin;

import java.nio.file.Path;
import java.time.Clock;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Dây nối của trang admin.
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(AdminProperties.class)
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
    AdminAuth adminAuth(AdminProperties properties) {
        return new AdminAuth(Path.of(properties.usersFile()), properties.proxyToken(), Clock.systemUTC());
    }

    @Bean
    AdminGuard adminGuard(AdminProperties properties, AdminAuth auth) {
        return new AdminGuard(properties.proxyToken(), auth);
    }

    @Bean
    AdminController adminController(ContentWorkspace workspace, AdminAuth auth, GitHubClient github,
                                    AdminProperties properties) {
        return new AdminController(workspace, auth, github, properties);
    }
}
