package dev.codesgy.mundansok.support;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.net.spi.InetAddressResolver;
import java.net.spi.InetAddressResolverProvider;
import java.security.Security;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;

/**
 * 테스트 JVM의 시스템 이름 풀이(InetAddress)를 대신한다. ".dns.test"로 끝나는 이름만 가짜로 답하고 나머지는 원래대로 넘긴다.
 * 제품 코드가 어떤 경로로 이름을 풀든(HttpClient, 소켓, InetAddress) 같은 가짜 DNS를 거치게 해, 리바인딩을 실제 소켓까지 확인한다.
 * META-INF/services에 등록돼 JVM이 첫 이름 풀이 때 불러온다
 */
public class FakeSystemDns extends InetAddressResolverProvider {

    private static final String SUFFIX = ".dns.test";
    private static final Map<String, List<String>> ANSWERS = new ConcurrentHashMap<>();
    private static final Map<String, AtomicInteger> LOOKUPS = new ConcurrentHashMap<>();

    /** n번째 조회에 n번째 답을 준다. 답이 떨어지면 마지막 답을 되풀이한다 (TTL 0으로 답을 바꾸는 공격자 DNS) */
    public static void answerInTurn(String host, String... ips) {
        if (!host.endsWith(SUFFIX)) throw new IllegalArgumentException(host);
        ANSWERS.put(host, List.of(ips));
        LOOKUPS.put(host, new AtomicInteger());
    }

    public static int lookups(String host) {
        return LOOKUPS.get(host).get();
    }

    @Override
    public InetAddressResolver get(Configuration configuration) {
        // JVM의 이름 캐시(기본 30초)를 끈다. 캐시가 두 번째 조회를 가리면 리바인딩이 재현되지 않는다
        Security.setProperty("networkaddress.cache.ttl", "0");
        InetAddressResolver system = configuration.builtinResolver();
        return new InetAddressResolver() {
            @Override
            public Stream<InetAddress> lookupByName(String host, LookupPolicy policy) throws UnknownHostException {
                if (!host.endsWith(SUFFIX)) return system.lookupByName(host, policy);
                List<String> answers = ANSWERS.get(host);
                if (answers == null) throw new UnknownHostException(host);
                int turn = Math.min(LOOKUPS.get(host).getAndIncrement(), answers.size() - 1);
                return Arrays.stream(new InetAddress[] {InetAddress.getByName(answers.get(turn))});
            }

            @Override
            public String lookupByAddress(byte[] address) throws UnknownHostException {
                return system.lookupByAddress(address);
            }
        };
    }

    @Override
    public String name() {
        return "fake-system-dns";
    }
}
