import { Suspense } from "react";
import { SplitScreen } from "@/features/split/SplitScreen";
import { SkeletonList } from "@/ui";

export default function SplitPage() {
  // useSearchParams (the transaction id) needs a Suspense boundary for the static export.
  return (
    <Suspense fallback={<SkeletonList rows={3} label="Loading transaction" />}>
      <SplitScreen />
    </Suspense>
  );
}
