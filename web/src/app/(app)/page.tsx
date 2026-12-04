import { Suspense } from "react";
import { OverviewScreen } from "@/features/overview/OverviewScreen";
import { SkeletonList } from "@/ui";

export default function OverviewPage() {
  // useSearchParams (the month in the URL) needs a Suspense boundary for the static export.
  return (
    <Suspense fallback={<SkeletonList rows={4} label="Loading overview" />}>
      <OverviewScreen />
    </Suspense>
  );
}
