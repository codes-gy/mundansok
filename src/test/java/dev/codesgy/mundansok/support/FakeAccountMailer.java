package dev.codesgy.mundansok.support;

import dev.codesgy.mundansok.member.AccountMailer;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/** 메일을 보내지 않고 보낸 셈 친 메일(종류 · 받는 사람 · 링크)만 모아 둔다 */
public class FakeAccountMailer implements AccountMailer {

    public enum Kind { PASSWORD_RESET, EMAIL_VERIFICATION, ALREADY_REGISTERED }

    public record Sent(Kind kind, String email, String link) {}

    private final List<Sent> sent = new CopyOnWriteArrayList<>();

    @Override
    public void sendPasswordReset(String email, String link, Duration validFor) {
        sent.add(new Sent(Kind.PASSWORD_RESET, email, link));
    }

    @Override
    public void sendEmailVerification(String email, String link, Duration validFor) {
        sent.add(new Sent(Kind.EMAIL_VERIFICATION, email, link));
    }

    @Override
    public void sendAlreadyRegistered(String email, String loginLink, String resetLink) {
        sent.add(new Sent(Kind.ALREADY_REGISTERED, email, resetLink));
    }

    public List<Sent> sentTo(String email) {
        return sent.stream().filter(s -> s.email().equals(email)).toList();
    }

    public List<Sent> sentTo(String email, Kind kind) {
        return sentTo(email).stream().filter(s -> s.kind() == kind).toList();
    }

    /** 마지막으로 보낸 재설정 링크의 #token= 뒤 값 */
    public String lastTokenFor(String email) {
        return lastToken(email, Kind.PASSWORD_RESET);
    }

    /** 마지막으로 보낸 가입 확인 링크의 #token= 뒤 값 */
    public String lastVerificationTokenFor(String email) {
        return lastToken(email, Kind.EMAIL_VERIFICATION);
    }

    private String lastToken(String email, Kind kind) {
        List<Sent> mails = sentTo(email, kind);
        if (mails.isEmpty()) throw new AssertionError(email + "에 보낸 " + kind + " 메일이 없습니다");
        String link = mails.get(mails.size() - 1).link();
        return link.substring(link.indexOf("#token=") + "#token=".length());
    }
}
