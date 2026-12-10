package dev.codesgy.mundansok.member;

import dev.codesgy.mundansok.common.ApiException;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Set;
import org.springframework.http.HttpStatus;

/**
 * 비밀번호 정책. NIST SP 800-63B를 따라 조합 규칙(대문자 · 특수문자 강제) 대신 길이와 흔한 비밀번호 차단을 본다.
 * - 10자 이상 64자 이하
 * - UTF-8로 72바이트 이하: BCrypt는 72바이트 뒤를 읽지 않는다. 잘린 채 저장되지 않게 아예 받지 않는다
 * - 이메일과 같지 않을 것, 한 글자 반복이 아닐 것, 흔한 비밀번호 목록에 없을 것
 */
public final class PasswordPolicy {

    static final int MIN_LENGTH = 10;
    static final int MAX_LENGTH = 64;
    static final int MAX_BYTES = 72;

    /** 유출 목록 상위에 자주 나오는 10자 이상 비밀번호 일부. 전체 유출 목록 대조(k-익명성 API 등)는 다음 작업 */
    private static final Set<String> COMMON = Set.of(
            "1234567890", "0123456789", "12345678910", "1234567890a", "a123456789", "qwertyuiop", "qwerty1234",
            "1q2w3e4r5t", "1qaz2wsx3edc", "password12", "password123", "password1234", "passw0rd12", "iloveyou12",
            "asdfghjkl1", "zxcvbnm123", "abcd123456", "abc1234567", "1111111111", "0000000000", "qwer1234!!",
            "admin12345", "welcome123", "letmein123", "mundansok1", "mundansok123");

    private PasswordPolicy() {}

    public static void check(String password, String email) {
        if (password == null || password.length() < MIN_LENGTH) {
            throw weak("비밀번호는 " + MIN_LENGTH + "자 이상이어야 해요");
        }
        if (password.length() > MAX_LENGTH || password.getBytes(StandardCharsets.UTF_8).length > MAX_BYTES) {
            throw weak("비밀번호가 너무 길어요 (" + MAX_LENGTH + "자 이하, 한글은 24자 이하)");
        }
        String lower = password.toLowerCase(Locale.ROOT);
        if (lower.equals(email) || lower.equals(email.substring(0, email.indexOf('@')))) {
            throw weak("이메일과 다른 비밀번호를 써 주세요");
        }
        if (password.chars().distinct().count() == 1 || COMMON.contains(lower)) {
            throw weak("너무 흔한 비밀번호예요. 다른 비밀번호를 써 주세요");
        }
    }

    private static ApiException weak(String message) {
        return new ApiException(HttpStatus.BAD_REQUEST, "WEAK_PASSWORD", message);
    }
}
