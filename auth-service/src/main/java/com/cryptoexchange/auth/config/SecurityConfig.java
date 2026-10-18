package com.cryptoexchange.auth.config;

import com.cryptoexchange.auth.security.Http401AuthenticationEntryPoint;
import com.cryptoexchange.auth.security.InternalAuthenticationFilter;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;

/**
 * Spring Security configuration establishing BCrypt cost factor 12, stateless session management,
 * dual-mode internal authentication filter integration, and RFC 7807 401 exception handling.
 */
@Configuration(proxyBeanMethods = false)
public class SecurityConfig {

    private static final int BCRYPT_COST_FACTOR = 12;

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder(BCRYPT_COST_FACTOR);
    }

    @Bean
    public FilterRegistrationBean<InternalAuthenticationFilter>
            internalAuthenticationFilterRegistration(InternalAuthenticationFilter filter) {
        FilterRegistrationBean<InternalAuthenticationFilter> registration =
                new FilterRegistrationBean<>(filter);
        registration.setEnabled(false);
        return registration;
    }

    @Bean
    public SecurityFilterChain securityFilterChain(
            HttpSecurity http,
            InternalAuthenticationFilter internalAuthenticationFilter,
            Http401AuthenticationEntryPoint authenticationEntryPoint)
            throws Exception {
        http.csrf(AbstractHttpConfigurer::disable)
                .sessionManagement(
                        session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .exceptionHandling(
                        exception -> exception.authenticationEntryPoint(authenticationEntryPoint))
                .addFilterBefore(
                        internalAuthenticationFilter, UsernamePasswordAuthenticationFilter.class)
                .authorizeHttpRequests(
                        auth ->
                                auth.requestMatchers("/register", "/login", "/actuator/**")
                                        .permitAll()
                                        .anyRequest()
                                        .authenticated());
        return http.build();
    }
}
