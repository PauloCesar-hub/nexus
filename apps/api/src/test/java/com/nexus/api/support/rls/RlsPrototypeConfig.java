package com.nexus.api.support.rls;

import javax.sql.DataSource;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** PROTOTYPE (threat model R1): found by the component scan in tests, off unless -Dnexus.test.rls=true. */
@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(name = "nexus.test.rls", havingValue = "true")
class RlsPrototypeConfig {

    @Bean
    static BeanPostProcessor tenantSettingDataSource() {
        return new BeanPostProcessor() {
            @Override
            public Object postProcessAfterInitialization(Object bean, String name) {
                return bean instanceof DataSource dataSource && !(bean instanceof TenantSettingDataSource)
                        ? new TenantSettingDataSource(dataSource) : bean;
            }
        };
    }
}
