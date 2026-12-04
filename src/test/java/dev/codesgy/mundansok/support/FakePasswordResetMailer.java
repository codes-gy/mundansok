package dev.codesgy.mundansok.support;

import dev.codesgy.mundansok.member.PasswordResetMailer;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/** 메일을 보내지 않고 보낸 셈 친 재설정 링크만 모아 둔다 */
public class FakePasswordResetMailer implements PasswordResetMailer {

    public record Sent(String email, String link) {}

    private final List<Sent> sent = new CopyOnWriteArrayList<>();

    @Override
    public void send(String email, String link, Duration validFor) {
        sent.add(new Sent(email, link));
    }

    public List<Sent> sentTo(String email) {
        return sent.stream().filter(s -> s.email().equals(email)).toList();
    }

    /** 마지막으로 보낸 링크의 #token= 뒤 값 */
    public String lastTokenFor(String email) {
        List<Sent> mails = sentTo(email);
        if (mails.isEmpty()) throw new AssertionError(email + "에 보낸 재설정 메일이 없습니다");
        String link = mails.get(mails.size() - 1).link();
        return link.substring(link.indexOf("#token=") + "#token=".length());
    }
}
