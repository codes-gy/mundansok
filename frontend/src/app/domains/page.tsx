import type { Metadata } from "next";
import { DomainsView } from "@/components/DomainsView";

export const metadata: Metadata = {
  title: "내 도메인 · 문단속",
};

export default function DomainsPage() {
  return <DomainsView />;
}
