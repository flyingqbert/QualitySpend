import { Suspense } from "react";
import { JoinScreen } from "@/features/family/JoinScreen";

// useSearchParams needs a Suspense boundary in a static export (PLAN §10).
export default function JoinPage() {
  return (
    <Suspense>
      <JoinScreen />
    </Suspense>
  );
}
