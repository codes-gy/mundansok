package dev.codesgy.mundansok.member;

import dev.codesgy.mundansok.common.ApiException;
import java.util.Locale;
import java.util.regex.Pattern;
import org.springframework.http.HttpStatus;

/** 가입 · 로그인에 쓰는 이메일 형식 확인과 정리 */
public final class EmailAddresses {

    /** RFC 5321 전체 길이 한도 */
    static final int MAX_LENGTH = 254;

    // 로컬 부분은 흔히 쓰는 문자만, 도메인은 점으로 나뉜 라벨 + 2자 이상 최상위 도메인
    private static final Pattern FORMAT = Pattern.compile(
            "^[a-z0-9.!#$%&'*+/=?^_`{|}~-]{1,64}@[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?(?:\\.[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?)*\\.[a-z]{2,63}$");

    private EmailAddresses() {}

    /** 앞뒤 공백을 지우고 소문자로. 형식이 틀리면 400 INVALID_EMAIL */
    public static String normalize(String input) {
        String email = input == null ? "" : input.trim().toLowerCase(Locale.ROOT);
        if (email.length() > MAX_LENGTH || !FORMAT.matcher(email).matches()
                || email.startsWith(".") || email.contains("..") || email.contains(".@")) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_EMAIL", "이메일 형식이 올바르지 않아요");
        }
        return email;
    }

    /** 로그에 남길 때: a***@example.com */
    static String mask(String email) {
        int at = email.indexOf('@');
        if (at <= 0) return "***";
        return email.charAt(0) + "***" + email.substring(at);
    }
}
