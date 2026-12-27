package com.cryptoexchange.trading.config;

import com.cryptoexchange.trading.security.Http401AuthenticationEntryPoint;
import com.cryptoexchange.trading.security.Http403AccessDeniedHandler;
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
    private final Http403AccessDeniedHandler accessDeniedHandler;

    public SecurityConfig(
            Http401AuthenticationEntryPoint authenticationEntryPoint,
            Http403AccessDeniedHandler accessDeniedHandler) {
        this.authenticationEntryPoint = authenticationEntryPoint;
        this.accessDeniedHandler = accessDeniedHandler;
    }

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
        http.csrf(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable)
                .sessionManagement(
                        session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .exceptionHandling(
                        exception ->
                                exception
                                        .authenticationEntryPoint(authenticationEntryPoint)
                                        .accessDeniedHandler(accessDeniedHandler))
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
                                                SecurityConstants.PUBLIC_PATH_PATTERNS.toArray(
                                                        String[]::new))
                                        .permitAll()
                                        .anyRequest()
                                        .authenticated());
        return http.build();
    }
}
