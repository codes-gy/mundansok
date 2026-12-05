import type { Metadata } from "next";
import { VerifyEmailView } from "@/components/VerifyEmailView";

export const metadata: Metadata = {
  title: "이메일 확인 · 문단속",
  // 확인 링크(토큰은 # 뒤)를 가진 화면이 다른 사이트로 Referer를 남기지 않게
  referrer: "no-referrer",
};

export default function VerifyEmailPage() {
  return <VerifyEmailView />;
}
