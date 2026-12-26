import type { Metadata } from "next";
import { Suspense } from "react";
import { HistoryView } from "@/components/HistoryView";
import { SiteHeader } from "@/components/SiteHeader";

export const metadata: Metadata = {
  title: "점검 이력 | 문단속",
};

export default function HistoryPage() {
  return (
    <Suspense fallback={<SiteHeader />}>
      <HistoryView />
    </Suspense>
  );
}
