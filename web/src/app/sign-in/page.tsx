import { Suspense } from "react";
import { SignInScreen } from "@/features/signin/SignInScreen";

// useSearchParams needs a Suspense boundary in a static export (PLAN §10).
export default function SignInPage() {
  return (
    <Suspense>
      <SignInScreen />
    </Suspense>
  );
}
