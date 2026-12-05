package dev.codesgy.mundansok.config;

import dev.codesgy.mundansok.api.VerifiedEmailInterceptor;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration
public class WebConfig implements WebMvcConfigurer {

    private final VerifiedEmailInterceptor verifiedEmail;

    public WebConfig(VerifiedEmailInterceptor verifiedEmail) {
        this.verifiedEmail = verifiedEmail;
    }

    /** 도메인 등록 · 인증 · 목록 · 점검 요청은 이메일 확인을 마친 회원만 (ADR 0007) */
    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(verifiedEmail).addPathPatterns("/api/domains", "/api/domains/**");
    }
}
