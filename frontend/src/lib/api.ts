// 백엔드 API (docs/planning/07-api-spec.md) 호출과 응답 타입

export type Severity = "HIGH" | "MEDIUM" | "LOW" | "INFO";
export type ScanStatus = "QUEUED" | "RUNNING" | "DONE" | "FAILED";

export type VerificationRecord = { type: string; name: string; value: string };

export type LastScan = { id: number; status: ScanStatus; score: number | null; createdAt: string };

export type DomainResponse = {
  id: number;
  name: string;
  /** 로그인한 회원의 소유 인증이 유효한지 (회원마다 따로) */
  verified: boolean;
  verifiedAt: string | null;
  verification: VerificationRecord | null;
  /** 내 도메인 목록에서만 채워진다 */
  lastScan: LastScan | null;
  /** 매주 자동 점검과 메일 알림을 켰는지 (docs/adr/0011-weekly-scan-and-alert-mail.md) */
  weeklyScan: boolean;
  /** 켰을 때만. 지난 시각이면 곧 점검한다 */
  nextAutoScanAt: string | null;
};

/** emailVerified가 false면 도메인 기능을 쓸 수 없다 (docs/adr/0007-account-mail-and-email-verification.md) */
export type Member = { id: number; email: string; emailVerified: boolean };

export type Finding = {
  check: string;
  severity: Severity;
  title: string;
  detail: string;
  recommendation: string;
};

export type ScanResponse = {
  id: number;
  domainId: number;
  status: ScanStatus;
  score: number | null;
  error: string | null;
  createdAt: string;
  finishedAt: string | null;
  findings: Finding[];
  /** 공유 링크용 결과 조회 토큰. 점검 요청 응답에만 담기고, 조회 응답에서는 null */
  accessToken: string | null;
};

export type HistoryItem = {
  id: number;
  status: ScanStatus;
  /** 끝난 점검만 있다 */
  score: number | null;
  createdAt: string;
  finishedAt: string | null;
  /** 매주 자동 점검이면 true */
  scheduled: boolean;
};

export type HistoryResponse = { domainId: number; name: string; scans: HistoryItem[] };

/** 백엔드가 Problem Details 로 돌려준 오류. code 로 화면을 나눈다 */
export class ApiError extends Error {
  constructor(
    readonly status: number,
    readonly code: string,
    message: string,
  ) {
    super(message);
  }
}

const CSRF_COOKIE = "XSRF-TOKEN";

function readCookie(name: string) {
  const prefix = `${name}=`;
  const found = document.cookie.split("; ").find((part) => part.startsWith(prefix));
  return found ? decodeURIComponent(found.slice(prefix.length)) : null;
}

/**
 * 로그인은 서버 세션 쿠키로 하고, 상태를 바꾸는 요청(POST 등)에는 CSRF 토큰을 헤더로 붙인다 (docs/adr/0005-session-auth-with-bcrypt.md).
 * 토큰은 백엔드가 XSRF-TOKEN 쿠키로 주고, 아직 없으면 먼저 받아 온다
 */
async function csrfHeader(method: string): Promise<Record<string, string>> {
  if (method === "GET" || method === "HEAD") return {};
  let token = readCookie(CSRF_COOKIE);
  if (!token) {
    await fetch("/api/auth/csrf", { cache: "no-store" });
    token = readCookie(CSRF_COOKIE);
  }
  return token ? { "X-XSRF-TOKEN": token } : {};
}

async function request<T>(path: string, init?: RequestInit): Promise<T> {
  let res: Response;
  try {
    const method = (init?.method ?? "GET").toUpperCase();
    res = await fetch(path, {
      ...init,
      credentials: "same-origin",
      headers: { "Content-Type": "application/json", ...(await csrfHeader(method)), ...init?.headers },
    });
  } catch {
    throw new ApiError(0, "NETWORK", "서버에 연결하지 못했어요. 잠시 후 다시 시도해 주세요");
  }
  if (!res.ok) {
    const problem = await res.json().catch(() => null);
    // 백엔드는 운영 시간(평일 11:30~23:00)에만 켜져 있어, 꺼져 있으면 Problem Details 없이 503 이 온다
    if (!problem && (res.status === 502 || res.status === 503)) {
      throw new ApiError(
        res.status,
        "BACKEND_OFF",
        "지금은 점검 서버가 쉬고 있어요. 평일 11:30~23:00에 다시 시도해 주세요",
      );
    }
    throw new ApiError(
      res.status,
      problem?.code ?? "UNKNOWN",
      problem?.detail ?? "요청을 처리하지 못했어요. 잠시 후 다시 시도해 주세요",
    );
  }
  // 204 No Content · 202 Accepted(본문 없음)
  const text = await res.text();
  return (text ? JSON.parse(text) : undefined) as T;
}

/** 로그인하지 않았으면 null */
export async function getMe(): Promise<Member | null> {
  try {
    return await request<Member>("/api/auth/me", { cache: "no-store" });
  } catch (e) {
    if (e instanceof ApiError && e.status === 401) return null;
    throw e;
  }
}

/**
 * 가입 요청. 로그인되지 않고 확인 메일만 간다. 이미 가입한 이메일이어도 같은 응답이다(가입 여부를 알려 주지 않는다)
 */
