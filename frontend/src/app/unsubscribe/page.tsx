import type { Metadata } from "next";
import { UnsubscribeView } from "@/components/UnsubscribeView";

export const metadata: Metadata = {
  title: "자동 점검 알림 끄기 | 문단속",
  // 링크(토큰은 # 뒤)를 가진 화면이 다른 사이트로 Referer를 남기지 않게
  referrer: "no-referrer",
};

export default function UnsubscribePage() {
  return <UnsubscribeView />;
}
