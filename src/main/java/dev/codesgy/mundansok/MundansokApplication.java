package dev.codesgy.mundansok;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.boot.security.autoconfigure.UserDetailsServiceAutoConfiguration;

/** 로그인은 회원 테이블 + api.AuthController로 한다. Spring Boot가 만드는 기본 사용자(user/임의 비밀번호)는 쓰지 않으니 끈다 */
@SpringBootApplication(exclude = UserDetailsServiceAutoConfiguration.class)
@ConfigurationPropertiesScan
public class MundansokApplication {

    public static void main(String[] args) {
        SpringApplication.run(MundansokApplication.class, args);
    }
}
