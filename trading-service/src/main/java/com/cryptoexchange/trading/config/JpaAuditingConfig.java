package com.cryptoexchange.trading.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.data.jpa.repository.config.EnableJpaAuditing;

/** Enables Spring Data JPA auditing for automatic createdAt and updatedAt population. */
@Configuration
@EnableJpaAuditing
public class JpaAuditingConfig {}
