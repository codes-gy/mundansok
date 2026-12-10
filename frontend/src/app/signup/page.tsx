import type { Metadata } from "next";
import { Suspense } from "react";
import { AuthForm } from "@/components/AuthForm";
import { SiteHeader } from "@/components/SiteHeader";

export const metadata: Metadata = {
  title: "가입하기 · 문단속",
};

export default function SignupPage() {
  return (
    <Suspense fallback={<SiteHeader />}>
      <AuthForm mode="signup" />
    </Suspense>
  );
}
