package com.cryptoexchange.auth.config;

import com.cryptoexchange.auth.security.Http401AuthenticationEntryPoint;
import com.cryptoexchange.auth.security.Http403AccessDeniedHandler;
import com.cryptoexchange.auth.security.InternalAuthenticationFilter;
import com.cryptoexchange.auth.security.JwtTokenProvider;
import com.cryptoexchange.auth.security.SecurityConstants;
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

    private final JwtTokenProvider jwtTokenProvider;
    private final Http401AuthenticationEntryPoint authenticationEntryPoint;
    private final Http403AccessDeniedHandler accessDeniedHandler;

    public SecurityConfig(
            JwtTokenProvider jwtTokenProvider,
            Http401AuthenticationEntryPoint authenticationEntryPoint,
            Http403AccessDeniedHandler accessDeniedHandler) {
        this.jwtTokenProvider = jwtTokenProvider;
        this.authenticationEntryPoint = authenticationEntryPoint;
        this.accessDeniedHandler = accessDeniedHandler;
    }

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder(BCRYPT_COST_FACTOR);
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
                        new InternalAuthenticationFilter(
                                jwtTokenProvider, authenticationEntryPoint),
                        UsernamePasswordAuthenticationFilter.class)
                .authorizeHttpRequests(
                        auth ->
                                auth.requestMatchers(
                                                SecurityConstants.PUBLIC_MATCHERS.toArray(
                                                        String[]::new))
                                        .permitAll()
                                        .anyRequest()
                                        .authenticated());
        return http.build();
    }
}
