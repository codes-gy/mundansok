package dev.codesgy.mundansok.member;

import java.util.concurrent.RejectedExecutionException;
import java.util.function.Consumer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.task.TaskExecutor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * 계정 메일을 커밋 뒤에 별도 스레드(mailExecutor)로 보낸다 (ADR 0007).
 * - 롤백된 요청의 메일(쓸 수 없는 토큰)은 나가지 않는다
 * - 가입한 이메일일 때만 SMTP를 기다리면 응답 시간 차이로 가입 여부가 드러난다. 요청 스레드는 메일 서버를 기다리지 않는다
 * 보내다 실패하면 로그만 남긴다 — 사용자는 재요청 · 재발송으로 다시 받을 수 있다
 */
@Component
public class MailOutbox {

    private static final Logger log = LoggerFactory.getLogger(MailOutbox.class);

    private final AccountMailer mailer;
    private final TaskExecutor executor;

    public MailOutbox(AccountMailer mailer, @Qualifier("mail") TaskExecutor executor) {
        this.mailer = mailer;
        this.executor = executor;
    }

    public void send(String description, Consumer<AccountMailer> mail) {
        Runnable task = () -> {
            try {
                mail.accept(mailer);
            } catch (RuntimeException e) {
                log.error("계정 메일을 보내지 못했습니다: {}", description, e);
            }
        };
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    dispatch(description, task);
                }
            });
        } else {
            dispatch(description, task);
        }
    }

    private void dispatch(String description, Runnable task) {
        try {
            executor.execute(task);
        } catch (RejectedExecutionException e) {
            log.error("메일 대기열이 가득 차 계정 메일을 보내지 못했습니다: {}", description);
        }
    }
}
