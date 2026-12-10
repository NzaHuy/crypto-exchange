package com.cryptoexchange.trading.config;

import com.cryptoexchange.trading.security.Http401AuthenticationEntryPoint;
import com.cryptoexchange.trading.security.InternalAuthenticationFilter;
import com.cryptoexchange.trading.security.SecurityConstants;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;

/**
 * Spring Security configuration establishing stateless sessions, perimeter identity filter
 * integration, and RFC 7807 401 exception translation.
 */
@Configuration(proxyBeanMethods = false)
public class SecurityConfig {

    private final Http401AuthenticationEntryPoint authenticationEntryPoint;

    public SecurityConfig(Http401AuthenticationEntryPoint authenticationEntryPoint) {
        this.authenticationEntryPoint = authenticationEntryPoint;
    }

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
        http.csrf(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable)
                .sessionManagement(
                        session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .exceptionHandling(
                        exception -> exception.authenticationEntryPoint(authenticationEntryPoint))
                .addFilterBefore(
                        new InternalAuthenticationFilter(authenticationEntryPoint),
                        UsernamePasswordAuthenticationFilter.class)
                .authorizeHttpRequests(
                        auth ->
                                auth.requestMatchers(
                                                SecurityConstants.PUBLIC_EXACT_PATHS.toArray(
                                                        String[]::new))
                                        .permitAll()
                                        .requestMatchers(
                                                "/pairs/**",
                                                "/api/v1/trading/pairs/**",
                                                "/actuator/**")
                                        .permitAll()
                                        .anyRequest()
                                        .authenticated());
        return http.build();
    }
}
