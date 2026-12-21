import type { Metadata } from "next";
import { LegalScreen } from "@/features/legal/LegalScreen";
import { loadLegal } from "@/features/legal/load";

// Public, outside the (app) group: the stores and the sign-in screen link here, with no session.
export const metadata: Metadata = { title: "Terms of Use · QualitySpend" };

export default function TermsPage() {
  return <LegalScreen markdown={loadLegal("terms")} />;
}