export function signup(email: string, password: string) {
  return request<{ status: string }>("/api/auth/signup", { method: "POST", body: JSON.stringify({ email, password }) });
}

/** 확인 메일의 링크(/verify-email#token=...)로 이메일 확인을 끝낸다 */
export function confirmEmail(token: string) {
  return request<void>("/api/auth/email-verification/confirm", { method: "POST", body: JSON.stringify({ token }) });
}

/** 로그인한 회원이 확인 메일을 다시 받는다 */
export function resendVerification() {
  return request<void>("/api/auth/email-verification/resend", { method: "POST" });
}

/** 탈퇴. 비밀번호를 다시 확인한다 (docs/adr/0008-member-withdrawal-data-policy.md) */
export function withdraw(password: string) {
  return request<void>("/api/auth/me", { method: "DELETE", body: JSON.stringify({ password }) });
}

export function login(email: string, password: string) {
  return request<Member>("/api/auth/login", { method: "POST", body: JSON.stringify({ email, password }) });
}

export function logout() {
  return request<void>("/api/auth/logout", { method: "POST" });
}

/** 가입 여부와 상관없이 항상 성공으로 돌아온다 */
export function requestPasswordReset(email: string) {
  return request<void>("/api/auth/password-reset/request", { method: "POST", body: JSON.stringify({ email }) });
}

export function confirmPasswordReset(token: string, password: string) {
  return request<void>("/api/auth/password-reset/confirm", {
    method: "POST",
    body: JSON.stringify({ token, password }),
  });
}

/** 로그인 화면으로 보낼 주소. 로그인 뒤 돌아올 곳(next)은 같은 사이트 안의 경로만 받는다 */
export function loginPath(next: string) {
  return `/login?next=${encodeURIComponent(next)}`;
}

/** 로그인 뒤 돌아갈 곳은 같은 사이트 경로만 (열린 리다이렉트 방지). 구현과 테스트는 nav.ts */
export { safeNext } from "./nav";

/** 내가 등록한 도메인과 최근 점검 */
export function listDomains() {
  return request<DomainResponse[]>("/api/domains", { cache: "no-store" });
}

/** 매주 자동 점검과 메일 알림을 켜거나 끈다. 켜려면 소유 인증이 유효해야 한다 */
export function setWeeklyScan(domainId: number, enabled: boolean) {
  return request<DomainResponse>(`/api/domains/${domainId}/weekly-scan`, {
    method: "PUT",
    body: JSON.stringify({ enabled }),
  });
}

/** 알림 메일의 수신 거부 링크로 끈다. 로그인하지 않아도 된다. 꺼진 도메인 이름을 돌려준다 */
export function unsubscribeScanAlert(token: string) {
  return request<{ domain: string }>("/api/scan-alerts/unsubscribe", { method: "POST", body: JSON.stringify({ token }) });
}

/** 도메인의 점검 이력, 최근 것부터 100건까지. 소유 인증한 회원만 */
export function getHistory(domainId: string | number) {
  return request<HistoryResponse>(`/api/domains/${encodeURIComponent(domainId)}/scans`, { cache: "no-store" });
}

/** 같은 회원이 같은 도메인을 다시 등록하면 기존 도메인과 인증 값을 그대로 돌려준다 (회원마다 값이 다르다) */
export function registerDomain(name: string) {
  return request<DomainResponse>("/api/domains", { method: "POST", body: JSON.stringify({ name }) });
}

export function verifyDomain(id: number) {
  return request<DomainResponse>(`/api/domains/${id}/verify`, { method: "POST" });
}

export function requestScan(domainId: number) {
  return request<ScanResponse>(`/api/domains/${domainId}/scans`, { method: "POST" });
}

/**
 * 점검 결과는 로그인한 소유자(소유 인증한 회원)이거나, 공유 링크의 조회 토큰이 있어야 볼 수 있다
 * (docs/adr/0006-per-member-domain-ownership.md)
 */
export function getScan(id: string | number, accessToken: string) {
  return request<ScanResponse>(`/api/scans/${id}`, {
    cache: "no-store",
    headers: accessToken ? { "X-Scan-Token": accessToken } : {},
  });
}

/**
 * 결과 화면 주소. 조회 토큰은 # 뒤(fragment)에 둔다 — 서버 · 프록시 로그와 Referer 에 실리지 않는다.
 * 토큰이 붙은 주소는 공유 링크다: 가진 사람은 로그인하지 않아도 결과를 볼 수 있으니, 공유할 때는 주의해야 한다.
 * 토큰 없이도 로그인한 소유자는 볼 수 있다
 */
export function scanPath(scanId: number, accessToken: string | null, domain: string) {
  const base = `/scans/${scanId}?domain=${encodeURIComponent(domain)}`;
  return accessToken ? `${base}#t=${encodeURIComponent(accessToken)}` : base;
}

/** 결과 화면 주소의 # 뒤에서 조회 토큰을 꺼낸다 */
export function accessTokenFromHash(hash: string) {
  return new URLSearchParams(hash.replace(/^#/, "")).get("t") ?? "";
}
