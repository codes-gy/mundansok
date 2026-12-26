package dev.codesgy.mundansok.member;

import java.util.List;

/**
 * 자동 점검 알림 메일에 넣을 내용 (ADR 0011). 노출된 주소 같은 근거는 메일에 싣지 않고 결과 화면(로그인 필요)에서 보게 한다.
 *
 * @param newHighTitles 지난 자동 점검에는 없던 높음 항목의 제목
 * @param certificate   인증서 만료가 가까우면 며칠 남았는지, 아니면 null
 */
public record ScanAlertMail(String domain, List<String> newHighTitles, String certificate, String resultLink,
        String unsubscribeLink) {}
