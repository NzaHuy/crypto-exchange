package com.cryptoexchange.wallet.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.transaction.support.TransactionTemplate;

/** Transaction configuration providing isolated per-attempt transaction templates. */
@Configuration(proxyBeanMethods = false)
public class TransactionConfig {

    /**
     * Provides a {@link TransactionOperations} template configured with {@code
     * PROPAGATION_REQUIRES_NEW} so each optimistic-locking retry attempt runs in an independent,
     * short-lived transaction.
     */
    @Bean
    public TransactionOperations reservationTransactionOperations(
            PlatformTransactionManager transactionManager) {
        TransactionTemplate template = new TransactionTemplate(transactionManager);
        template.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        return template;
    }
}
