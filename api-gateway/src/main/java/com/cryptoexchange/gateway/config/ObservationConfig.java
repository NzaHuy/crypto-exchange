package com.cryptoexchange.gateway.config;

import io.micrometer.common.KeyValue;
import io.micrometer.observation.ObservationPredicate;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Configuration for filtering telemetry observations. */
@Configuration(proxyBeanMethods = false)
public class ObservationConfig {

    @Bean
    public ObservationPredicate actuatorObservationPredicate() {
        return (name, context) -> {
            for (KeyValue keyValue : context.getLowCardinalityKeyValues()) {
                if ("uri".equals(keyValue.getKey())) {
                    String value = keyValue.getValue();
                    if (value != null
                            && (value.startsWith("/actuator/health")
                                    || value.startsWith("/actuator/prometheus"))) {
                        return false;
                    }
                }
            }
            return true;
        };
    }
}
