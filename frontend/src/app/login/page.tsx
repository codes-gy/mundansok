import type { Metadata } from "next";
import { Suspense } from "react";
import { AuthForm } from "@/components/AuthForm";
import { SiteHeader } from "@/components/SiteHeader";

export const metadata: Metadata = {
  title: "로그인 · 문단속",
};

export default function LoginPage() {
  return (
    <Suspense fallback={<SiteHeader />}>
      <AuthForm mode="login" />
    </Suspense>
  );
}
