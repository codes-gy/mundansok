import type { Metadata } from "next";
import { ResetPasswordView } from "@/components/ResetPasswordView";

export const metadata: Metadata = {
  title: "비밀번호 재설정 · 문단속",
  // 재설정 링크(토큰은 # 뒤)를 가진 화면이 다른 사이트로 Referer를 남기지 않게
  referrer: "no-referrer",
};

export default function ResetPasswordPage() {
  return <ResetPasswordView />;
}
