package com.learninge.server.common.notify;

import java.time.Clock;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Bean {@link DevNotifier}; mọi dịch vụ và trang admin dùng chung.
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(NotifyProperties.class)
public class NotifyConfiguration {

    @Bean
    DevNotifier devNotifier(NotifyProperties properties, ObjectProvider<Clock> clock) {
        return new DevNotifier(properties.alertUrl(), properties.notifyUrl(), properties.label(),
                new HttpWebhookSender(), clock.getIfAvailable(Clock::systemUTC));
    }
}
