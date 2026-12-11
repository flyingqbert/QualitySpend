import { Suspense } from "react";
import { YEAR_REVIEW } from "@/display";
import { YearScreen } from "@/features/year/YearScreen";
import { SkeletonList } from "@/ui";

export default function YearPage() {
  // useSearchParams (the year) needs a Suspense boundary for the static export.
  return (
    <Suspense fallback={<SkeletonList rows={6} label={YEAR_REVIEW.loadingLabel} />}>
      <YearScreen />
    </Suspense>
  );
}
