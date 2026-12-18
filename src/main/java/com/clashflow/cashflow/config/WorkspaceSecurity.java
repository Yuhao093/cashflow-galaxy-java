package com.clashflow.cashflow.config;

import jakarta.servlet.DispatcherType;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.crypto.password.Pbkdf2PasswordEncoder;
import org.springframework.security.provisioning.InMemoryUserDetailsManager;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.csrf.HttpSessionCsrfTokenRepository;
import java.io.IOException;

/** Single local administrator. No default password; an unconfigured installation is locked. */
@Configuration
public class WorkspaceSecurity {
    static final String ROOT = "/api/v1/auth";
    @Bean Pbkdf2PasswordEncoder passwordEncoder() { return Pbkdf2PasswordEncoder.defaultsForSpringSecurity_v5_8(); }
    @Bean InMemoryUserDetailsManager users(@Value("${cashflow.auth.username:admin123}") String name,
                                           @Value("${cashflow.auth.password-hash:}") String hash) {
        var users = new InMemoryUserDetailsManager();
        if (!hash.isBlank()) {
            if (!hash.matches("[a-fA-F0-9]{96}")) throw new IllegalStateException("管理员口令校验配置格式无效");
            users.createUser(User.withUsername(name).password(hash).roles("ADMIN").build());
        }
        return users;
    }
    private static void json(HttpServletResponse response, int status, String message) throws IOException {
        response.setStatus(status); response.setContentType("application/json;charset=UTF-8");
        response.getWriter().write("{\"code\":"+(status==200?0:status)+",\"message\":\""+message+"\"}");
    }
    @Bean SecurityFilterChain workspaceChain(HttpSecurity http) throws Exception {
        http.cors(Customizer.withDefaults()).csrf(csrf -> csrf.csrfTokenRepository(new HttpSessionCsrfTokenRepository()))
            .requestCache(cache -> cache.disable())
            .authorizeHttpRequests(r -> r.dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()
                .requestMatchers(HttpMethod.GET, ROOT+"/session", "/api/v1/health").permitAll()
                .requestMatchers(HttpMethod.POST, ROOT+"/login").permitAll()
                .requestMatchers("/api/**").hasRole("ADMIN").anyRequest().permitAll())
            .exceptionHandling(e -> e.authenticationEntryPoint((req,res,ex) -> json(res,401,"请先登录"))
                .accessDeniedHandler((req,res,ex) -> json(res,403,"请求校验失效，请刷新后重试")))
            .sessionManagement(s -> s.sessionFixation(f -> f.changeSessionId()))
            .formLogin(f -> f.loginPage("/login").loginProcessingUrl(ROOT+"/login")
                .successHandler((req,res,auth) -> json(res,200,"已登录"))
                .failureHandler((req,res,ex) -> json(res,401,"账号或密码不正确")))
            .logout(l -> l.logoutUrl(ROOT+"/logout").invalidateHttpSession(true).clearAuthentication(true)
                .deleteCookies("CFGSESSION").logoutSuccessHandler((req,res,auth) -> json(res,200,"已退出")));
        return http.build();
    }
}
