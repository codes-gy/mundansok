import type { Metadata } from "next";
import { AccountView } from "@/components/AccountView";

export const metadata: Metadata = {
  title: "내 계정 · 문단속",
};

export default function AccountPage() {
  return <AccountView />;
}
