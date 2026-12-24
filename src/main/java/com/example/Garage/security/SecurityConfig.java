package com.example.Garage.security;

import jakarta.servlet.DispatcherType;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.config.annotation.authentication.configuration.AuthenticationConfiguration;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;

@Configuration
@RequiredArgsConstructor
@EnableMethodSecurity
public class SecurityConfig {

    private final JwtFilter jwtFilter;
    private final com.example.Garage.ratelimit.RateLimitFilter rateLimitFilter;

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
        http
                .csrf().disable()
                .authorizeHttpRequests()
                // the live-update stream (SseEmitter) writes events on ASYNC dispatches after the
                // original, already-authorised request; re-checking them would fail without a token
                .dispatcherTypeMatchers(DispatcherType.ASYNC).permitAll()
                .requestMatchers("/auth/**", "/", "/h2-console/**",
                        "/index.html", "/favicon.ico", "/css/**", "/js/**", "/assets/**").permitAll()
                .anyRequest().authenticated()
                .and()
                .sessionManagement().sessionCreationPolicy(SessionCreationPolicy.STATELESS)
                .and()
                // Missing/expired/invalid JWT -> 401 (not Spring's default 403), so the SPA's
                // api.js can recognise an expired session and send the user back to login.
                .exceptionHandling().authenticationEntryPoint((request, response, ex) -> {
                    response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
                    response.setContentType("application/json");
                    Object reason = request.getAttribute(JwtFilter.AUTH_ERROR_ATTRIBUTE);
                    String message = reason != null ? reason.toString() : "Authentication required";
                    response.getWriter().write("{\"error\":\"" + message.replace("\"", "'") + "\"}");
                });

        http.addFilterBefore(jwtFilter, UsernamePasswordAuthenticationFilter.class);
        // after the JWT is read, so signed-in callers are limited per account rather than per IP
        http.addFilterAfter(rateLimitFilter, JwtFilter.class);

        // for H2 console
        http.headers().frameOptions().disable();

        return http.build();
    }

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    @Bean
    public AuthenticationManager authenticationManager(AuthenticationConfiguration config) throws Exception {
        return config.getAuthenticationManager();
    }
}
