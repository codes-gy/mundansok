package dev.codesgy.mundansok.net;

import java.io.IOException;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.time.Duration;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

/**
 * 연결 하나에 전체 시간 제한을 건다. 시간이 지나면 소켓을 닫아 읽기, 쓰기, TLS 핸드셰이크를 모두 끊는다.
 * soTimeout은 읽기 한 번마다 새로 세므로, 한 바이트씩 흘리는 서버가 점검 스레드를 끝없이 붙잡을 수 있다
 */
final class SocketDeadline implements AutoCloseable {

    private static final ScheduledExecutorService TIMER = Executors.newSingleThreadScheduledExecutor(
            Thread.ofPlatform().daemon().name("socket-deadline").factory());

    private volatile boolean expired;
    private final ScheduledFuture<?> task;

    private SocketDeadline(Socket socket, Duration limit) {
        this.task = TIMER.schedule(() -> {
            expired = true;
            try {
                socket.close();
            } catch (IOException e) {
                // 이미 끊긴 소켓이면 할 일이 없다
            }
        }, limit.toMillis(), TimeUnit.MILLISECONDS);
    }

    /** @param startedNanos 연결을 시작한 System.nanoTime(). 연결에 쓴 시간도 제한에 넣는다 */
    static SocketDeadline since(long startedNanos, Socket socket, Duration limit) {
        return new SocketDeadline(socket, limit.minusNanos(System.nanoTime() - startedNanos));
    }

    /** 시간 제한 때문에 끊긴 것이면 그렇게 알 수 있는 예외로 바꾼다 */
    IOException explain(IOException e) {
        return expired ? new SocketTimeoutException("응답이 제한 시간 안에 끝나지 않았습니다") : e;
    }

    @Override
    public void close() {
        task.cancel(false);
    }
}
