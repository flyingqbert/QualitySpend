import { Suspense } from "react";
import { ReviewScreen } from "@/features/review/ReviewScreen";
import { SkeletonList } from "@/ui";

export default function ReviewPage() {
  // useSearchParams (the open row in the URL) needs a Suspense boundary for the static export.
  return (
    <Suspense fallback={<SkeletonList rows={6} label="Loading the review queue" />}>
      <ReviewScreen />
    </Suspense>
  );
}
